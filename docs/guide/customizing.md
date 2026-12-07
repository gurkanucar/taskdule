# Customizing

🇬🇧 English | [🇹🇷 Türkçe](customizing.tr.md)

Every bean is created only if you have not defined one of the same type:

| Bean | Default | Why replace it |
|---|---|---|
| `JobSerializer` | `JacksonJobSerializer` with its own mapper | Other JSON settings or library. Keep it stable: stored payloads must stay readable. |
| `RetryPolicy` | `ExponentialBackoffRetryPolicy` from `taskdule.retry` | Different rules per exception or job type |
| `ConnectionProvider` | Spring-transaction-aware `DataSource` access | Another `DataSource` for Taskdule |
| `JobStore`, `RecurringJobStore` | JDBC | Other storage |
| `Jobs`, `RecurringJobs`, `JobHandlerRegistry` | | Rarely |

```java
@Bean
RetryPolicy retryPolicy() {
    ExponentialBackoffRetryPolicy backoff = ExponentialBackoffRetryPolicy.defaults();
    return (context, failure) -> failure instanceof HttpTimeoutException
            ? RetryDecision.retry(Duration.ofSeconds(10), "timeout")
            : backoff.evaluate(context, failure);
}
```

To keep Taskdule's tables in another database, define a `ConnectionProvider` bean:
`new DataSourceConnectionProvider(otherDataSource)` (jobs are then not part of your application's
transactions).
