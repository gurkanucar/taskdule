# Taskdule FAQ

Short answers to common questions. Details are in the [guide](guide.md).

- [Basics](#basics)
- [Creating and defining jobs](#creating-and-defining-jobs)
- [Failures, retries and history](#failures-retries-and-history)
- [Recurring jobs](#recurring-jobs)
- [Running several instances](#running-several-instances)
- [Database and storage](#database-and-storage)
- [Performance](#performance)
- [Operations and monitoring](#operations-and-monitoring)
- [Changing code safely](#changing-code-safely)
- [Comparison and limits](#comparison-and-limits)

---

## Basics

### What is Taskdule?
A library for background jobs in Java and Spring Boot that uses your existing database as the
queue. Jobs survive restarts, run on any instance, are retried on failure, and can be scheduled
or recurring. No message broker, no extra server.

### What do I need?
Java 21+, Spring Boot 4, and PostgreSQL, MySQL, MariaDB, Oracle or H2. Add
`taskdule-spring-boot-starter`; it uses your application's `DataSource`.

### Is there anything to run besides my application?
No. Every instance of your application is a worker (unless you turn it off). The dashboard is an
optional module inside your application.

### When should I not use it?
When you need tens of thousands of messages per second, strict ordering, or delivery between
different systems: use a message broker (Kafka, RabbitMQ). Taskdule is for work your own
application does in the background.

---

## Creating and defining jobs

### How do I create a job?
```java
jobs.enqueue(MailJobs::sendWelcome, new Welcome(email));            // now
jobs.schedule(MailJobs::sendWelcome, new Welcome(email),
        Instant.now().plus(5, ChronoUnit.DAYS));                     // later
```
See [guide §4](guide.md#4-creating-jobs) for every variant (by class, by name, with options).

### How do I define what a job does?
Put `@Job(name = "...")` on a method of a Spring bean, or implement `JobHandler<P, R>`. See
[guide §3](guide.md#3-defining-jobs).

### Can I enqueue a lambda like `() -> mailService.send(email)`?
No, on purpose. A lambda would have to be stored as "this code with these captured values" and run
somewhere else later, which needs bytecode analysis and breaks on refactoring or compiler changes.
Method references give the same convenience safely: `jobs.enqueue(MailService::send, email)`.
For recurring jobs a lambda *is* allowed, because it is registered on every instance at startup
and never stored: `recurringJobs.register("cleanup", "@every 1h", ctx -> cleanup.run())`.

### How many arguments can a job method take?
Zero to three payload arguments, plus an optional `JobContext`. For more, use a record as a single
payload.

### What can a payload be?
Anything Jackson can serialize: records, classes, lists, maps, dates, `String`, numbers. Keep it
small: store ids, not whole entities or files.

### Can a job return a result?
Yes. The return value is stored as JSON: `jobs.getResult(id, ReportFile.class)`.

### Can I create a job inside a transaction?
Yes. In a `@Transactional` method the job is written in the same transaction: if it rolls back,
the job does not exist. Outside a transaction it is committed immediately.

### How do I avoid creating the same job twice?
Set an idempotency key: `JobRequest.builder(...).idempotencyKey("welcome:" + userId)`. A second
create with the same key and job type returns the existing job's id and creates nothing, even when
several instances try at the same moment.

### Can I set priority, queue, timeout or attempts per job?
Yes, on `@Job(...)` for all jobs of a type or on `JobRequest` for one job. The request wins over
`@Job`, which wins over `taskdule.jobs.*`.

### Can I define job types at runtime?
No: every job type must exist at startup, on every instance that runs jobs; adding one later throws.
A type known to one instance only would leave its jobs stuck elsewhere and vanish on restart. What
you *can* do at runtime is create jobs and recurring schedules for existing types.

---

## Failures, retries and history

### Is there exponential backoff?
Yes: 30s, 1m, 2m, 4m ... up to 1h by default, with jitter (a random delay between half and the
full value) so failing jobs don't retry in lockstep. Configure under `taskdule.retry`.

### How many times is a job retried?
`max-attempts` counts all runs including the first; default 5. Per type: `@Job(maxAttempts = 3)`;
per job: `JobRequest.maxAttempts(3)`.

### How do I stop retrying for errors that will never succeed?
Throw `NonRetryableJobException` (also works as a cause). The job fails immediately.

### Can a job decide its own retry delay?
Yes: `throw new RetryableJobException("rate limited", Duration.ofMinutes(5))`.

### What about "not now, try later" without using up an attempt?
`throw new DeferredJobException(Duration.ofMinutes(10), "maintenance window")`. The job runs again
later and the attempt is not counted.

### Are errors stored?
Yes. The job keeps its last error (message and stack trace, up to 4,000 characters):
`jobs.get(id).orElseThrow().lastError()`. Every attempt also keeps its own error.

### Is there a retry history?
Yes. Every finished attempt is a row in `taskdule_job_attempts`: attempt number, worker, start and
end time, outcome and error. Read it with `jobs.getAttempts(id)` or in the dashboard.

| Outcome | Meaning |
|---|---|
| `SUCCEEDED` | Done |
| `RETRY_SCHEDULED` | Failed, will be retried |
| `DEFERRED` | Postponed without counting the attempt |
| `FAILED` | Failed for good |
| `LEASE_EXPIRED` | Its instance died; another instance took the job over |
| `ABANDONED` | Finished after it was cancelled; the result was discarded |

### A job failed permanently. Can I run it again?
`jobs.retry(id)` (or "Retry" in the dashboard) runs a `FAILED` or `CANCELLED` job again with a fresh
attempt count.

### Can I use my own retry rules?
Define a `RetryPolicy` bean. You can delegate to `ExponentialBackoffRetryPolicy` for the cases you
don't handle. See [guide §14](guide.md#14-customizing).

### How do timeouts work?
`@Job(timeout = "2m")`, `JobRequest.timeout(...)` or `taskdule.jobs.timeout`. When exceeded, the
job's thread is interrupted and the attempt fails (and is retried if attempts remain).

### Can I cancel a running job?
`jobs.cancel(id)`. It is marked `CANCELLED` immediately; its worker interrupts it at the next
heartbeat. Code in a busy loop should check `context.isCancellationRequested()`.

---

## Recurring jobs

### How do I run something every hour, or every weekday at 9?
```java
@RecurringJob(id = "cleanup", every = "1h")
public void cleanup() { ... }

@RecurringJob(id = "digest", cron = "0 0 9 * * MON-FRI", zone = "Europe/Istanbul")
public void digest() { ... }
```

### With 5 instances, does a recurring job run 5 times?
No. Each scheduled time creates exactly one job, whatever the number of instances.

### What if every instance was down at the scheduled time?
`misfirePolicy`: `FIRE_ONCE` (default, one catch-up run), `SKIP`, or `CATCH_UP` (one run per missed
time, at most 100).

### What if the previous run is still running?
`overlapPolicy`: `SKIP` (default), `QUEUE` (run right after), or `ALLOW` (run in parallel).

### Can users create their own schedules at runtime?
Yes, for an existing job type:
`recurringJobs.register(RecurringJobDefinition.builder("report:42", "monthly-report").cron("0 0 8 1 * *").payload(...).build())`.
Also `pause`, `resume`, `trigger` and `delete`.

### I removed a `@RecurringJob` from the code. Is it gone?
Not from the database: call `recurringJobs.delete("id")`. Until then each worker logs a warning
that it has no handler for it.

### Which time zone is used?
UTC unless you set `zone`. Daylight saving is handled: a skipped hour doesn't run, a repeated hour
runs once.

---

## Running several instances

### Is it safe to run many instances?
Yes, that is the main design goal. Every instance polls the same table; a job is claimed with an
atomic update, so only one instance gets it. The load test runs 4 instances against 200,000 jobs
and checks that none is lost or run twice.

### What happens if an instance crashes in the middle of a job?
The job's lease is no longer renewed. After `lease.duration` (60s by default) another instance
runs it again, and the history shows `LEASE_EXPIRED`.

### And on a normal shutdown or deployment?
The instance stops taking jobs and waits up to `worker.shutdown-timeout` (30s) for running ones to
finish. Jobs still running after that are recovered as after a crash.

### So can a job run twice?
Yes, only in that one case: the instance died (or lost the database) after the work was done but
before the result was stored. This is "at least once" delivery, the same as every queue that
survives crashes. Make jobs that must not repeat idempotent (check a status first, use the provider's
idempotency key, use a unique constraint).

### Can some instances only create jobs, and others only run them?
Yes: `taskdule.worker.enabled=false` on the instances that should only create jobs.

### Can I dedicate instances to certain queues?
Yes: `taskdule.worker.queues: [reports]` on those, and list the other queues on the rest.

### Do clocks need to be synchronized?
Yes, roughly (NTP, as on any server). Leases and schedules are compared with application time.

---

## Database and storage

### Which databases are supported?
PostgreSQL, MySQL, MariaDB, Oracle and H2. Only standard SQL is used. SQL Server is not supported
yet.

### Which tables are created?
`taskdule_jobs`, `taskdule_job_attempts`, `taskdule_recurring_jobs`. Change the prefix with
`taskdule.jdbc.table-prefix`.

### My application has no DDL rights / we use Flyway or Liquibase.
Set `taskdule.jdbc.initialize-schema: false` and run the script for your database from
`META-INF/taskdule/schema/` in the `taskdule-jdbc` jar (`postgresql.sql`, `mysql.sql` for MySQL and
MariaDB, `oracle.sql`, `h2.sql`). Taskdule then checks the tables at startup and refuses to start,
naming the script, if something is missing. See [guide §11.3](guide.md#113-who-creates-the-tables).

### Does every job stay in the database forever?
No. Finished jobs are deleted with their history after `taskdule.retention.succeeded` (7 days),
`failed` (30 days) and `cancelled` (7 days). Set a value to `0` to keep those forever. Waiting and
running jobs are never deleted.

### How much space does a job take?
One row plus one row per attempt. Mostly the payload, the result and error texts. With small
payloads and the default retention, even millions of jobs per week stay small.

### Can Taskdule use a different database than my application?
Yes, by defining a `ConnectionProvider` bean on another `DataSource`. Jobs are then no longer part of
your application's transactions.

### Which indexes exist and why?
See [guide §11.4](guide.md#114-indexes). The main one lets workers find the next jobs in priority
order without sorting the backlog, so claiming stays fast with hundreds of thousands of waiting
jobs.

---

## Performance

### How many jobs per second?
It depends mostly on the database and on what the jobs do. Run the [load test](guide.md#17-load-test) against your own setup:
`load-test/run.sh postgres 200000`.

### How many connections does it need?
Per instance about `worker.concurrency + 4`, plus what your jobs use themselves.

### How often does it query the database when idle?
Every `worker.poll-interval` (2s) one short indexed query per instance, plus heartbeats only for
running jobs. When there is a backlog, freed slots are refilled immediately instead of waiting
for the interval.

### Does a big backlog slow it down?
No. Claiming reads the next few rows from an index, whatever the backlog size. The load test
checks this with 200,000 waiting jobs.

---

## Operations and monitoring

### Is there a UI?
Yes, `taskdule-spring-boot-dashboard`: counts, job list with filters, details, attempt history,
recurring jobs, and actions (retry, cancel, delete, pause, resume, run now). Enable with
`taskdule.dashboard.enabled=true`.

### Is the dashboard secured?
Not by itself. Protect `/taskdule/**` with Spring Security, or set
`taskdule.dashboard.read-only=true`. See [guide §12.1](guide.md#121-dashboard).

### Can I query jobs in code?
`jobs.get(id)`, `jobs.search(filter, cursor, limit)`, `jobs.countByStatus()`,
`jobs.getAttempts(id)`.

### What should I alert on?
Growing `FAILED` counts, and these log messages: "failed permanently", "Recovered N job(s) whose
worker stopped responding", "has no handler on this worker", "Could not store the outcome".

### How do I disable Taskdule in a test or a profile?
`taskdule.enabled=false` removes it completely; `taskdule.worker.enabled=false` keeps creating jobs
but runs none.

---

## Changing code safely

### Can I rename a job method or class?
Yes, if the job has `@Job(name = "...")`: the database stores that name, not the method. Without a
name the default `Class#method` changes with the rename, so waiting jobs find no handler. They are
not lost, but they wait until a worker knows the name.

### Can I change a job's name?
Keep the old name until its waiting jobs are done, or add a job under the new name and leave the old
one until the old jobs are finished.

### Can I change the payload class?
Adding fields is safe (old jobs get `null`), removing fields is safe (ignored). Renaming a field or
changing its type incompatibly affects jobs already waiting: an unreadable payload fails the job
without retry.

### What happens during a rolling deployment?
Old and new versions share the table. Jobs whose type an instance doesn't know are postponed for
another instance. Deploy new job types to workers before code that creates them.

---

## Comparison and limits

### How is this different from Spring's `@Scheduled` or `@Async`?
Those run in memory: a restart loses the work, every instance runs `@Scheduled` itself, and there
are no retries or history. Taskdule stores every job, runs a schedule once across all instances,
retries and records attempts.

### How is it different from JobRunr or db-scheduler?
Similar idea. Taskdule uses only portable SQL (the same code on every supported database), favors
compiler-checked method references over serialized lambdas, and keeps everything in plain tables
you can query.

### Is job order guaranteed?
Higher priority first, then oldest first, but jobs run in parallel and retries change the order.
If job B needs job A's result, create B at the end of A.

### Are there callbacks like "on success, run X"?
Not yet. Create the follow-up job at the end of the job itself; with an idempotency key it is safe
even if the job runs twice.
