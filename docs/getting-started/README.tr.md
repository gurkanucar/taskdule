# Başlarken

[🇬🇧 English](README.md) | 🇹🇷 Türkçe

Taskdule, Java ve Spring Boot uygulamaları için arka plan job'larını çalıştırır ve bunları zaten
kullandığınız veritabanında saklar. Job'lar restart'lardan etkilenmez, herhangi bir instance'ta
çalışabilir, hata durumunda retry edilir ve zamanlanmış ya da tekrarlayan şekilde kurulabilir.
Ne message broker'a ne de ekstra bir sunucuya ihtiyaç var.

![Taskdule dashboard'u: her status'tan job'lar, sayılar ve filtreler](../public/images/dashboard-jobs.png)

## Nasıl çalışır

Bir **job**, veritabanınızdaki bir satırdır: bir job type (bir isim), bir payload (JSON), bir
status ve birkaç ayar. Her job type'ın ne yapacağını sizin kodunuz belirler; Taskdule job'ları
saklar ve çalıştırır.

```mermaid
flowchart LR
    code["Sizin kodunuz<br/>jobs.enqueue(...)"] -->|INSERT| jobs[("taskdule_jobs")]
    rec[("taskdule_recurring_jobs")] -->|planlanan her zaman için bir job| jobs
    subgraph instances["Uygulama instance'ları (istediğiniz kadar)"]
        w1["Worker A"]
        w2["Worker B"]
        w3["Worker C"]
    end
    jobs <-->|claim, heartbeat, sonuç| w1
    jobs <-->|claim, heartbeat, sonuç| w2
    jobs <-->|claim, heartbeat, sonuç| w3
    w1 & w2 & w3 -->|her deneme için bir satır| att[("taskdule_job_attempts")]
```

- Her uygulama instance'ındaki **worker**'lar tabloyu polling ile tarar ve zamanı gelen job'ları
  her job için bir `UPDATE ... SET status = 'RUNNING' WHERE id = ? AND status = 'PENDING'` ile
  **claim** eder. Bu update yalnızca bir worker'da eşleşebildiği için bir job'ı tek bir worker
  kazanır. Her worker aynı önceliğe sahip sıradaki job'lar arasından rastgele seçtiği için
  worker'lar nadiren aynı satır için yarışır. Job'lar virtual thread'lerde çalışır.
- Çalışan bir job, worker'ının yenilediği bir **lease** tutar (heartbeat). Instance ölürse lease
  süresi dolar ve job'ı başka bir instance yeniden çalıştırır.
- Bir job çalışırken açık bir veritabanı transaction'ı bulunmaz.

### Garantiler

| | |
|---|---|
| Teslim | **En az bir kez.** Bir job, ancak instance'ı sonuç kaydedilmeden önce ölürse (ya da lease'ini kaybederse) tekrar çalışır. İkinci bir çalışmanın zarar vereceği yerlerde handler'larınızı idempotent yazın. |
| Kalıcılık | Job'lar restart, crash ve deployment'lardan etkilenmez. |
| Transaction'lar | Bir Spring transaction'ı içinde oluşturulan job o transaction'ın içinde saklanır: rollback olursa verilerinizle birlikte geri alınır. |
| Tekillik | Idempotency key ile, her key ve job type için en fazla bir job. Tekrarlayan bir job, instance sayısı ne olursa olsun planlanan her zaman için tek bir job oluşturur. |
| Sıralama | Önce yüksek öncelik, sonra en eski; ama **best effort**: job'lar paralel çalışır ve retry'lar sırayı değiştirir. |

### Job status'ları

```mermaid
stateDiagram-v2
    direction LR
    [*] --> PENDING: enqueue
    [*] --> SCHEDULED: schedule (runAt gelecekte)
    SCHEDULED --> PENDING: runAt zamanı geldi
    PENDING --> RUNNING: bir worker claim etti
    RUNNING --> SUCCEEDED
    RUNNING --> RETRYING: başarısız, deneme hakkı var
    RETRYING --> PENDING: retry bekleme süresi doldu
    RUNNING --> FAILED: deneme hakkı kalmadı / retry edilemez
    RUNNING --> RETRYING: instance öldü (lease süresi doldu)
    PENDING --> CANCELLED: cancel
    SCHEDULED --> CANCELLED: cancel
    RETRYING --> CANCELLED: cancel
    RUNNING --> CANCELLED: cancel (job interrupt edilir)
    FAILED --> PENDING: retry
    CANCELLED --> PENDING: retry
    SUCCEEDED --> [*]: retention ile silinir
    FAILED --> [*]: retention ile silinir
```

