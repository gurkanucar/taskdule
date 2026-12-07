# Failures and retries

🇬🇧 English | [🇹🇷 Türkçe](failures-and-retries.tr.md)

What a job throws decides what happens:

```mermaid
flowchart TD
    fail["Job throws"] --> nr{"NonRetryableJobException<br/>in the cause chain?"}
    nr -->|yes| failed["FAILED"]
    nr -->|no| def{"DeferredJobException?"}
    def -->|yes| deferred["RETRYING after its delay<br/>attempt not counted"]
    def -->|no| left{"attempts left?"}
    left -->|no| failed
    left -->|yes| ra{"RetryableJobException<br/>with a delay?"}
    ra -->|yes| exact["RETRYING after that delay"]
    ra -->|no| backoff["RETRYING after exponential backoff<br/>30s, 1m, 2m ... max 1h"]
```

| Thrown | Result |
|---|---|
| Any exception | Retry with exponential backoff while attempts remain, then `FAILED` |
| `RetryableJobException("msg", Duration.ofMinutes(5))` | Retry after exactly that delay |
| `NonRetryableJobException` (also as a cause) | `FAILED` immediately |
| `DeferredJobException(delay, "msg")` | Run again after `delay`; **the attempt is not counted** (for "not now": rate limits, maintenance windows) |
| Timeout | `JobTimeoutException`, handled like any exception |
| Payload cannot be read (e.g. incompatible class change) | `FAILED`, not retried |

## Backoff

`initial-delay × multiplier^(attempt-1)`, capped at `max-delay`; with `jitter` a random
value between half and the full delay. Defaults: 30s, 1m, 2m, 4m ... up to 1h.

```yaml
taskdule:
  jobs:
    max-attempts: 5        # all runs, including the first
  retry:
    initial-delay: 30s
    max-delay: 1h
    multiplier: 2.0
    jitter: true
```

Per job type `@Job(maxAttempts = 3)`, per job `JobRequest.maxAttempts(3)`.

## Errors and attempt history

The last error (message and stack trace, up to 4,000 characters) is stored on the job, and
every attempt's error in its history. When the job finally succeeds, its last error is
cleared; the errors of the earlier attempts stay in the history.

```java
JobInfo job = jobs.get(id).orElseThrow();
job.lastError();                            // message + stack trace
List<JobAttempt> history = jobs.getAttempts(id);
```

```
#1  worker-2  RETRY_SCHEDULED  java.net.ConnectException: Connection refused ...
#2  worker-4  RETRY_SCHEDULED  java.net.ConnectException: Connection refused ...
#3  worker-1  SUCCEEDED
```

`jobs.retry(id)` runs a `FAILED` or `CANCELLED` job again with a fresh attempt count.

## Unknown job types

A job type no instance can run (no handler, for example during a rolling deployment) is
postponed by one minute without counting attempts, until a worker that knows it picks it up.

## Custom policy

Define a `RetryPolicy` bean (see [Customizing](customizing.md)).
