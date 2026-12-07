# Özelleştirme

[🇬🇧 English](customizing.md) | 🇹🇷 Türkçe

Her bean, yalnızca aynı tipte bir bean'i siz tanımlamadıysanız oluşturulur:

| Bean | Varsayılan | Neden değiştirilir |
|---|---|---|
| `JobSerializer` | Kendi mapper'ıyla `JacksonJobSerializer` | Farklı JSON ayarları veya kütüphane. Kararlı tutun: kayıtlı payload'lar okunabilir kalmalı. |
| `RetryPolicy` | `taskdule.retry` ayarlarından `ExponentialBackoffRetryPolicy` | Exception veya job type başına farklı kurallar |
| `ConnectionProvider` | Spring transaction'larını bilen `DataSource` erişimi | Taskdule için başka bir `DataSource` |
| `JobStore`, `RecurringJobStore` | JDBC | Başka bir depolama |
| `Jobs`, `RecurringJobs`, `JobHandlerRegistry` | | Nadiren |

```java
@Bean
RetryPolicy retryPolicy() {
    ExponentialBackoffRetryPolicy backoff = ExponentialBackoffRetryPolicy.defaults();
    return (context, failure) -> failure instanceof HttpTimeoutException
            ? RetryDecision.retry(Duration.ofSeconds(10), "timeout")
            : backoff.evaluate(context, failure);
}
```

Taskdule'ün tablolarını başka bir veritabanında tutmak için bir `ConnectionProvider` bean'i
tanımlayın: `new DataSourceConnectionProvider(otherDataSource)` (bu durumda job'lar uygulamanızın
transaction'larına dahil olmaz).