## Kurulum

Gereksinimler: Java 21+, Spring Boot 4 ve [desteklenen veritabanlarından](../operations/database.tr.md) biri.

Kütüphane [JitPack](https://jitpack.io/#gurkanucar/taskdule) üzerinden yayınlanıyor.

::: code-group

```kotlin [Gradle (Kotlin)]
repositories {
    mavenCentral()
    maven("https://jitpack.io")
}
dependencies {
    implementation("com.github.gurkanucar.taskdule:taskdule-spring-boot-starter:<version>")
    // opsiyonel web dashboard'u (Spring MVC uygulamaları için)
    implementation("com.github.gurkanucar.taskdule:taskdule-spring-boot-dashboard:<version>")
}
```

```xml [Maven]
<repositories>
  <repository>
    <id>jitpack.io</id>
    <url>https://jitpack.io</url>
  </repository>
</repositories>

<dependency>
  <groupId>com.github.gurkanucar.taskdule</groupId>
  <artifactId>taskdule-spring-boot-starter</artifactId>
  <version>VERSION</version>
</dependency>
```

:::

Starter, uygulamanızın `DataSource`'unu kullanır. Varsayılan ayarlarla tablolarını startup'ta
kendisi oluşturur; tabloları kendiniz oluşturmak için [Veritabanı](../operations/database.tr.md#tabloları-kim-oluşturur)
sayfasına bakın.

| Modül | İçerik |
|---|---|
| `taskdule-core` | API, worker, retry'lar, tekrarlayan job'lar. Spring yok, JSON kütüphanesi yok. |
| `taskdule-jdbc` | Düz JDBC üzerinde storage, schema script'leri |
| `taskdule-jackson` | Jackson 3 ile JSON serialization |
| `taskdule-spring-boot-autoconfigure` | Spring Boot entegrasyonu |
| `taskdule-spring-boot-starter` | Eklemeniz gereken dependency |
| `taskdule-spring-boot-dashboard` | Opsiyonel dashboard |

## İlk job'ınız

1. Job'ı yazın: bir Spring bean'inde `@Job` ile işaretlenmiş bir method.

   ```java
   @Service
   public class MailJobs {

       @Job(name = "send-welcome-email", maxAttempts = 5, timeout = "2m")
       public void sendWelcome(Welcome welcome) {
           mailer.send(welcome.email(), "Welcome!");
       }
   }

   public record Welcome(String email) {}
   ```

2. `Jobs` bean'i ile job oluşturun.

   ```java
   @Service
   public class SignupService {

       private final Jobs jobs;

       @Transactional
       public void register(User user) {
           users.save(user);
           jobs.enqueue(MailJobs::sendWelcome, new Welcome(user.email()));      // hemen
           jobs.schedule(MailJobs::sendWelcome, new Welcome(user.email()),
                   Instant.now().plus(3, ChronoUnit.DAYS));                     // sonra
       }
   }
   ```

3. Uygulamayı başlatın. Worker job'ı poll interval içinde (varsayılan 2 saniye) alır, hata
   olursa retry eder ve her denemeyi kaydeder.

4. İsterseniz [dashboard](../operations/monitoring.tr.md#dashboard) üzerinden takip edin:

   ```yaml
   taskdule:
     dashboard:
       enabled: true   # http://localhost:8080/taskdule
   ```

   Her job'ın payload'ı, sonucu ve denemelerinin geçmişi, başarısız olanların hatasıyla birlikte
   görünür:

   ![İkinci denemesinde başarılı olan bir job ve deneme geçmişi](../public/images/dashboard-job-detail.png)

## Sonraki adımlar

- [Kullanım senaryoları](../use-cases/README.tr.md): mail ile export, bildirimler, retry'lı REST
  entegrasyonları, toplu işler ve başka bir aracın daha uygun olduğu durumlar
- Tüm biçimleriyle [job tanımlama](../guide/defining-jobs.tr.md) ve [job oluşturma](../guide/creating-jobs.tr.md)
- [Hatalar ve retry'lar](../guide/failures-and-retries.tr.md)
- [Tekrarlayan job'lar](../guide/recurring-jobs.tr.md)
- [Birden fazla instance çalıştırma](../operations/multiple-instances.tr.md)
- [Konfigürasyon referansı](../operations/configuration.tr.md)
- [SSS](../faq/README.tr.md)
