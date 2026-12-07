# Kullanım senaryoları

[🇬🇧 English](README.md) | 🇹🇷 Türkçe

Taskdule, **uygulamanızın** arka planda yaptığı, biraz sürebilen, hata alabilen ve kaybolmaması
gereken işler için. Aşağıda kod örnekleriyle birlikte uygun olduğu senaryolar ve başka bir aracın
daha uygun olduğu durumlar var.

| Senaryo | Uygun mu? |
|---|---|
| [Excel'e export edilip mail ile gönderilen rapor](#excele-export-edilip-mail-ile-gönderilen-rapor) | ✅ |
| [Form gönderilince iş birimine bildirim](#form-gönderilince-iş-birimine-bildirim) | ✅ |
| [Dış REST servislerini retry ile çağırmak](#dış-rest-servislerini-retry-ile-çağırmak) | ✅ |
| [Gecikmeli hatırlatma ve eskalasyon](#gecikmeli-hatırlatma-ve-eskalasyon) | ✅ |
| [Gece senkronizasyonu ve mutabakat](#gece-senkronizasyonu-ve-mutabakat) | ✅ |
| [Her müşteri için aylık toplu iş](#her-müşteri-için-aylık-toplu-iş) | ✅ |
| [Kullanıcının kendi ayarladığı zamanlamalar](#kullanıcının-kendi-ayarladığı-zamanlamalar) | ✅ |
| [Doküman, PDF ve dosya işleri](#doküman-pdf-ve-dosya-işleri) | ✅ |
| [Yüksek hacimli event akışları, sistemler arası mesajlaşma, katı sıralama, milisaniye gecikme, uzun workflow'lar](#taskduleun-uygun-olmadığı-durumlar) | ❌ |

## Excel'e export edilip mail ile gönderilen rapor

Kullanıcı back office'te büyük bir listeyi filtreliyor ve **Export**'a basıyor. Dosyanın
hazırlanması dakikalar sürüyor; istek hemen dönmeli, arada instance restart olsa bile dosya
kullanıcıya ulaşmalı.

```java
public record ExportRequest(String requestedBy, OrderFilter filter) {}

@Service
class ExportJobs {

    @Job(name = "export-orders", queue = "reports", timeout = "20m", maxAttempts = 3)
    public String exportOrders(ExportRequest request, JobContext context) {
        Path file = Files.createTempFile("orders", ".xlsx");
        try (var workbook = new SXSSFWorkbook(); var out = Files.newOutputStream(file)) {
            var sheet = workbook.createSheet("Orders");
            int row = 0;
            for (var page : orders.pages(request.filter())) {     // sayfa sayfa oku
                if (context.isCancellationRequested()) {           // dashboard'dan "Cancel"
                    throw new NonRetryableJobException("Kullanıcı iptal etti");
                }
                for (var order : page) {
                    writeRow(sheet.createRow(row++), order);
                }
            }
            workbook.write(out);
        }
        String url = storage.upload(file);                       // S3, dosya sunucusu, ...
        mailer.send(request.requestedBy(), "Export'unuz hazır", url);
        return url;                                              // job'ın sonucu olarak saklanır
    }
}
```

```java
@PostMapping("/orders/export")
JobId export(@RequestBody OrderFilter filter, @RequestHeader("X-Request-Id") String requestId,
        Principal user) {
    return jobs.submit(JobRequest.builder(ExportJobs::exportOrders,
                    new ExportRequest(user.getName(), filter))
            .idempotencyKey("export:" + requestId)     // çift tıklama tek job oluşturur
            .correlationId("user:" + user.getName())   // jobs.search(...) ile "export'larım"
            .build());
}
```

- `queue-concurrency.reports: 2` ile instance başına en fazla iki export çalışır; export'lar
  worker'ların hepsini kaplayıp diğer job'ları bekletemez.
- Instance yarı yolda ölürse export'u başka bir instance baştan çalıştırır; mail ancak dosya
  tamamlandıktan sonra gider.
- Dosyanın kendisini değil linkini gönderin: mail sunucuları büyük ekleri reddeder, payload da
  küçük kalır (sadece filtre).
- Ekran `jobs.get(id)` ile durumu gösterebilir: status, deneme sayısı, sonuç (URL) ya da hata.

## Form gönderilince iş birimine bildirim

Satın alma talebi, izin talebi ya da şikayet formu kaydediliyor ve ilgili birime mail gitmesi
gerekiyor. Mail **sadece** form gerçekten kaydedildiyse gitmeli; mail sunucusunun kesintisi de
maili kaybettirmemeli.

```java
@Transactional
public PurchaseRequest submit(PurchaseRequestForm form) {
    PurchaseRequest saved = requests.save(PurchaseRequest.from(form));
    jobs.submit(JobRequest.builder(NotificationJobs::notifyPurchasing, saved.id())
            .idempotencyKey("purchase-request-submitted:" + saved.id())
            .build());
    return saved;
}
```

```java
@Job(name = "notify-purchasing", queue = "mail", maxAttempts = 10)
public void notifyPurchasing(long requestId) {
    PurchaseRequest request = requests.findById(requestId).orElseThrow();   // güncel veri
    mailer.send(purchasingTeam(request.department()), "Yeni satın alma talebi", render(request));
}
```

- Job satırı formla **aynı transaction'da** yazılır: kayıt rollback olursa job da, mail de olmaz
  ("var olmayan form için mail gitti" durumu yaşanmaz).
- SMTP bir saat mi çöktü? Job exponential backoff ile tekrar denenir (30s, 1m, 2m ... en fazla 1h);
  10 deneme birkaç saati kapsar.
- Payload formun kendisi değil id'si: mail her zaman güncel veriyi gösterir.
- Aynı yöntem SMS, push bildirimi, Slack/Teams mesajı ve başka bir sisteme gönderilen audit
  kayıtları için de geçerli.

## Dış REST servislerini retry ile çağırmak

Uygulama birçok servisle konuşuyor: ERP, CRM, ödeme, e-fatura, lojistik. Bazen yavaşlar, bazen
çöker, bazen istek limiti koyarlar. Başarısız bir çağrı tekrarlanmalı; ama sonsuza kadar değil ve
asla düzelmeyecek hatalar için hiç değil.

```java
@Job(name = "send-invoice-to-erp", queue = "erp", timeout = "30s", maxAttempts = 8)
public void sendInvoice(long invoiceId, JobContext context) {
    Invoice invoice = invoices.findById(invoiceId).orElseThrow();
    try {
        erp.post()
                .uri("/invoices")
                .header("Idempotency-Key", context.jobId().toString())   // her denemede aynı id
                .body(ErpInvoice.from(invoice))
                .retrieve()
                .toBodilessEntity();
    } catch (HttpClientErrorException.TooManyRequests e) {
        Duration wait = retryAfter(e).orElse(Duration.ofMinutes(1));
        throw new DeferredJobException(wait, "ERP rate limit");          // deneme sayılmaz
    } catch (HttpClientErrorException e) {
        throw new NonRetryableJobException("ERP faturayı reddetti: " + e.getStatusCode(), e);
    }
    // 5xx, timeout, bağlantı hataları: olduğu gibi fırlar, backoff ile tekrar denenir
}
```

| Hata | Davranış |
|---|---|
| 5xx, timeout, connection refused | Exponential backoff ve jitter ile tekrar denenir |
| 429 Too Many Requests | `DeferredJobException`: servisin istediği kadar bekler, deneme sayılmaz |
| 400, 404, 422 (hatalı veri) | `NonRetryableJobException`: hemen `FAILED`, hata saklanır |
| Deneme hakkı bitti | `FAILED`; her denemenin hatası geçmişte kalır |

- **Her entegrasyona ayrı bir queue** ve kendi limiti (`queue-concurrency.erp: 4`): yavaşlayan
  ERP, CRM çağrılarını bekletemez; karşı taraf da instance başına en fazla 4 paralel çağrı alır.
- Job **en az bir kez** çalışır: servis destekliyorsa job id'sini idempotency key olarak gönderin,
  crash sonrası tekrarlanan çağrı faturayı iki kez oluşturmasın.
- Karşı taraf sorununu düzeltince başarısız job'ları dashboard'dan ya da `jobs.retry(id)` ile
  tekrar çalıştırın; elle yeniden bir şey kurmak gerekmez.

## Gecikmeli hatırlatma ve eskalasyon

"Müşteri siparişi 24 saat içinde tamamlamazsa hatırlatma gönder." "Talebe 4 saat içinde kimse
cevap vermezse yöneticiye bildir."

```java
@Transactional
public Ticket open(TicketForm form) {
    Ticket ticket = tickets.save(Ticket.from(form));
    jobs.schedule(TicketJobs::escalateIfUnanswered, ticket.id(),
            Instant.now().plus(Duration.ofHours(4)));
    return ticket;
}

@Job(name = "escalate-ticket")
public void escalateIfUnanswered(long ticketId) {
    Ticket ticket = tickets.findById(ticketId).orElseThrow();
    if (ticket.isAnswered()) {
        return;                         // zamanında cevaplanmış: yapacak bir şey yok
    }
    mailer.send(ticket.manager(), "4 saattir bekleyen talep", render(ticket));
}
```

- Job o 4 saat içindeki restart ve deployment'lardan etkilenmez.
- Job çalıştığında durumu kontrol etmek, talep cevaplanınca job'ı iptal etmekten daha basit;
  ikisi de olur (`jobs.cancel(id)`).

## Gece senkronizasyonu ve mutabakat

Her gece dünkü ödemeleri banka ekstresiyle karşılaştırmak; her 15 dakikada tedarikçiden değişen
ürünleri çekmek.

```java
@RecurringJob(name = "reconcile-payments", cron = "0 30 2 * * *", zone = "Europe/Istanbul",
              queue = "batch", timeout = "1h", maxAttempts = 3)
public void reconcilePayments() { ... }

@RecurringJob(name = "sync-supplier-products", every = "15m", queue = "integrations")
public void syncSupplierProducts() { ... }
```

- 5 instance olsa da her planlanan zamanda **bir kez** çalışır.
- Önceki çalışma hâlâ sürüyorsa sıradaki atlanır (`overlapPolicy = SKIP`, varsayılan); iki
  senkronizasyon asla üst üste binmez.
- 02:30'da bütün instance'lar kapalıysa (uzun bir deployment), açıldıklarında bir kez çalışır
  (`misfirePolicy = FIRE_ONCE`).
- Bankanın bakım penceresinde dashboard'dan durdurun, **Run now** ile elle çalıştırın.

## Her müşteri için aylık toplu iş

Ayın birinde 50.000 fatura oluşturmak. Tek büyük bir job saatler sürer, bir hatada tamamen
başarısız olur ve tek instance'ta çalışır. Bunun yerine bölün:

```java
@RecurringJob(name = "monthly-invoices", cron = "0 0 1 1 * *", zone = "Europe/Istanbul")
public void createInvoiceJobs() {
    YearMonth month = YearMonth.now(ZoneId.of("Europe/Istanbul")).minusMonths(1);
    for (long customerId : customers.activeIds()) {
        jobs.submit(JobRequest.builder(InvoiceJobs::createInvoice, new InvoiceFor(customerId, month))
                .idempotencyKey("invoice:" + month + ":" + customerId)
                .correlationId("invoices:" + month)
                .build());
    }
}
```

- Faturaları bütün instance'lar paralel işler.
- Verisi hatalı tek bir müşteri tek başına başarısız olur ve dashboard'da görünür; diğer 49.999'u
  tamamlanır.
- Idempotency key sayesinde tamamı güvenle yeniden çalıştırılabilir: job'ı zaten olan müşteriler
  atlanır.
- `jobs.search(new JobFilter(Set.of(JobStatus.FAILED), null, null, "invoices:2026-11"), ...)` ile
  düzeltilmesi gerekenler listelenir.

## Kullanıcının kendi ayarladığı zamanlamalar

Her müşteri raporunu ne zaman istediğini kendi seçiyor ("her pazartesi 8'de", "ayın ilk günü").
Zamanlama, çalışma sırasında oluşturulan bir veri; kod herkes için aynı.

```java
public void saveSchedule(long customerId, String cron, String timeZone) {
    recurringJobs.register(RecurringJobDefinition.builder("report:" + customerId, "customer-report")
            .cron(cron)
            .zone(ZoneId.of(timeZone))
            .payload(new ReportFor(customerId))
            .build());
}

public void disableSchedule(long customerId) {
    recurringJobs.pause("report:" + customerId);
}
```

## Doküman, PDF ve dosya işleri

PDF sözleşmeler, yüklenen görsellerin küçük boyutları, taranmış dokümanların OCR'ı, virüs
taraması, arşiv export'ları. Her biri timeout'u olan, payload'ı bir id olan ve ağır işlerin
diğerlerini yavaşlatmaması için kendi queue'sunda çalışan bir job.

## Taskdule'un uygun olmadığı durumlar

| İhtiyaç | Neden değil | Bunun yerine |
|---|---|---|
| Saniyede on binlerce event (clickstream, telemetri, log) | Her job birkaç veritabanı yazması demek; sınır veritabanı olur (load test'te 1.000–2.500 job/s). | Kafka, bir stream processor |
| **Başka** sistemlerin ya da ekiplerin tükettiği mesajlar | Job'ları onları tanımlayan uygulama çalıştırır. Başka bir servisin sizin kodunuza ve tablolarınıza ihtiyacı olurdu. | Message broker (Kafka, RabbitMQ), event'ler |
| Anahtar başına katı sıralama (bir hesabın hareketleri, sırayla) | Job'lar paralel çalışır; retry'lar sırayı değiştirir. Priority ve yaş sırası best effort. | Kafka partition'ları ya da bir diziyi tek başına işleyen bir job |
| Milisaniyeler içinde başlaması gereken iş | Worker'lar veritabanını aralıklarla yoklar (varsayılan 2 saniye). | İsteğin içinde yapın ya da broker kullanın |
| Kullanıcının cevabı beklediği işler (form doğrulama, fiyat hesaplama) | Job, boşuna bir veritabanı turu ve poll aralığı ekler. | Normal bir metot çağrısı |
| Çok adımlı, insan onayı ve telafi (saga) içeren uzun workflow'lar | Taskdule tek tek job çalıştırır; adımları, onay beklemeyi ya da önceki adımların geri alınmasını modellemez. Bir job sıradakini başlatabilir ama workflow state'i yoktur. | Workflow engine (Temporal, Camunda) |
| Job'ın içinde büyük veri (dosyalar, koca sonuç kümeleri) | Payload'lar job tablosunda saklanır. | Dosyayı başka yerde tutun, payload'a id'sini koyun |
| Tam olarak bir kez olması gereken ve idempotent yapılamayan yan etkiler | Job en az bir kez çalışır: crash sonrası tekrar çalışabilir. | Çağrıyı idempotent yapın (key'ler, "zaten yapıldı mı?" kontrolü) ya da tekrarları ayıklayan bir sisteme transactional outbox |

Emin değilseniz şunu sorun: *"Bu, uygulamamın kendisi için yaptığı, biraz sürebilen ya da hata
alabilen ve kaybolmaması gereken bir iş mi?"* Cevap evetse, bu bir job.
