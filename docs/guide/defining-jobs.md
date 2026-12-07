# Defining jobs

🇬🇧 English | [🇹🇷 Türkçe](defining-jobs.tr.md)

A job type is a **name** plus the code that runs it. Every instance that runs jobs must define
it at startup. There are four ways; all can be mixed.

## A bean method with `@Job` (recommended)

```java
@Service
public class MailJobs {

    @Job(name = "send-welcome-email", queue = "mail", maxAttempts = 5, timeout = "2m")
    public void sendWelcome(Welcome welcome) { ... }

    @Job(name = "send-email")
    public void send(String to, String subject, JobContext context) { ... }   // several arguments

    @Job(name = "monthly-report", priority = 5)
    public ReportFile report(ReportRequest request) { ... }                    // result is stored
}
```

- Parameters: any number of payload parameters plus an optional `JobContext`, in any order.
  Each payload value must be JSON-serializable.
- The return value is stored as the job's result (`jobs.getResult(id, ReportFile.class)`).
- `@Job` attributes, all optional:

| Attribute | Meaning | Default |
|---|---|---|
| `name` | Job type stored in the database. **Set it**: renaming the method is then safe. | `ClassName#method` |
| `queue` | Default queue | `taskdule.jobs.default-queue` |
| `maxAttempts` | Attempts including the first run | `taskdule.jobs.max-attempts` |
| `priority` | Higher runs first | `0` |
| `timeout` | Per attempt: `500ms`, `30s`, `5m`, `2h`, `1d` or ISO `PT30S` | `taskdule.jobs.timeout` (none) |

## A `JobHandler` class

```java
@Component
@Job(name = "send-welcome-email", queue = "mail")
public class SendWelcomeEmailJob implements JobHandler<Welcome, WelcomeResult> {

    @Override
    public WelcomeResult execute(Welcome payload, JobContext context) throws Exception { ... }
}
```

Without `@Job` the job type is the fully qualified class name.

## Recurring jobs

`@RecurringJob` on a method, or code with a lambda; see [Recurring jobs](recurring-jobs.md).

## In code, without annotations

```java
registry.register("resize-image", ImageRef.class, Void.class,
        (ImageRef image, JobContext context) -> { resize(image); return null; },
        new JobOptions("images", 3, null, Duration.ofMinutes(5)));   // queue, attempts, priority, timeout
```

`JobHandlerRegistry` is a bean. Register in a constructor or `@PostConstruct`.

**Startup only.** Once the application has started (Spring context ready, or the worker
started), adding a new job type throws `IllegalStateException`: a handler added later would
exist on one instance only and disappear on restart, so its jobs would wait forever elsewhere.

### `JobContext`

| Method | |
|---|---|
| `jobId()`, `jobType()`, `jobName()`, `queue()`, `correlationId()` | About the job |
| `attempt()`, `maxAttempts()`, `isLastAttempt()` | Attempt number, starting at 1 |
| `isCancellationRequested()` | Check it in long loops (see [Timeouts and cancellation](timeouts-and-cancellation.md)) |
