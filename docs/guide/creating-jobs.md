# Creating jobs

🇬🇧 English | [🇹🇷 Türkçe](creating-jobs.tr.md)

Inject `Jobs`. Every way below returns the `JobId`.

## By method reference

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

## By handler class

```java
jobs.enqueue(SendWelcomeEmailJob.class, new Welcome(email));
jobs.schedule(SendWelcomeEmailJob.class, new Welcome(email), runAt);
```

## By name

For job types defined elsewhere, or in another application sharing the database:

```java
jobs.enqueue("send-welcome-email", new Welcome(email));
jobs.schedule("send-welcome-email", new Welcome(email), runAt);
jobs.enqueue("send-email", JobArguments.of(to, subject));   // several arguments
```

## With all settings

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

## In transactions

With Spring's transaction management the job row is written on the transaction's connection:

```java
@Transactional
public void register(User user) {
    users.save(user);
    jobs.enqueue(MailJobs::sendWelcome, new Welcome(user.email()));  // only if the commit succeeds
}
```

Outside a transaction the job is committed immediately.

## Idempotency

`idempotencyKey` makes creating a job safe to repeat (a retried HTTP request, a re-delivered
message): if a job with the same key and job type exists, **no job is created and the existing
id is returned**. Concurrent creates from several instances race on a unique index; exactly one
wins (verified by the load test: 40 jobs creating the same 2,500 keys at once). The key stays
taken until the job is deleted, including by [retention](../operations/database.md#retention).
