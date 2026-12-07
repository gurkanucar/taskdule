# Sıkça sorulan sorular

[🇬🇧 English](README.md) | 🇹🇷 Türkçe


## Temeller

### Taskdule nedir?
Java ve Spring Boot için, mevcut veritabanınızı queue olarak kullanan bir background job
kütüphanesi. Job'lar restart'larda kaybolmaz, herhangi bir instance'ta çalışabilir, hata alınca
retry edilir; ileri bir zamana planlanabilir ya da recurring olarak tanımlanabilir. Message broker
yok, ekstra sunucu yok.

### Neye ihtiyacım var?
Java 21+, Spring Boot 4 ve PostgreSQL, MySQL, MariaDB, Oracle ya da H2. Projeye
`taskdule-spring-boot-starter`'ı eklemeniz yeterli; uygulamanızın `DataSource`'unu kullanır.

### Uygulamamın yanında ayrıca bir şey çalıştırmam gerekiyor mu?
Hayır. Uygulamanızın her instance'ı aynı zamanda bir worker'dır (kapatmadığınız sürece). Dashboard
da uygulamanızın içinde çalışan opsiyonel bir modül.

### Ne zaman kullanmamalıyım?
Saniyede on binlerce mesaj, katı sıralama ya da farklı sistemler arasında mesaj taşıma
gerekiyorsa bir message broker kullanın (Kafka, RabbitMQ). Taskdule, kendi uygulamanızın arka
planda yaptığı işler için.


## Job oluşturma ve tanımlama

### Nasıl job oluştururum?
```java
jobs.enqueue(MailJobs::sendWelcome, new Welcome(email));            // şimdi
jobs.schedule(MailJobs::sendWelcome, new Welcome(email),
        Instant.now().plus(5, ChronoUnit.DAYS));                     // sonra
```
Tüm varyasyonlar (class ile, isimle, option'larla) için [Job oluşturma](../guide/creating-jobs.tr.md)'e bakın.

### Bir job'un ne yapacağını nasıl tanımlarım?
Bir Spring bean'inin method'una `@Job(name = "...")` koyun ya da `JobHandler<P, R>`'ı implement
edin. Bkz. [Job tanımlama](../guide/defining-jobs.tr.md).

### `() -> mailService.send(email)` gibi bir lambda ile job oluşturabilir miyim?
Hayır, bilerek böyle. Bir lambda'nın "şu yakalanmış değerlerle şu kod" olarak saklanıp daha sonra
başka bir yerde çalıştırılması gerekir; bu da bytecode analizi ister ve refactoring'de ya da
compiler değişikliklerinde bozulur. Method reference'lar aynı kolaylığı güvenli şekilde sağlar:
`jobs.enqueue(MailService::send, email)`.
Recurring job'larda ise lambda'ya *izin var*, çünkü startup'ta her instance'ta register edilir ve
hiçbir zaman saklanmaz: `recurringJobs.register("cleanup", "@every 1h", ctx -> cleanup.run())`.

### Bir job method'u kaç parametre alabilir?
Sıfır ile üç arası payload parametresi, artı opsiyonel bir `JobContext`. Daha fazlası lazımsa tek
bir payload olarak record kullanın.

### Payload ne olabilir?
Jackson'ın serialize edebildiği her şey: record'lar, class'lar, list'ler, map'ler, tarihler,
`String`, sayılar. Küçük tutun: entity'nin ya da dosyanın kendisini değil, id'lerini saklayın.

### Bir job sonuç döndürebilir mi?
Evet. Dönüş değeri JSON olarak saklanır: `jobs.getResult(id, ReportFile.class)`.

### Transaction içinde job oluşturabilir miyim?
Evet. `@Transactional` bir method'da job aynı transaction içinde yazılır: transaction rollback
olursa job da hiç oluşmamış olur. Transaction dışında ise hemen commit edilir.

### Aynı job'un iki kez oluşmasını nasıl engellerim?
Bir idempotency key verin: `JobRequest.builder(...).idempotencyKey("welcome:" + userId)`. Aynı key ve
job type ile yapılan ikinci create, yeni bir şey oluşturmadan mevcut job'un id'sini döner; birden
fazla instance aynı anda denese bile.

### Priority, queue, timeout veya deneme sayısını job bazında ayarlayabilir miyim?
Evet; bir type'ın tüm job'ları için `@Job(...)` üzerinde, tek bir job için `JobRequest` üzerinde.
Request `@Job`'u ezer, `@Job` da `taskdule.jobs.*`'ı ezer.

### Job type'larını runtime'da tanımlayabilir miyim?
Hayır: her job type, job çalıştıran her instance'ta startup'ta mevcut olmalı; sonradan eklemeye
çalışmak exception fırlatır. Sadece bir instance'ın bildiği bir type, job'larının diğer
instance'larda takılıp kalmasına ve restart'ta ortadan kaybolmasına yol açar. Runtime'da
*yapabileceğiniz* şey, mevcut type'lar için job ve recurring schedule oluşturmak.


## Hatalar, retry'lar ve geçmiş

### Exponential backoff var mı?
Var: varsayılan olarak 30s, 1m, 2m, 4m ... şeklinde 1h'e kadar, jitter ile birlikte (değerin yarısı
ile tamamı arasında rastgele bir gecikme), böylece başarısız job'lar hep aynı anda retry edilmez.
`taskdule.retry` altından ayarlanır.

