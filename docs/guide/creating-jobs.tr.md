# Job oluşturma

[🇬🇧 English](creating-jobs.md) | 🇹🇷 Türkçe

`Jobs`'u inject edin. Aşağıdaki yolların hepsi `JobId` döner.

## Method reference ile

Compiler tarafından kontrol edilir, IDE'deki rename'lerle birlikte güncellenir. Sizin tarafınızda
hiçbir şey çağrılmaz ve bytecode analiz edilmez: reference yalnızca `@Job` method'unu işaret eder.

```java
jobs.enqueue(ReportJobs::rebuild);                                    // ()
jobs.enqueue(ReportJobs::rebuild);                                    // (JobContext)
jobs.enqueue(MailJobs::sendWelcome, new Welcome(email));              // (payload [, JobContext])
jobs.enqueue(MailJobs::send, to, subject);                            // iki argüman
jobs.enqueue(MailJobs::sendLocalized, to, subject, Locale.GERMAN);    // üç argüman

jobs.schedule(MailJobs::sendWelcome, new Welcome(email), Instant.now().plus(5, ChronoUnit.DAYS));
jobs.schedule(MailJobs::send, to, subject, Instant.now().plus(Duration.ofHours(1)));
```

Lambda'lar (`() -> mail.send(x)`) anlaşılır bir hatayla reddedilir. Job method'larını overload
etmeyin: reference belirsiz hale gelir.

## Handler sınıfı ile

```java
jobs.enqueue(SendWelcomeEmailJob.class, new Welcome(email));
jobs.schedule(SendWelcomeEmailJob.class, new Welcome(email), runAt);
```

## İsim ile

Başka bir yerde, ya da aynı veritabanını paylaşan başka bir uygulamada tanımlanmış job type'lar için:

```java
jobs.enqueue("send-welcome-email", new Welcome(email));
jobs.schedule("send-welcome-email", new Welcome(email), runAt);
jobs.enqueue("send-email", JobArguments.of(to, subject));   // birden fazla argüman
```

## Tüm ayarlarla

Yukarıdaki her yolun bir `JobRequest.builder(...)` karşılığı var:

```java
jobs.submit(JobRequest.builder(MailJobs::sendWelcome, new Welcome(email))
        .name("Welcome mail for " + email)    // görünen isim (dashboard)
        .queue("mail")
        .priority(10)                         // yüksek olan önce
        .maxAttempts(3)
        .timeout(Duration.ofMinutes(2))
        .runAt(Instant.now().plusSeconds(30))
        .idempotencyKey("welcome:" + userId)  // her key ve job type için en fazla bir job
        .correlationId("order-" + orderId)    // ilişkili job'ları bulmak için serbest metin
        .build());
```

Ayarlar her job için şu sırayla belirlenir: **request → `@Job` → `taskdule.jobs.*` → built-in varsayılan**.

## Transaction içinde

Spring'in transaction yönetimiyle job satırı, transaction'ın connection'ı üzerinden yazılır:

```java
@Transactional
public void register(User user) {
    users.save(user);
    jobs.enqueue(MailJobs::sendWelcome, new Welcome(user.email()));  // yalnızca commit başarılı olursa
}
```

Transaction dışında job anında commit edilir.

## Idempotency

`idempotencyKey`, job oluşturmayı tekrarlamayı güvenli hale getirir (retry edilen bir HTTP
isteği, tekrar teslim edilen bir mesaj): aynı key ve job type'a sahip bir job zaten varsa
**yeni job oluşturulmaz ve mevcut job'ın id'si döner**. Birden fazla instance'tan gelen eşzamanlı
oluşturma istekleri bir unique index üzerinde yarışır; tam olarak biri kazanır (load test ile
doğrulandı: aynı 2.500 key'i aynı anda oluşturan 40 job). Key, job silinene kadar dolu kalır;
[retention](../operations/database.tr.md#retention) ile silinmesi de buna dahil.
