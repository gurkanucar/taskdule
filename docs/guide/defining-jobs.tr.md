# Job tanımlama

[🇬🇧 English](defining-jobs.md) | 🇹🇷 Türkçe

Bir job type, bir **isim** ve onu çalıştıran koddan oluşur. Job çalıştıran her instance bunu
startup'ta tanımlamak zorundadır. Dört yolu var; hepsi bir arada kullanılabilir.

## `@Job` ile bir bean method'u (önerilen)

```java
@Service
public class MailJobs {

    @Job(name = "send-welcome-email", queue = "mail", maxAttempts = 5, timeout = "2m")
    public void sendWelcome(Welcome welcome) { ... }

    @Job(name = "send-email")
    public void send(String to, String subject, JobContext context) { ... }   // birden fazla argüman

    @Job(name = "monthly-report", priority = 5)
    public ReportFile report(ReportRequest request) { ... }                    // sonuç saklanır
}
```

- Parametreler: istediğiniz sayıda payload parametresi ve opsiyonel bir `JobContext`, sıra fark
  etmez. Her payload değeri JSON'a serialize edilebilir olmalı.
- Dönüş değeri job'ın sonucu olarak saklanır (`jobs.getResult(id, ReportFile.class)`).
- `@Job` attribute'ları, hepsi opsiyonel:

| Attribute | Anlamı | Varsayılan |
|---|---|---|
| `name` | Veritabanında saklanan job type. **Mutlaka verin**: böylece method'un adını değiştirmek güvenli olur. | `ClassName#method` |
| `queue` | Varsayılan queue | `taskdule.jobs.default-queue` |
| `maxAttempts` | İlk çalışma dahil deneme sayısı | `taskdule.jobs.max-attempts` |
| `priority` | Yüksek olan önce çalışır | `0` |
| `timeout` | Deneme başına: `500ms`, `30s`, `5m`, `2h`, `1d` ya da ISO `PT30S` | `taskdule.jobs.timeout` (yok) |

## Bir `JobHandler` sınıfı

```java
@Component
@Job(name = "send-welcome-email", queue = "mail")
public class SendWelcomeEmailJob implements JobHandler<Welcome, WelcomeResult> {

    @Override
    public WelcomeResult execute(Welcome payload, JobContext context) throws Exception { ... }
}
```

`@Job` olmadan job type, sınıfın fully qualified adı olur.

## Tekrarlayan job'lar

Bir method üzerinde `@RecurringJob` ya da lambda ile kod; bkz. [Tekrarlayan job'lar](recurring-jobs.tr.md).

## Annotation olmadan, kodla

```java
registry.register("resize-image", ImageRef.class, Void.class,
        (ImageRef image, JobContext context) -> { resize(image); return null; },
        new JobOptions("images", 3, null, Duration.ofMinutes(5)));   // queue, deneme sayısı, öncelik, timeout
```

`JobHandlerRegistry` bir bean'dir. Kaydı bir constructor'da ya da `@PostConstruct` içinde yapın.

**Yalnızca startup'ta.** Uygulama başladıktan sonra (Spring context hazır olduğunda ya da worker
başladığında) yeni bir job type eklemek `IllegalStateException` fırlatır: sonradan eklenen bir
handler yalnızca tek bir instance'ta var olur ve restart'ta kaybolur; dolayısıyla o job'lar diğer
instance'larda sonsuza kadar bekler.

### `JobContext`

| Method | |
|---|---|
| `jobId()`, `jobType()`, `jobName()`, `queue()`, `correlationId()` | Job hakkında bilgiler |
| `attempt()`, `maxAttempts()`, `isLastAttempt()` | Deneme numarası, 1'den başlar |
| `isCancellationRequested()` | Uzun döngülerde kontrol edin (bkz. [Timeout ve iptal](timeouts-and-cancellation.tr.md)) |