### Bir job kaç kez retry edilir?
`max-attempts` ilk çalışma dahil tüm çalışmaları sayar; varsayılanı 5. Type bazında:
`@Job(maxAttempts = 3)`; job bazında: `JobRequest.maxAttempts(3)`.

### Asla düzelmeyecek hatalarda retry'ı nasıl durdururum?
`NonRetryableJobException` fırlatın (cause olarak da çalışır). Job hemen fail olur.

### Job kendi retry gecikmesine karar verebilir mi?
Evet: `throw new RetryableJobException("rate limited", Duration.ofMinutes(5))`.

### Deneme hakkı harcamadan "şimdi değil, sonra tekrar dene" diyebilir miyim?
`throw new DeferredJobException(Duration.ofMinutes(10), "maintenance window")`. Job daha sonra
tekrar çalışır ve bu deneme sayılmaz.

### Hatalar saklanıyor mu?
Evet. Job son hatasını saklar (mesaj ve stack trace, en fazla 4.000 karakter):
`jobs.get(id).orElseThrow().lastError()`. Her deneme de kendi hatasını ayrıca tutar. Hatalı
denemelerden sonra başarılı olan bir job'ın son hatası temizlenir; önceki hatalar geçmişinde kalır.

### Retry geçmişi var mı?
Var. Biten her deneme `taskdule_job_attempts` tablosunda bir satırdır: deneme numarası, worker,
başlangıç ve bitiş zamanı, sonuç ve hata. `jobs.getAttempts(id)` ile ya da dashboard'dan
okuyabilirsiniz.

| Sonuç | Anlamı |
|---|---|
| `SUCCEEDED` | Tamamlandı |
| `RETRY_SCHEDULED` | Başarısız oldu, retry edilecek |
| `DEFERRED` | Deneme sayılmadan ertelendi |
| `FAILED` | Kalıcı olarak başarısız oldu |
| `LEASE_EXPIRED` | Instance'ı öldü; job'u başka bir instance devraldı |
| `ABANDONED` | İptal edildikten sonra bitti; sonuç atıldı |

