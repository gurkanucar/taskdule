# Recurring jobs

🇬🇧 English | [🇹🇷 Türkçe](recurring-jobs.tr.md)

A recurring job is a **definition in the database** (name, job type, schedule, payload). Workers
create one normal job per scheduled time: retries, timeouts and history work as for any job.
Every instance may process the schedule; each run is created exactly once (its idempotency key is
`recurring:{name}:{time}`).

```mermaid
sequenceDiagram
    participant W1 as Worker 1
    participant W2 as Worker 2
    participant DB as Database
    Note over W1,W2: both see "nightly-cleanup" is due at 03:00
    W1->>DB: INSERT job, key recurring:nightly-cleanup:03:00
    W2->>DB: INSERT job, same key
    DB-->>W2: unique key violation, skipped
    W1->>DB: next run at tomorrow 03:00
    Note over DB: one job, run like any other job
```

## With an annotation

```java
@RecurringJob(name = "nightly-cleanup", cron = "0 0 3 * * *", zone = "Europe/Istanbul")
public void cleanup() { ... }

@RecurringJob(name = "sync", every = "15m", overlapPolicy = OverlapPolicy.QUEUE,
              queue = "integrations", timeout = "10m", maxAttempts = 3)  // job settings: optional
public void sync(JobContext context) { ... }
```

One annotation holds both the schedule and the job settings (`queue`, `timeout`,
`maxAttempts`, `priority`); a recurring method must not also have `@Job`. The method takes no
payload, at most a `JobContext`.

The definition is created or updated at every startup; changing the schedule in code takes effect
on the next deployment. Removing the annotation does **not** delete the definition: call
`recurringJobs.delete("name")` (the worker logs a warning for definitions without handler).

### The name

| Question | Answer |
|---|---|
| Required? | Yes. `name` has no default, so it does not compile without one; a blank name fails at startup. At most 200 characters. |
| What is it? | The key of the schedule in the database **and** the job type of the jobs it creates: `jobs.enqueue("sync")` runs the method outside the schedule, and the dashboard shows `sync` as the job type. |
| Unique? | Yes, across the application: no other recurring job and no `@Job` may use the same name. |
| Two methods with the same name? | The application does not start: `Job type 'sync' is registered twice: Class#first and Class#second`. The same goes for a `@Job(name = "sync")` elsewhere. |
| Why not the method name? | The name is stored with the schedule and every job. Renaming the method must not orphan them, so the name is written out and kept stable. |
| Two services sharing one database? | Nothing can detect that across applications: both would write the same schedule. Give them different names or a different `taskdule.jdbc.table-prefix`. |

## In code, with a lambda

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

## At runtime, for an existing job type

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

## Schedules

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

## Policies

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
