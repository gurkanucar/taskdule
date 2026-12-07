# Taskdule guide

Everything about using Taskdule: defining and creating jobs, recurring jobs, failures, running
several instances, the database, monitoring, and every setting. The [README](../README.md) is
the short version.

- [1. How it works](#1-how-it-works)
- [2. Installation](#2-installation)
- [3. Defining jobs](#3-defining-jobs)
- [4. Creating jobs](#4-creating-jobs)
- [5. Reading and managing jobs](#5-reading-and-managing-jobs)
- [6. Failures and retries](#6-failures-and-retries)
- [7. Timeouts and cancellation](#7-timeouts-and-cancellation)
- [8. Recurring jobs](#8-recurring-jobs)
- [9. Queues, priority and concurrency](#9-queues-priority-and-concurrency)
- [10. Running several instances](#10-running-several-instances)
- [11. Database](#11-database)
- [12. Monitoring and the dashboard](#12-monitoring-and-the-dashboard)
- [13. Configuration reference](#13-configuration-reference)
- [14. Customizing](#14-customizing)
- [15. Without Spring Boot](#15-without-spring-boot)
- [16. Testing your jobs](#16-testing-your-jobs)
- [17. Load test](#17-load-test)
- [18. Limits and FAQ](#18-limits-and-faq) (more in the [FAQ](faq.md))

---

## 1. How it works

A **job** is a row in your database: a job type (a name), a payload (JSON), a status and some
settings. Your code defines what each job type does; Taskdule stores the jobs and runs them.

```
 your code ──jobs.enqueue(...)──► taskdule_jobs ◄──claim / heartbeat / result── workers
                                       ▲                                       (any instance)
            recurring definitions ─────┘ (taskdule_recurring_jobs)
```

- **Workers** in every application instance poll the table, **claim** due jobs with an
  optimistic update (`UPDATE ... WHERE id = ? AND lock_version = ?`), and run them on virtual
  threads. Only one worker can win a job.
- A running job holds a **lease** that its worker renews (heartbeat). If the instance dies, the
  lease expires and another instance runs the job again.
- No database transaction is open while a job runs.

**Guarantees**

| | |
|---|---|
| Delivery | **At least once.** A job runs again only if its instance died (or its lease could not be renewed) before the outcome was stored. Make handlers idempotent where a second run would hurt. |
| Durability | Jobs survive restarts, crashes and deployments. |
| Transactions | A job created inside a Spring transaction is stored in it: rolled back with your data. |
| Uniqueness | With an idempotency key, at most one job per key and job type. A recurring job creates one job per scheduled time, whatever the number of instances. |
| Ordering | Higher priority first, then oldest first, **best effort**. Jobs of the same priority may start in a slightly different order and run in parallel. |

Statuses:

```
 enqueue ──────────────────► PENDING ──► RUNNING ──► SUCCEEDED
 runAt in the future ► SCHEDULED ─┘ ▲      │  │
                          (when due) │      │  └───► FAILED   (no attempts left, or non-retryable)
                                     └ RETRYING ◄┘           (waiting for the retry delay)
 CANCELLED: from any waiting status, or while RUNNING (the worker is interrupted)
```

SCHEDULED and RETRYING jobs become PENDING when their time comes; workers take PENDING jobs.

---

## 2. Installation

Java 21+, Spring Boot 4, one of the [supported databases](#11-database).

```kotlin
// build.gradle.kts
repositories { maven("https://jitpack.io") }
dependencies {
    implementation("com.github.gurkanucar.taskdule-job-scheduler:taskdule-spring-boot-starter:<version>")
    // optional web dashboard (Spring MVC applications)
    implementation("com.github.gurkanucar.taskdule-job-scheduler:taskdule-spring-boot-dashboard:<version>")
}
```

```xml
<!-- Maven -->
<repositories>
  <repository><id>jitpack.io</id><url>https://jitpack.io</url></repository>
</repositories>
<dependency>
  <groupId>com.github.gurkanucar.taskdule-job-scheduler</groupId>
  <artifactId>taskdule-spring-boot-starter</artifactId>
  <version>VERSION</version>
</dependency>
```

The starter uses your application's `DataSource`. With the defaults it creates its tables at
startup; see [11. Database](#11-database) to create them yourself.

| Module | Contents |
|---|---|
| `taskdule-core` | API, worker, retries, recurring jobs. No Spring, no JSON library. |
| `taskdule-jdbc` | Storage on plain JDBC, schema scripts |
| `taskdule-jackson` | JSON serialization with Jackson 3 |
| `taskdule-spring-boot-autoconfigure` | Spring Boot integration |
| `taskdule-spring-boot-starter` | The dependency to add |
| `taskdule-spring-boot-dashboard` | Optional dashboard |

---

## 3. Defining jobs

A job type is a **name** plus the code that runs it. Every instance that runs jobs must define
it at startup. There are four ways; all can be mixed.

### 3.1 A bean method with `@Job` (recommended)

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

### 3.2 A `JobHandler` class

```java
@Component
@Job(name = "send-welcome-email", queue = "mail")
public class SendWelcomeEmailJob implements JobHandler<Welcome, WelcomeResult> {

    @Override
    public WelcomeResult execute(Welcome payload, JobContext context) throws Exception { ... }
}
```

Without `@Job` the job type is the fully qualified class name.

### 3.3 Recurring jobs

`@RecurringJob` on a method, or code with a lambda; see [8. Recurring jobs](#8-recurring-jobs).

### 3.4 In code, without annotations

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
| `isCancellationRequested()` | Check it in long loops (see [7](#7-timeouts-and-cancellation)) |

---

## 4. Creating jobs

Inject `Jobs`. Every way below returns the `JobId`.

### 4.1 By method reference

Checked by the compiler, updated by IDE renames. Nothing is called on your side and no bytecode
is analysed: the reference only names the `@Job` method.

```java
jobs.enqueue(ReportJobs::rebuild);                                    // ()
jobs.enqueue(ReportJobs::rebuild);                                    // (JobContext)
jobs.enqueue(MailJobs::sendWelcome, new Welcome(email));              // (payload [, JobContext])
jobs.enqueue(MailJobs::send, to, subject);                            // two arguments
jobs.enqueue(MailJobs::sendLocalized, to, subject, Locale.GERMAN);    // three arguments

jobs.schedule(MailJobs::sendWelcome, new Welcome(email), Instant.now().plus(5, ChronoUnit.DAYS));
jobs.schedule(MailJobs::send, to, subject, Instant.now().plus(Duration.ofHours(1)));
```

Lambdas (`() -> mail.send(x)`) are rejected with a clear error. Don't overload job methods:
the reference becomes ambiguous.

### 4.2 By handler class

```java
jobs.enqueue(SendWelcomeEmailJob.class, new Welcome(email));
jobs.schedule(SendWelcomeEmailJob.class, new Welcome(email), runAt);
```

### 4.3 By name

For job types defined elsewhere, or in another application sharing the database:

```java
jobs.enqueue("send-welcome-email", new Welcome(email));
jobs.schedule("send-welcome-email", new Welcome(email), runAt);
jobs.enqueue("send-email", JobArguments.of(to, subject));   // several arguments
```

### 4.4 With all settings

Every way above has a `JobRequest.builder(...)` twin:

```java
jobs.submit(JobRequest.builder(MailJobs::sendWelcome, new Welcome(email))
        .name("Welcome mail for " + email)    // display name (dashboard)
        .queue("mail")
        .priority(10)                         // higher first
        .maxAttempts(3)
        .timeout(Duration.ofMinutes(2))
        .runAt(Instant.now().plusSeconds(30))
        .idempotencyKey("welcome:" + userId)  // at most one job per key and job type
        .correlationId("order-" + orderId)    // free text to find related jobs
        .build());
```

Settings are resolved per job: **request → `@Job` → `taskdule.jobs.*` → built-in default**.

### 4.5 In transactions

With Spring's transaction management the job row is written on the transaction's connection:

```java
@Transactional
public void register(User user) {
    users.save(user);
    jobs.enqueue(MailJobs::sendWelcome, new Welcome(user.email()));  // only if the commit succeeds
}
```

Outside a transaction the job is committed immediately.

### 4.6 Idempotency

`idempotencyKey` makes creating a job safe to repeat (a retried HTTP request, a re-delivered
message): if a job with the same key and job type exists, **no job is created and the existing
id is returned**. Concurrent creates from several instances race on a unique index; exactly one
wins (verified by the load test: 40 jobs creating the same 2,500 keys at once). The key stays
taken until the job is deleted, including by [retention](#115-retention).

---

## 5. Reading and managing jobs

```java
Optional<JobInfo> job = jobs.get(id);              // status, attempts, error, times, payload...
Optional<ReportFile> r = jobs.getResult(id, ReportFile.class);   // only when SUCCEEDED
List<JobAttempt> history = jobs.getAttempts(id);   // one entry per finished attempt

JobPage page = jobs.search(new JobFilter(Set.of(JobStatus.FAILED), "mail", null, null), null, 50);
JobPage next = jobs.search(filter, page.nextCursor(), 50);   // newest first, cursor paging
Map<JobStatus, Long> counts = jobs.countByStatus();

jobs.retry(id);    // FAILED or CANCELLED: run again now with a fresh attempt count
jobs.cancel(id);   // waiting or running
jobs.delete(id);   // anything but RUNNING; also deletes its attempt history
```

`JobFilter(statuses, queue, jobType, correlationId)`; `null` or empty means any.
`JobFilter.all()`, `JobFilter.withStatus(...)`.

Attempt outcomes: `SUCCEEDED`, `RETRY_SCHEDULED`, `DEFERRED`, `FAILED`, `LEASE_EXPIRED` (the
instance died; recorded by the instance that recovered it), `ABANDONED` (finished after the job
was cancelled or taken over; outcome discarded).

**Job ids in web code.** `JobId` converts by itself:

```java
@GetMapping("/jobs/{id}")
ResponseEntity<JobInfo> job(@PathVariable JobId id) {     // invalid id → 400
    return ResponseEntity.of(jobs.get(id));
}
// JSON: "jobId": "1f318d25-..." (plain string), both ways
```

Elsewhere use `JobId.parse(text)`. Methods taking a job id never accept a `String`, so a job
type, key or recurring id cannot be passed by mistake.

---

## 6. Failures and retries

What a job throws decides what happens:

| Thrown | Result |
|---|---|
| Any exception | Retry with exponential backoff while attempts remain, then `FAILED` |
| `RetryableJobException("msg", Duration.ofMinutes(5))` | Retry after exactly that delay |
| `NonRetryableJobException` (also as a cause) | `FAILED` immediately |
| `DeferredJobException(delay, "msg")` | Run again after `delay`; **the attempt is not counted** (for "not now": rate limits, maintenance windows) |
| Timeout | `JobTimeoutException`, handled like any exception |
| Payload cannot be read (e.g. incompatible class change) | `FAILED`, not retried |

Backoff: `initial-delay × multiplier^(attempt-1)`, capped at `max-delay`; with `jitter` a random
value between half and the full delay. Defaults: 30s, 1m, 2m, 4m ... up to 1h.

The last error (message and stack trace, up to 4,000 characters) is stored on the job, and
every attempt's error in its history.

A job type no instance can run (no handler, for example during a rolling deployment) is
postponed by one minute without counting attempts, until a worker that knows it picks it up.

Custom policy: define a `RetryPolicy` bean (see [14](#14-customizing)).

---

## 7. Timeouts and cancellation

```yaml
taskdule.jobs.timeout: 10m        # default for all jobs; unset = no limit
```
`@Job(timeout = "2m")` and `JobRequest.timeout(...)` override it.

- On timeout the job's thread is **interrupted** and the attempt fails; it is retried if
  attempts remain.
- `jobs.cancel(id)` on a running job marks it `CANCELLED` at once; its worker notices at the next
  heartbeat and interrupts it. Whatever the job reports afterwards is discarded (`ABANDONED`).
- Interruption is cooperative: `Thread.sleep`, blocking I/O and most JDBC drivers stop; a busy
  loop must check `context.isCancellationRequested()` or `Thread.interrupted()`.
- A job that ignores the interrupt no longer gets its lease renewed, so after the lease duration
  it is released to another attempt. No job can hold its place forever.

---

## 8. Recurring jobs

A recurring job is a **definition in the database** (id, job type, schedule, payload). Workers
create one normal job per scheduled time: retries, timeouts and history work as for any job.
Every instance may process the schedule; each run is created exactly once (its idempotency key is
`recurring:{id}:{time}`).

### 8.1 With an annotation

```java
@RecurringJob(id = "nightly-cleanup", cron = "0 0 3 * * *", zone = "Europe/Istanbul")
public void cleanup() { ... }

@RecurringJob(id = "sync", every = "15m", overlapPolicy = OverlapPolicy.QUEUE)
@Job(name = "sync", queue = "integrations", timeout = "10m")     // optional: job settings
public void sync(JobContext context) { ... }
```

The definition is created or updated at every startup; changing the schedule in code takes effect
on the next deployment. Removing the annotation does **not** delete the definition: call
`recurringJobs.delete("id")` (the worker logs a warning for definitions without handler).

### 8.2 In code, with a lambda

```java
@Component
class Schedules {
    Schedules(RecurringJobs recurring, CleanupService cleanup, Mailer mailer) {
        recurring.register("cleanup", "@every 1h", context -> cleanup.run());
        recurring.register(RecurringJobDefinition.builder("digest", "digest")
                        .cron("0 0 8 * * MON-FRI")
                        .zone(ZoneId.of("Europe/Istanbul"))
                        .misfirePolicy(MisfirePolicy.SKIP)
                        .build(),
                new JobOptions("mail", 3, null, Duration.ofMinutes(5)),
                context -> mailer.sendDigest());
    }
}
```

The schedule goes to the database, the lambda stays in memory: nothing about it is serialized.
Call it **at startup on every instance** (constructor or `@PostConstruct`). Called later it
throws, because no other instance could run it.

### 8.3 At runtime, for an existing job type

Schedules users configure (per customer, per tenant) point at a job type every instance has:

```java
recurringJobs.register(RecurringJobDefinition.builder("report:" + customerId, "monthly-report")
        .cron("0 0 8 1 * *")
        .zone(customerZone)
        .payload(new ReportRequest(customerId))
        .build());

recurringJobs.pause("report:42");
recurringJobs.resume("report:42");
recurringJobs.trigger("report:42");     // one run now, outside the schedule
recurringJobs.delete("report:42");
recurringJobs.list();                    // all definitions with next and last run
```

`register` is an upsert: the same definition again changes nothing; a different schedule or zone
recalculates the next run.

### 8.4 Schedules

| Form | Example | |
|---|---|---|
| Cron, 6 fields | `0 30 9 * * MON-FRI` | second minute hour day-of-month month day-of-week |
| Cron, 5 fields | `30 9 * * MON-FRI` | minute hour day-of-month month day-of-week |
| Macro | `@hourly` `@daily` `@weekly` `@monthly` `@yearly` | |
| Interval | `@every 15m`, `@every PT1H` | from the previous run |

Cron fields support `*`, lists `1,15`, ranges `MON-FRI`, steps `*/5` and `10-50/10`, month and
day names, and `7` for Sunday. Day-of-month and day-of-week must **both** match. Not supported:
`L`, `W`, `#`, `?`. Cron is evaluated in the job's zone (default UTC), including daylight saving:
a time that does not exist that day is skipped, one that occurs twice runs once.

### 8.5 Policies

| `misfirePolicy` (runs missed while no instance was up, more than 1 minute late) | |
|---|---|
| `FIRE_ONCE` (default) | One run now for all missed ones |
| `SKIP` | No catch-up; continue at the next scheduled time |
| `CATCH_UP` | One job per missed run (at most 100) |

| `overlapPolicy` (previous run not finished yet) | |
|---|---|
| `SKIP` (default) | Don't create this run |
| `QUEUE` | Wait; create it as soon as the previous one finishes |
| `ALLOW` | Create it anyway; runs may execute in parallel |

---

## 9. Queues, priority and concurrency

Every job is in a **queue** (`default` unless set). Queues let you separate kinds of work:

```yaml
taskdule:
  worker:
    concurrency: 16                 # jobs at the same time in this instance
    queues: []                      # empty: all queues; or [mail, reports] for only those
    queue-concurrency:              # lower limits inside concurrency
      reports: 2                    # slow reports never take more than 2 of the 16 slots
      integrations: 4
```

- `queue-concurrency` is **per instance**: 3 instances with `reports: 2` run up to 6 reports.
  Queues not listed share the remaining slots.
- `priority` orders jobs within what a worker may take: higher first, then oldest.
- Jobs run on virtual threads, so blocking I/O is cheap; `concurrency` limits how much work an
  instance takes, and how many database connections it may need (see [10.3](#103-sizing)).

**Deployment shapes**

| Shape | Settings |
|---|---|
| Every instance runs everything (default) | nothing |
| API instances only create jobs, worker instances run them | API: `taskdule.worker.enabled=false`; worker: default |
| Dedicated instances for a queue | reports instances: `worker.queues: [reports]`; others: `worker.queues: [default, mail]` |

An instance with the worker disabled still creates and manages jobs, serves the dashboard and
registers recurring definitions; it just runs nothing.

---

## 10. Running several instances

Any number of instances can share one database; nothing else (no broker, no leader election).

### 10.1 What happens when an instance...

| Event | Result |
|---|---|
| shuts down normally (SIGTERM) | Stops taking jobs, waits `worker.shutdown-timeout` for running ones, then interrupts the rest; those are recovered after their lease expires. |
| crashes / is killed (SIGKILL, OOM, power) | Its running jobs keep their lease until `lease.duration` passes, then another instance runs them again (`LEASE_EXPIRED` in the history). |
| loses the database for a while | Polls fail and are retried; leases that cannot be renewed expire and the jobs are re-run elsewhere. |
| runs a different version (rolling deploy) | Jobs of types it does not know are postponed for others; new job types should be deployed to workers before producers use them. |

### 10.2 Leases

```yaml
taskdule.lease:
  duration: 60s             # how long a job stays reserved without a heartbeat
  heartbeat-interval: 15s   # renewal; duration must be at least 2× this
  recovery-interval: 30s    # how often expired leases are looked for
```

A shorter `duration` re-runs jobs of a dead instance sooner, but a long GC pause or a slow
database could then make a healthy instance lose its job (it is interrupted and the outcome
discarded). The defaults suit most applications.

### 10.3 Sizing

Per instance, a worker uses database connections for polling, heartbeats and storing outcomes,
and your jobs use their own. A safe pool size is `concurrency + 4` plus what your jobs need.
Throughput is limited mostly by the database: each job is about five short statements (claim,
outcome, attempt history, and your own work). See [17. Load test](#17-load-test) for numbers.

---

## 11. Database

### 11.1 Supported databases

| Database | Tested | Script |
|---|---|---|
| PostgreSQL | 17 | `postgresql.sql` |
| MySQL | 8.4 | `mysql.sql` |
| MariaDB | 11.4 | `mysql.sql` |
| Oracle | 23 Free | `oracle.sql` |
| H2 | 2.x (tests, demos) | `h2.sql` |

Only portable SQL is used (no `SKIP LOCKED`, `LIMIT`, `RETURNING`, upserts or functions); the
schema differs only in the large-text and timestamp types. SQL Server is not supported yet.

### 11.2 Tables

| Table | Rows |
|---|---|
| `taskdule_jobs` | One per job |
| `taskdule_job_attempts` | One per finished attempt; deleted with the job |
| `taskdule_recurring_jobs` | One per recurring definition |

Change the prefix with `taskdule.jdbc.table-prefix` (letters, digits, `_`, at most 12 characters,
so that every name fits Oracle's 30-character limit).

### 11.3 Who creates the tables

**Taskdule (default).** `taskdule.jdbc.initialize-schema=true` creates missing tables and indexes
at startup. Safe with several instances starting at once.

**You** (DBA, Flyway, Liquibase, no DDL rights for the application):

```yaml
taskdule.jdbc.initialize-schema: false
```

Run the script for your database, found in the `taskdule-jdbc` jar under
`META-INF/taskdule/schema/` and in the repository at
[`taskdule-jdbc/src/main/resources/META-INF/taskdule/schema/`](../taskdule-jdbc/src/main/resources/META-INF/taskdule/schema/).
With another prefix, replace `taskdule_` in it. As a Flyway migration, copy it to
`db/migration/V1__taskdule.sql`. You can also render it in code:
`JdbcSchema.script("taskdule_", JdbcSchema.Database.POSTGRESQL)`.

With `initialize-schema: false` Taskdule checks at startup that every table and column exists and
otherwise **refuses to start**, naming what is missing and the script to run.

### 11.4 Indexes

| Index | Used by |
|---|---|
| `jobs (status, priority DESC, available_at, id, queue_name)` | Claiming: the next PENDING jobs in order, without sorting the backlog |
| `jobs (status, queue_name, priority DESC, available_at, id)` | Claiming for a queue with its own limit |
| `jobs (status, available_at)` | Moving due SCHEDULED / RETRYING jobs to PENDING, counts per status |
| `jobs (status, lease_until)` | Finding expired leases |
| `jobs (status, completed_at)` | Retention |
| `jobs (idempotency_key)` unique | Idempotency, recurring runs |
| `jobs (correlation_id)` | Search by correlation id |
| `jobs (created_at)` | Listing newest first (dashboard, `search`) |
| `job_attempts (job_id)` | Attempt history, deleting with the job |
| `recurring_jobs (paused, next_run_at)` | Finding due recurring jobs |

### 11.5 Retention

Finished jobs are deleted after a while, with their history, in batches of 500:

```yaml
taskdule.retention:
  succeeded: 7d
  failed: 30d
  cancelled: 7d
  cleanup-interval: 1h       # 0 for a status keeps those jobs forever
```

Runs on worker instances; several instances deleting at once is safe.

---

## 12. Monitoring and the dashboard

### 12.1 Dashboard

```kotlin
implementation("com.github.gurkanucar.taskdule-job-scheduler:taskdule-spring-boot-dashboard:<version>")
```
```yaml
taskdule.dashboard:
  enabled: true          # off by default
  base-path: /taskdule
  read-only: false       # true: no retry, cancel, delete, pause, resume, run now
```

`http://localhost:8080/taskdule` shows counts per status, a filterable job list, job details with
payload, result, error and attempt history, recurring jobs, and the actions. It refreshes every
5 seconds and uses only same-origin requests (no CDN).

**It has no authentication of its own.** Protect it, for example with Spring Security:

```java
@Bean
SecurityFilterChain security(HttpSecurity http) throws Exception {
    return http
            .authorizeHttpRequests(auth -> auth
                    .requestMatchers("/taskdule/**").hasRole("ADMIN")
                    .anyRequest().permitAll())
            .httpBasic(Customizer.withDefaults())
            .csrf(csrf -> csrf.csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse()))
            .build();
}
```

The page sends the `X-XSRF-TOKEN` header from the `XSRF-TOKEN` cookie, so cookie-based CSRF
protection works as is.

### 12.2 JSON API

Under `{base-path}/api`, used by the page and usable by scripts:

| Request | |
|---|---|
| `GET /stats` | Counts per status |
| `GET /jobs?status=FAILED,RETRYING&queue=&type=&correlationId=&cursor=&limit=50` | List (no payloads) |
| `GET /jobs/{id}` | One job with payload, result and error |
| `GET /jobs/{id}/attempts` | Attempt history |
| `POST /jobs/{id}/retry`, `POST /jobs/{id}/cancel`, `DELETE /jobs/{id}` | Actions (403 when read-only, 409 when not possible) |
| `GET /recurring` | Recurring definitions |
| `POST /recurring/{id}/pause`, `/resume`, `/trigger` | Actions |

### 12.3 Logs

Logger `io.github.gurkanucar.taskdule`. Worth alerting on: `Recovered N job(s) whose worker
stopped responding`, `failed permanently`, `has no handler on this worker`, `Could not store the
outcome`.

---

## 13. Configuration reference

All settings with their defaults:

```yaml
taskdule:
  enabled: true                       # false: no Taskdule beans at all
  jdbc:
    table-prefix: taskdule_           # ≤ 12 characters
    initialize-schema: true           # false: validate only (see 11.3)
  jobs:                               # defaults for jobs that don't set these
    default-queue: default
    max-attempts: 5                   # including the first run
    timeout:                          # e.g. 10m; unset = no limit
  worker:
    enabled: true                     # false: create jobs only
    worker-id:                        # unset: host:pid:random
    queues: []                        # empty: all queues
    concurrency: 8
    queue-concurrency: {}             # e.g. { reports: 2 }
    poll-interval: 2s                 # when idle; with a backlog freed slots are refilled at once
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
    enabled: true                     # process recurring definitions on this (worker) instance
    poll-interval: 5s
  retention:
    succeeded: 7d                     # 0 keeps forever
    failed: 30d
    cancelled: 7d
    cleanup-interval: 1h
  dashboard:                          # taskdule-spring-boot-dashboard
    enabled: false
    base-path: /taskdule
    read-only: false
```

Durations accept `500ms`, `30s`, `5m`, `2h`, `7d` or ISO-8601.

Common combinations:

```yaml
# API instance: creates jobs, runs none, shows the dashboard
taskdule:
  worker.enabled: false
  dashboard.enabled: true

# Worker instance for slow, heavy jobs only
taskdule.worker:
  queues: [reports, exports]
  concurrency: 4
  shutdown-timeout: 5m

# Schema managed by Flyway, keep everything for audits
taskdule:
  jdbc.initialize-schema: false
  retention: { succeeded: 0, failed: 0, cancelled: 0 }

# Fast feedback in development
taskdule:
  worker.poll-interval: 200ms
  retry: { initial-delay: 1s, max-delay: 10s }
```

---

## 14. Customizing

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

---

## 15. Without Spring Boot

```java
DataSource dataSource = ...;
ConnectionProvider connections = new DataSourceConnectionProvider(dataSource);
JdbcSchema.initialize(connections, "taskdule_");

JobStore store = new JdbcJobStore(connections, "taskdule_");
RecurringJobStore recurringStore = new JdbcRecurringJobStore(connections, "taskdule_");
JobSerializer serializer = new JacksonJobSerializer();
JobHandlerRegistry registry = new JobHandlerRegistry();
Clock clock = Clock.systemUTC();

Jobs jobs = new DefaultJobs(store, serializer, clock, JobDefaults.defaults(), registry);
RecurringJobs recurring = new DefaultRecurringJobs(recurringStore, jobs, serializer, clock, registry);

registry.registerAnnotatedMethods(new MailJobs());          // @Job methods of an object
registry.register(new SendWelcomeEmailJob());               // JobHandler classes

JobWorker worker = new JobWorker(store, registry, serializer,
        ExponentialBackoffRetryPolicy.defaults(), clock, WorkerSettings.defaults(),
        List.of(new RecurringJobProcessor(recurringStore, jobs, Duration.ofSeconds(5), registry),
                new RetentionTask(store, Map.of(JobStatus.SUCCEEDED, Duration.ofDays(7)),
                        Duration.ofHours(1))));
worker.start();
// ...
worker.stop();
```

`@RecurringJob` annotations are read by the Spring integration only; without Spring use
`recurring.register(...)`.

---

## 16. Testing your jobs

- **Unit tests:** call the job method directly; it is a plain method.
- **Integration tests:** H2 works out of the box. To check that code creates the right job
  without running it, disable the worker and inspect it:

```java
@SpringBootTest(properties = "taskdule.worker.enabled=false")
class SignupTest {
    @Autowired Jobs jobs;

    @Test
    void createsWelcomeMail() {
        signup.register(new User("ada@example.com"));
        assertThat(jobs.search(new JobFilter(Set.of(), null, "send-welcome-email", null), null, 10)
                .jobs()).hasSize(1);
    }
}
```

- To run jobs in a test, keep the worker on with a short poll interval
  (`taskdule.worker.poll-interval=100ms`) and wait with Awaitility until
  `jobs.get(id).orElseThrow().status() == SUCCEEDED`.

---

## 17. Load test

`load-test/` runs 4 worker containers and 1 driver against a real database in Docker and checks
every guarantee with SQL against an independent execution log:

```bash
load-test/run.sh postgres 200000    # or mysql, mariadb, oracle; number of plain jobs
```

What it does, all while recurring jobs tick every 1 and 2 seconds:

| Phase | Checks |
|---|---|
| Throughput | N plain jobs: none lost, none run twice, spread over the 4 workers |
| Mixed load | Retries that recover, permanent failures, exhausted attempts, timeouts, jobs scheduled up to 90 s ahead (none starts early), a queue limited to 2 per instance (never exceeded), 40 jobs creating the same 2,500 keyed jobs (exactly 2,500 exist) |
| Cancellation | A quarter cancelled at random moments: an accepted cancel is never overwritten, running ones are discarded |
| Chaos | One worker `kill -9`-ed, one stopped gracefully, both restarted: nothing lost, re-runs only for the killed worker's jobs, none for the graceful one |
| Recurring | One job per scheduled time, no duplicates |
| Queries | Dashboard queries on the full table |
| Retention | Deleting everything finished, no orphan history |

Results are written to `load-test/results/<database>-<time>/report.txt`.

---

## 18. Limits and FAQ

**Can I enqueue a lambda like `() -> mail.send(email)`?** No, deliberately. Running it elsewhere
would require storing "which code with which captured values", which needs bytecode
interpretation, breaks on refactoring and on compiler changes. Method references
(`jobs.enqueue(Mail::send, email)`) give the same convenience safely.

**Renaming.** The database stores the job **name**. With `@Job(name = ...)` you can rename or move
methods and classes freely. Without a name, the default `Class#method` changes with a rename and
waiting jobs find no handler (they wait, they are not lost). Changing a name: keep the old one
until its jobs are done.

**Changing payload classes.** Waiting jobs keep their old JSON: new fields arrive empty, removed
fields are ignored, an incompatible type change fails the job without retry.

**Exactly once?** No queue can promise that when the worker can die mid-job. Taskdule runs a job
again only when its instance died or lost its lease. Make side effects idempotent (an idempotency
key at your mail provider, `INSERT ... ON CONFLICT`, checking a status first).

**How many jobs?** Millions in the table are fine with retention; see the load test for
throughput. Taskdule is not a stream processor: for tens of thousands of jobs per second use a
message broker.

**SQL Server?** Not yet (its unique indexes allow only one `NULL`).