### Bir job kalıcı olarak fail oldu. Tekrar çalıştırabilir miyim?
`jobs.retry(id)` (ya da dashboard'daki "Retry"), `FAILED` veya `CANCELLED` durumdaki bir job'u deneme
sayısını sıfırlayarak yeniden çalıştırır.

### Kendi retry kurallarımı kullanabilir miyim?
Bir `RetryPolicy` bean'i tanımlayın. Kendi ele almadığınız durumlar için
`ExponentialBackoffRetryPolicy`'ye delege edebilirsiniz. Bkz. [Özelleştirme](../guide/customizing.tr.md).

### Timeout'lar nasıl çalışıyor?
`@Job(timeout = "2m")`, `JobRequest.timeout(...)` ya da `taskdule.jobs.timeout`. Süre aşılınca
job'un thread'i interrupt edilir ve deneme fail olur (deneme hakkı kaldıysa retry edilir).

### Çalışmakta olan bir job'u iptal edebilir miyim?
`jobs.cancel(id)`. Job anında `CANCELLED` olarak işaretlenir; worker'ı onu bir sonraki heartbeat'te
interrupt eder. Yoğun bir döngüde çalışan kod `context.isCancellationRequested()`'i kontrol
etmeli.


## Recurring job'lar

### Bir şeyi saatte bir ya da hafta içi her gün 9'da nasıl çalıştırırım?
```java
@RecurringJob(name = "cleanup", every = "1h")
public void cleanup() { ... }

@RecurringJob(name = "digest", cron = "0 0 9 * * MON-FRI", zone = "Europe/Istanbul")
public void digest() { ... }
```

### 5 instance varsa recurring job 5 kez mi çalışır?
Hayır. Instance sayısı ne olursa olsun, her planlanan zaman için tam olarak bir job oluşur.

### Planlanan zamanda bütün instance'lar kapalıysa ne olur?
`misfirePolicy`: `FIRE_ONCE` (varsayılan, bir kez telafi çalışması), `SKIP` ya da `CATCH_UP` (kaçırılan
her zaman için bir çalışma, en fazla 100).

### Önceki çalışma hâlâ devam ediyorsa ne olur?
`overlapPolicy`: `SKIP` (varsayılan), `QUEUE` (önceki biter bitmez çalışır) ya da `ALLOW` (paralel çalışır).

### Kullanıcılar runtime'da kendi schedule'larını oluşturabilir mi?
Evet, mevcut bir job type için:
`recurringJobs.register(RecurringJobDefinition.builder("report:42", "monthly-report").cron("0 0 8 1 * *").payload(...).build())`.
`pause`, `resume`, `trigger` ve `delete` de mevcut.

### Koddan bir `@RecurringJob`'u kaldırdım. Artık tamamen gitti mi?
Veritabanından gitmedi: `recurringJobs.delete("name")`'yi çağırın. O zamana kadar her worker, bunun için
handler'ı olmadığına dair bir uyarı loglar.

### Hangi time zone kullanılıyor?
`zone` vermediğiniz sürece UTC. Yaz saati geçişleri de ele alınır: atlanan saat çalışmaz, tekrar
eden saat bir kez çalışır.


## Birden fazla instance çalıştırmak

### Çok sayıda instance çalıştırmak güvenli mi?
Evet, temel tasarım hedefi zaten bu. Her instance aynı tabloyu polling ile sorgular; bir job atomik
bir update ile claim edilir, dolayısıyla onu yalnızca tek bir instance alır. Load test, 200.000 job'a
karşı 4 instance çalıştırır ve hiçbirinin kaybolmadığını ya da iki kez çalışmadığını doğrular.

### Bir instance job'un ortasında çökerse ne olur?
Job'un lease'i artık yenilenmez. `lease.duration` (varsayılan 60s) dolduktan sonra başka bir
instance onu yeniden çalıştırır ve geçmişte `LEASE_EXPIRED` görünür.

### Peki normal bir shutdown ya da deployment sırasında?
Instance yeni job almayı bırakır ve çalışan job'ların bitmesi için `worker.shutdown-timeout` (30s)
kadar bekler. Bu sürenin sonunda hâlâ çalışan job'lar, çökme sonrasındaki gibi kurtarılır.

### Yani bir job iki kez çalışabilir mi?
Evet, ama sadece tek bir durumda: instance iş bittikten sonra ama sonuç kaydedilmeden önce öldüyse
(ya da veritabanı bağlantısını kaybettiyse). Bu "at least once" teslimattır; çökmelere dayanıklı her
queue'da durum aynıdır. Tekrarlanmaması gereken job'ları idempotent yazın (önce bir status kontrol
edin, sağlayıcının idempotency key'ini kullanın, unique constraint kullanın).

### Bazı instance'lar sadece job oluştursun, diğerleri sadece çalıştırsın diyebilir miyim?
Evet: sadece job oluşturması gereken instance'larda `taskdule.worker.enabled=false`.

### Belirli instance'ları belirli queue'lara ayırabilir miyim?
Evet: o instance'larda `taskdule.worker.queues: [reports]`, geri kalanlarda da diğer queue'ları
listeleyin.

### Saatlerin senkronize olması gerekiyor mu?
Evet, kabaca (NTP ile, her sunucuda olduğu gibi). Lease'ler ve schedule'lar uygulama saatiyle
karşılaştırılır.


## Veritabanı ve depolama

### Hangi veritabanları destekleniyor?
PostgreSQL, MySQL, MariaDB, Oracle ve H2. Sadece standart SQL kullanılıyor. SQL Server henüz
desteklenmiyor.

### Hangi tablolar oluşturuluyor?
`taskdule_jobs`, `taskdule_job_attempts`, `taskdule_recurring_jobs`. Prefix'i
`taskdule.jdbc.table-prefix` ile değiştirebilirsiniz.

### Uygulamamın DDL yetkisi yok / Flyway ya da Liquibase kullanıyoruz.
`taskdule.jdbc.initialize-schema: false` yapın ve `taskdule-jdbc` jar'ındaki
`META-INF/taskdule/schema/` altından veritabanınıza uygun script'i çalıştırın (`postgresql.sql`, MySQL ve
MariaDB için `mysql.sql`, `oracle.sql`, `h2.sql`). Taskdule bu durumda startup'ta tabloları kontrol
eder; eksik bir şey varsa ilgili script'in adını vererek başlamayı reddeder. Bkz. [Veritabanı: tabloları kim oluşturur](../operations/database.tr.md#tabloları-kim-oluşturur).

### Her job veritabanında sonsuza kadar mı kalıyor?
Hayır. Biten job'lar geçmişleriyle birlikte `taskdule.retention.succeeded` (7 gün), `failed`
(30 gün) ve `cancelled` (7 gün) sürelerinden sonra silinir. Sonsuza kadar saklamak için değeri `0`
yapın. Bekleyen ve çalışan job'lar hiçbir zaman silinmez.

### Bir job ne kadar yer kaplar?
Bir satır, artı her deneme için bir satır. Yerin çoğunu payload, sonuç ve hata metinleri tutar.
Küçük payload'lar ve varsayılan retention ile haftada milyonlarca job bile küçük kalır.

### Taskdule uygulamamdan farklı bir veritabanı kullanabilir mi?
Evet, başka bir `DataSource` üzerinde bir `ConnectionProvider` bean'i tanımlayarak. Bu durumda job'lar
artık uygulamanızın transaction'larının bir parçası olmaz.

### Hangi index'ler var ve neden?
Bkz. [Veritabanı: index'ler](../operations/database.tr.md#indexler). Ana index, worker'ların backlog'u sıralamadan
bir sonraki job'ları priority sırasıyla bulmasını sağlar; böylece yüz binlerce bekleyen job olsa
bile claim işlemi hızlı kalır.


## Performans

### Saniyede kaç job?
Büyük ölçüde veritabanına ve job'ların ne yaptığına bağlı. [Load test](../operations/load-test.tr.md)'i kendi ortamınızda çalıştırın:
`load-test/run.sh postgres 200000`.

### Kaç connection'a ihtiyaç duyar?
Instance başına yaklaşık `worker.concurrency + 4`, artı job'larınızın kendi kullandıkları.

### Boştayken veritabanını ne sıklıkla sorgular?
Her `worker.poll-interval`'da (2s) instance başına kısa, index'li tek bir sorgu; artı sadece çalışan
job'lar için heartbeat'ler. Backlog varsa boşalan slot'lar, interval beklenmeden hemen doldurulur.

### Büyük bir backlog yavaşlatır mı?
Hayır. Claim işlemi, backlog ne kadar büyük olursa olsun index'ten sıradaki birkaç satırı okur. Load
test bunu 200.000 bekleyen job ile doğrular.


## Operasyon ve monitoring

### Bir arayüzü var mı?
Evet, `taskdule-spring-boot-dashboard`: sayılar, filtrelenebilir job listesi, detaylar, deneme
geçmişi, recurring job'lar ve aksiyonlar (retry, cancel, delete, pause, resume, run now).
`taskdule.dashboard.enabled=true` ile açılır.

### Dashboard güvenli mi?
Kendi başına değil. `/taskdule/**`'ı Spring Security ile koruyun ya da
`taskdule.dashboard.read-only=true` yapın. Bkz. [Dashboard](../operations/monitoring.tr.md#dashboard).

### Job'ları koddan sorgulayabilir miyim?
`jobs.get(id)`, `jobs.search(filter, cursor, limit)`, `jobs.countByStatus()`,
`jobs.getAttempts(id)`.

### Neler için alarm kurmalıyım?
Artan `FAILED` sayıları ve şu log mesajları: "failed permanently", "Recovered N job(s) whose
worker stopped responding", "has no handler on this worker", "Could not store the outcome".

### Taskdule'ı bir testte ya da bir profile'da nasıl kapatırım?
`taskdule.enabled=false` onu tamamen devre dışı bırakır; `taskdule.worker.enabled=false` ise job
oluşturmaya devam eder ama hiçbirini çalıştırmaz.


## Kodu güvenle değiştirmek

### Bir job method'unun ya da class'ının adını değiştirebilir miyim?
Evet, job'da `@Job(name = "...")` varsa: veritabanı method'u değil, bu ismi saklar. İsim yoksa
varsayılan `Class#method` rename ile birlikte değişir ve bekleyen job'lar handler bulamaz.
Kaybolmazlar ama bir worker o ismi tanıyana kadar bekler.

### Bir job'un ismini değiştirebilir miyim?
Bekleyen job'ları bitene kadar eski ismi koruyun; ya da yeni isimle bir job ekleyip eski job'lar
bitene kadar eskisini yerinde bırakın.

### Payload class'ını değiştirebilir miyim?
Field eklemek güvenli (eski job'lar `null` alır), field silmek de güvenli (görmezden gelinir). Bir
field'ın adını değiştirmek ya da tipini uyumsuz şekilde değiştirmek, hâlihazırda bekleyen job'ları
etkiler: okunamayan bir payload, job'u retry olmadan fail eder.

### Rolling deployment sırasında ne olur?
Eski ve yeni versiyonlar aynı tabloyu paylaşır. Bir instance'ın type'ını bilmediği job'lar başka
bir instance için ertelenir. Yeni job type'larını, onları oluşturan koddan önce worker'lara deploy
edin.


## Karşılaştırma ve sınırlar

### Spring'in `@Scheduled` ya da `@Async`'inden farkı ne?
Onlar bellekte çalışır: restart'ta iş kaybolur, her instance `@Scheduled`'ı kendisi çalıştırır ve
retry ya da geçmiş yoktur. Taskdule her job'u saklar, bir schedule'ı tüm instance'lar arasında tek
sefer çalıştırır, retry eder ve denemeleri kaydeder.

### JobRunr ya da db-scheduler'dan farkı ne?
Fikir benzer. Taskdule desteklenen her veritabanında aynı SQL'i kullanır (sadece satır limiti veritabanına göre yazılır),
serialize edilmiş lambda'lar yerine compiler'ın kontrol ettiği method reference'ları tercih eder ve
her şeyi sorgulayabileceğiniz düz tablolarda tutar.

### Job sırası garanti mi?
Önce yüksek priority, sonra en eski; ama job'lar paralel çalışır ve retry'lar sırayı değiştirir.
B job'u A job'unun sonucuna ihtiyaç duyuyorsa B'yi A'nın sonunda oluşturun.

### "Başarılı olunca X'i çalıştır" gibi callback'ler var mı?
Henüz yok. Takip eden job'u job'un kendisinin sonunda oluşturun; idempotency key ile job iki kez
çalışsa bile güvenlidir.
