# Taskdule

Database-backed, reliable background jobs for Java and Spring Boot. No message broker: your
existing database is the queue.

- Jobs are stored in the database and survive restarts, crashes and deployments.
- Any number of application instances can share the same database safely.
- Jobs created inside a `@Transactional` method are committed or rolled back with your data.
- Automatic retries with exponential backoff; permanent failures are not retried.
- Recurring jobs (cron or fixed interval) that run once per schedule across all instances.
- Timeouts, cancellation of running jobs, per-queue concurrency limits.
- Attempt history, retention of finished jobs, and an optional web dashboard.
- Job results and status can be queried.
- Works with PostgreSQL, MySQL, MariaDB, Oracle and H2 using only standard SQL.

> Status: early development (0.1.0-SNAPSHOT). APIs may change.

![Taskdule dashboard](docs/public/images/dashboard-jobs.png)

Documentation: **https://gurkanucar.github.io/taskdule/** (English and Turkish), also readable
in [`docs/`](docs/README.md): [getting started](docs/getting-started/README.md),
[guide](docs/guide/README.md), [operations](docs/operations/README.md), [FAQ](docs/faq/README.md).

## Requirements

Java 21+, Spring Boot 4.

## Installation

Via [JitPack](https://jitpack.io):

```kotlin
repositories {
    mavenCentral()
    maven("https://jitpack.io")
}
dependencies {
    implementation("com.github.gurkanucar.taskdule:taskdule-spring-boot-starter:0.1.0")
}
```

## Usage

Write a handler: a Spring bean implementing `JobHandler<Payload, Result>`.

```java
@Component
@Job(name = "send-welcome-email", queue = "notifications", maxAttempts = 5)
public class SendWelcomeEmailJob implements JobHandler<WelcomePayload, WelcomeResult> {

    @Override
    public WelcomeResult execute(WelcomePayload payload, JobContext context) {
        // throw NonRetryableJobException for permanent failures,
        // any other exception is retried
        return mailer.send(payload.email());
    }
}
```

Or annotate any bean method; it may take one payload parameter and/or a `JobContext`, and its
return value is stored as the result:

```java
@Service
public class ReportService {

    @Job(name = "monthly-report", queue = "reports", timeout = "10m")
    public ReportFile generate(ReportRequest request) { ... }
}

// By method reference: checked by the compiler, updated by IDE renames.
jobs.enqueue(ReportService::generate, new ReportRequest(customerId, month));
jobs.enqueue(MailService::send, email, name);            // up to three arguments
jobs.schedule(ReportService::generate, request, Instant.now().plus(5, ChronoUnit.DAYS));

// Or by name.
jobs.enqueue("monthly-report", new ReportRequest(customerId, month));
```

The method reference only tells Taskdule which job to create: it is not called on your side and
no bytecode is analysed. Job methods may take zero to three arguments, optionally followed by a
`JobContext`; lambdas are rejected. Avoid overloading job methods, which makes the reference
ambiguous. Several arguments are stored as a JSON array and each is converted back to its
declared parameter type, generics included (`List<Item>`). By name, pass
`JobArguments.of(email, name)` as the payload.

Create jobs with `Jobs`:

```java
@Transactional
public void register(User user) {
    users.save(user);
    // Stored in the same transaction: no job if the transaction rolls back.
    jobs.enqueue(SendWelcomeEmailJob.class, new WelcomePayload(user.email()));
}

jobs.schedule(ReportJob.class, payload, Instant.now().plus(Duration.ofHours(1)));

jobs.submit(JobRequest.builder(SendWelcomeEmailJob.class, payload)
        .priority(10)
        .maxAttempts(3)
        .timeout(Duration.ofMinutes(2))
        .idempotencyKey("welcome:" + userId)   // at most one job per key
        .correlationId(orderId)
        .build());

JobInfo job = jobs.get(jobId).orElseThrow();
Optional<WelcomeResult> result = jobs.getResult(jobId, WelcomeResult.class);

jobs.retry(jobId);   // FAILED or CANCELLED -> run again
jobs.cancel(jobId);  // waiting or running
```

`JobId` works directly in Spring MVC and JSON: `@PathVariable JobId id` is converted for you
(an invalid id gets 400), and job ids are written as plain strings (`"jobId": "6f1c..."`).

## Timeouts and cancellation

- A job that runs longer than its timeout (`@Job(timeout = ...)`, the request, or
  `taskdule.jobs.timeout`) is interrupted and the attempt fails; it is retried if attempts
  remain.
- Cancelling a running job marks it CANCELLED at once. Its worker notices at the next heartbeat
  and interrupts the job.
- Interrupting is cooperative: blocking calls (sleep, most I/O) stop, but a busy loop must check
  `context.isCancellationRequested()`. A job that ignores the interrupt no longer gets its lease
  renewed, so it is released after the lease expires; whatever it reports afterwards is
  discarded. No job can keep its database slot forever.

### Renaming jobs

The database stores the job **name**, never a method or class. So:

- With `@Job(name = "...")`, renaming or moving the method or class is safe, including for jobs
  already waiting in the database. Give every job a name.
- Without a name the default is `ClassName#method` (or the class name for handler classes).
  Renaming then changes the job type: waiting jobs of the old name find no handler. They are
  not lost: they are postponed by a minute again and again and shown in the dashboard, until a
  worker with that name appears or you delete them.
- Changing the job name itself has the same effect. Keep the old name until its jobs are done.
- The payload is stored as JSON. Waiting jobs still have the old JSON: a new field arrives
  empty (`null`), a removed field is ignored, a renamed field arrives empty under its new name,
  and a field whose type changed incompatibly makes the job fail without retry.

## Recurring jobs

```java
@Component
class Reports {

    @RecurringJob(name = "usage-report", cron = "0 0 8 * * MON-FRI", zone = "Europe/Istanbul",
                  queue = "reports", timeout = "10m")       // job settings are optional
    void usageReport(JobContext context) { ... }

    @RecurringJob(name = "cleanup", every = "15m")
    void cleanup() { ... }
}
```

- `cron`: 5 fields (`min hour dom month dow`) or 6 with seconds first; names (`MON`, `JAN`),
  ranges, lists and steps; macros `@hourly`, `@daily`, `@weekly`, `@monthly`, `@yearly`.
  `every`: `30s`, `5m`, `1h` or ISO-8601.
- Each run becomes a normal job (retries, timeout, history). With several instances a run is
  created **once**: its idempotency key is `recurring:{name}:{scheduled time}`.
- `misfirePolicy` (runs missed while every instance was down, more than a minute late):
  `FIRE_ONCE` (default), `SKIP`, `CATCH_UP` (up to 100 runs).
- `overlapPolicy` (previous run still unfinished): `SKIP` (default), `QUEUE` (wait for it),
  `ALLOW`.
- In code, with a lambda: call it on every instance at startup, before the worker starts (a
  constructor or `@PostConstruct`). The schedule is stored in the database, the code stays in
  memory, so nothing about the lambda is serialized.

  ```java
  @Component
  class Schedules {
      Schedules(RecurringJobs recurring, CleanupService cleanup, Mailer mailer) {
          recurring.register("cleanup", "@every 1h", context -> cleanup.run());
          recurring.register(RecurringJobDefinition.builder("digest", "digest")
                          .cron("0 0 8 * * MON-FRI").zone(ZoneId.of("Europe/Istanbul")).build(),
                  new JobOptions("mail", 3, null, Duration.ofMinutes(5)),
                  context -> mailer.sendDigest());
      }
  }
  ```
- At runtime (for example a schedule a user configures), point a definition at an existing job
  type; code and data then exist on every instance:
  `RecurringJobs.register(RecurringJobDefinition.builder("report:42", "monthly-report")
  .cron("0 0 8 * * MON").payload(new ReportRequest(42)).build())`. Also `pause`, `resume`,
  `trigger`, `delete`.
- Safety nets: after startup no new job types can be added (the lambda variant called at
  runtime throws instead of leaving a schedule no other instance can run), and a worker logs a
  warning once for every recurring job whose job type it has no handler for, for example after
  its code was removed.

## Monitoring

`Jobs` offers `search(filter, cursor, limit)` (newest first, cursor paging),
`countByStatus()` and `getAttempts(id)`: one entry per finished attempt with its outcome
(`SUCCEEDED`, `RETRY_SCHEDULED`, `DEFERRED`, `FAILED`, `LEASE_EXPIRED`, `ABANDONED`), worker
and error.

### Dashboard

Add `taskdule-spring-boot-dashboard` to a Spring MVC application and set
`taskdule.dashboard.enabled=true`. It serves a page at `/taskdule` with counts, a filterable
job list, job details with attempt history, recurring jobs, and actions (retry, cancel,
delete, pause, resume, run now). Its JSON API is under `/taskdule/api`.

The dashboard has **no authentication of its own**: protect the path with Spring Security,
or set `read-only: true`. Requests send the `X-XSRF-TOKEN` header when an `XSRF-TOKEN` cookie
exists, so Spring Security's cookie CSRF repository works.

## Guarantees

Jobs run **at least once**. A job may run again if a worker dies after the work is done but
before the result is stored, so handlers should be idempotent.

- Claiming is atomic: two workers never run the same job at the same time under normal
  conditions.
- Running jobs hold a lease renewed by a heartbeat. When a worker dies, its jobs are released
  after the lease expires (60 s by default) and run again.
- Every run has an execution token; a worker that lost its lease cannot overwrite the outcome
  of a newer run.
- Server clocks should be synchronized (NTP): leases are compared with application time.

## Configuration

```yaml
taskdule:
  enabled: true
  jdbc:
    table-prefix: taskdule_       # tables: taskdule_jobs, _job_attempts, _recurring_jobs
    initialize-schema: true       # create missing tables at startup
  jobs:
    default-queue: default
    max-attempts: 5
    timeout:                      # e.g. 10m; no limit when not set
  worker:
    enabled: true                 # false: this instance only creates jobs
    queues: []                    # empty: all queues
    concurrency: 8
    queue-concurrency:            # optional lower limits within concurrency
      reports: 2
    poll-interval: 2s
    shutdown-timeout: 30s
  lease:
    duration: 60s
    heartbeat-interval: 15s
    recovery-interval: 30s
  retry:
    initial-delay: 30s
    max-delay: 1h
    multiplier: 2.0
    jitter: true
  recurring:
    enabled: true                 # create recurring runs (needs the worker)
    poll-interval: 5s
  retention:                      # delete finished jobs after; 0 keeps them forever
    succeeded: 7d
    failed: 30d
    cancelled: 7d
    cleanup-interval: 1h
  dashboard:                      # taskdule-spring-boot-dashboard
    enabled: false
    base-path: /taskdule
    read-only: false
```

The table prefix is at most 12 characters, so that index names fit Oracle's 30-character
limit on older versions.

## Databases

Taskdule uses SQL that every supported database understands: no `SKIP LOCKED`, `RETURNING`,
upserts or database functions. The one exception is the row limit (`LIMIT n`, on Oracle
`FETCH FIRST n ROWS ONLY`), which lets the database stop after the rows it needs instead of
sorting every waiting job. A job is claimed with a single-row `UPDATE ... SET status = 'RUNNING' WHERE id = ?
AND status = 'PENDING'`, so only one worker can win it. The only database-specific part is two
type names in the table definition
(large text and timestamp). Retention deletes in batches; paging uses keyset conditions.

| Database   | Tested with            |
|------------|------------------------|
| PostgreSQL | 17                     |
| MySQL      | 8.4                    |
| MariaDB    | 11.4                   |
| Oracle     | 23 Free (12c or later) |
| H2         | 2.x                    |

SQL Server is not supported yet (its unique indexes allow only one `NULL`).

## Modules

| Module | Contents |
|---|---|
| `taskdule-core` | API, worker, retry; no Spring, no JSON library |
| `taskdule-jdbc` | Portable JDBC storage |
| `taskdule-jackson` | JSON serialization (Jackson 3) |
| `taskdule-spring-boot-autoconfigure` | Spring Boot integration |
| `taskdule-spring-boot-starter` | The dependency to add |
| `taskdule-spring-boot-dashboard` | Optional web dashboard (Spring MVC) |
| `examples/` | Example applications (not published) |

## Building

```bash
./gradlew build                  # unit tests and H2
./gradlew test -PallDatabases    # also PostgreSQL, MySQL, MariaDB, Oracle (needs Docker)
./gradlew :examples:basic-example:bootRun
```

## License

[Apache License 2.0](LICENSE)
