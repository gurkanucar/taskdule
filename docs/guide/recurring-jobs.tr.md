# Recurring job'lar

[🇬🇧 English](recurring-jobs.md) | 🇹🇷 Türkçe

Recurring job, **veritabanında duran bir tanımdır** (name, job type, zamanlama, payload). Worker'lar
her planlanan zaman için normal bir job oluşturur: retry, timeout ve geçmiş diğer job'larda
olduğu gibi çalışır. Zamanlamayı her instance işleyebilir; yine de her çalıştırma tam olarak bir
kez oluşturulur (idempotency key'i `recurring:{name}:{time}`).

```mermaid
sequenceDiagram
    participant W1 as Worker 1
    participant W2 as Worker 2
    participant DB as Database
    Note over W1,W2: ikisi de "nightly-cleanup" job'ının 03:00'te zamanı geldiğini görür
    W1->>DB: INSERT job, key recurring:nightly-cleanup:03:00
    W2->>DB: INSERT job, aynı key
    DB-->>W2: unique key ihlali, atlandı
    W1->>DB: sonraki çalıştırma yarın 03:00
    Note over DB: tek job, diğer job'lar gibi çalışır
```

## Annotation ile

```java
@RecurringJob(name = "nightly-cleanup", cron = "0 0 3 * * *", zone = "Europe/Istanbul")
public void cleanup() { ... }

@RecurringJob(name = "sync", every = "15m", overlapPolicy = OverlapPolicy.QUEUE,
              queue = "integrations", timeout = "10m", maxAttempts = 3)  // job ayarları: opsiyonel
public void sync(JobContext context) { ... }
```

Zamanlama ve job ayarları (`queue`, `timeout`, `maxAttempts`, `priority`) tek annotation'da
durur; recurring bir metotta ayrıca `@Job` olamaz. Metot payload almaz, en fazla bir
`JobContext` alır.

Tanım her açılışta oluşturulur ya da güncellenir; koddaki zamanlamayı değiştirirseniz bir sonraki
deployment'ta devreye girer. Annotation'ı kaldırmak tanımı **silmez**:
`recurringJobs.delete("name")` çağırın (worker, handler'ı olmayan tanımlar için warning log'lar).

### Name

| Soru | Cevap |
|---|---|
| Zorunlu mu? | Evet. `name`'in varsayılanı yok, verilmezse kod derlenmez; boş verilirse uygulama açılışta hata verir. En fazla 200 karakter. |
| Ne işe yarar? | Zamanlamanın veritabanındaki anahtarı **ve** oluşturduğu job'ların job type'ı: `jobs.enqueue("sync")` metodu zamanlama dışında çalıştırır, dashboard'da job type olarak `sync` görünür. |
| Benzersiz mi? | Evet, uygulama genelinde: başka bir recurring job ya da `@Job` aynı adı kullanamaz. |
| İki metot aynı adı alırsa? | Uygulama açılmaz: `Job type 'sync' is registered twice: Class#first and Class#second`. Başka bir yerdeki `@Job(name = "sync")` için de aynısı geçerli. |
| Neden metot adı değil? | Ad, zamanlamayla ve her job'la birlikte saklanır. Metodun adını değiştirmek onları sahipsiz bırakmamalı; bu yüzden ad açıkça yazılır ve sabit tutulur. |
| Aynı veritabanını paylaşan iki servis? | Uygulamalar arası bu fark edilemez: ikisi de aynı zamanlamayı yazar. Farklı adlar ya da farklı bir `taskdule.jdbc.table-prefix` kullanın. |

## Kodda, lambda ile

```java
@Component
class Schedules {
    Schedules(RecurringJobs recurring, CleanupService cleanup, Mailer mailer) {
        recurring.register("cleanup", "@every 1h", context -> cleanup.run());
        recurring.register(RecurringJobDefinition.builder("digest", "digest")
                        .cron("0 0 8 * * MON-FRI")
                        .zone(ZoneId.of("Europe/Istanbul"))
                        .misfirePolicy(MisfirePolicy.SKIP)
                        .build(),
                new JobOptions("mail", 3, null, Duration.ofMinutes(5)),
                context -> mailer.sendDigest());
    }
}
```

Zamanlama veritabanına gider, lambda bellekte kalır: lambda'ya dair hiçbir şey serialize edilmez.
Bunu **her instance'ta, açılışta** çağırın (constructor'da veya `@PostConstruct` içinde). Daha
sonra çağrılırsa exception fırlatır, çünkü başka hiçbir instance onu çalıştıramaz.

## Runtime'da, mevcut bir job type için

Kullanıcıların ayarladığı zamanlamalar (müşteri başına, tenant başına) her instance'ta bulunan bir
job type'ı işaret eder:

```java
recurringJobs.register(RecurringJobDefinition.builder("report:" + customerId, "monthly-report")
        .cron("0 0 8 1 * *")
        .zone(customerZone)
        .payload(new ReportRequest(customerId))
        .build());

recurringJobs.pause("report:42");
recurringJobs.resume("report:42");
recurringJobs.trigger("report:42");     // zamanlamadan bağımsız, şimdi bir çalıştırma
recurringJobs.delete("report:42");
recurringJobs.list();                    // sonraki ve son çalıştırmalarıyla tüm tanımlar
```

`register` bir upsert'tür: aynı tanımı tekrar göndermek hiçbir şeyi değiştirmez; farklı bir
zamanlama veya zone ise sonraki çalıştırmayı yeniden hesaplar.

## Zamanlamalar

| Biçim | Örnek | |
|---|---|---|
| Cron, 6 alan | `0 30 9 * * MON-FRI` | saniye dakika saat ayın-günü ay haftanın-günü |
| Cron, 5 alan | `30 9 * * MON-FRI` | dakika saat ayın-günü ay haftanın-günü |
| Makro | `@hourly` `@daily` `@weekly` `@monthly` `@yearly` | |
| Aralık | `@every 15m`, `@every PT1H` | bir önceki çalıştırmadan itibaren |

Cron alanları `*`, `1,15` gibi listeleri, `MON-FRI` gibi aralıkları, `*/5` ve `10-50/10` gibi
adımları, ay ve gün isimlerini ve Pazar için `7`'yi destekler. Ayın günü ve haftanın günü
**ikisi birden** eşleşmelidir. Desteklenmeyenler: `L`, `W`, `#`, `?`. Cron, job'ın zone'unda
(varsayılan UTC) yaz saati dahil hesaplanır: o gün var olmayan bir saat atlanır, iki kez yaşanan
bir saat ise tek sefer çalışır.

## Policy'ler

| `misfirePolicy` (hiçbir instance ayakta değilken kaçırılan, 1 dakikadan fazla geciken çalıştırmalar) | |
|---|---|
| `FIRE_ONCE` (varsayılan) | Kaçırılanların hepsi için şimdi tek bir çalıştırma |
| `SKIP` | Telafi yok; bir sonraki planlanan zamandan devam |
| `CATCH_UP` | Kaçırılan her çalıştırma için bir job (en fazla 100) |

| `overlapPolicy` (önceki çalıştırma henüz bitmedi) | |
|---|---|
| `SKIP` (varsayılan) | Bu çalıştırmayı oluşturma |
| `QUEUE` | Bekle; önceki biter bitmez oluştur |
| `ALLOW` | Yine de oluştur; çalıştırmalar paralel yürüyebilir |
