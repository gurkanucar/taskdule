# Hatalar ve retry'lar

[🇬🇧 English](failures-and-retries.md) | 🇹🇷 Türkçe

Ne olacağını, job'ın fırlattığı exception belirler:

```mermaid
flowchart TD
    fail["Job exception fırlatır"] --> nr{"Cause zincirinde<br/>NonRetryableJobException var mı?"}
    nr -->|evet| failed["FAILED"]
    nr -->|hayır| def{"DeferredJobException mı?"}
    def -->|evet| deferred["Belirtilen süre sonra RETRYING<br/>deneme sayılmaz"]
    def -->|hayır| left{"Deneme hakkı kaldı mı?"}
    left -->|hayır| failed
    left -->|evet| ra{"Süre belirtilmiş bir<br/>RetryableJobException mı?"}
    ra -->|evet| exact["Tam o süre sonra RETRYING"]
    ra -->|hayır| backoff["Exponential backoff sonrası RETRYING<br/>30s, 1m, 2m ... en fazla 1h"]
```

| Fırlatılan | Sonuç |
|---|---|
| Herhangi bir exception | Deneme hakkı kaldıkça exponential backoff ile retry, sonra `FAILED` |
| `RetryableJobException("msg", Duration.ofMinutes(5))` | Tam olarak o süre sonra retry |
| `NonRetryableJobException` (cause olarak da) | Hemen `FAILED` |
| `DeferredJobException(delay, "msg")` | `delay` sonrasında tekrar çalışır; **deneme sayılmaz** ("şimdi değil" durumları için: rate limit'ler, bakım pencereleri) |
| Timeout | `JobTimeoutException`, diğer exception'lar gibi ele alınır |
| Payload okunamıyor (ör. uyumsuz bir sınıf değişikliği) | `FAILED`, retry edilmez |

## Backoff

`initial-delay × multiplier^(attempt-1)`, en fazla `max-delay` olacak şekilde; `jitter` açıksa
gecikmenin yarısı ile tamamı arasında rastgele bir değer. Varsayılanlar: 30s, 1m, 2m, 4m ... 1h'e kadar.

```yaml
taskdule:
  jobs:
    max-attempts: 5        # ilki dahil tüm çalışmalar
  retry:
    initial-delay: 30s
    max-delay: 1h
    multiplier: 2.0
    jitter: true
```

Job type bazında `@Job(maxAttempts = 3)`, job bazında `JobRequest.maxAttempts(3)`.

## Hatalar ve deneme geçmişi

Son hata (mesaj ve stack trace, en fazla 4.000 karakter) job üzerinde, her denemenin hatası da
deneme geçmişinde saklanır. Job sonunda başarılı olursa son hata temizlenir; önceki
denemelerin hataları geçmişte kalır.

```java
JobInfo job = jobs.get(id).orElseThrow();
job.lastError();                            // mesaj + stack trace
List<JobAttempt> history = jobs.getAttempts(id);
```

```
#1  worker-2  RETRY_SCHEDULED  java.net.ConnectException: Connection refused ...
#2  worker-4  RETRY_SCHEDULED  java.net.ConnectException: Connection refused ...
#3  worker-1  SUCCEEDED
```

`jobs.retry(id)`, `FAILED` ya da `CANCELLED` durumundaki bir job'ı deneme sayacını sıfırlayarak
tekrar çalıştırır.

## Bilinmeyen job type'lar

Hiçbir instance'ın çalıştıramadığı bir job type (handler yok, örneğin rolling deployment
sırasında), onu tanıyan bir worker alana kadar deneme sayılmadan birer dakika ertelenir.

## Özel policy

Bir `RetryPolicy` bean'i tanımlayın (bkz. [Özelleştirme](customizing.tr.md)).
