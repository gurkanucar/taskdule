# Getting started

🇬🇧 English | [🇹🇷 Türkçe](README.tr.md)

Taskdule runs background jobs for Java and Spring Boot applications and keeps them in the database
you already have. Jobs survive restarts, run on any instance, are retried on failure and can be
scheduled or recurring. There is no message broker and no extra server.

![Taskdule dashboard: jobs of every status, with counts and filters](../public/images/dashboard-jobs.png)

## How it works

A **job** is a row in your database: a job type (a name), a payload (JSON), a status and some
settings. Your code defines what each job type does; Taskdule stores the jobs and runs them.

```mermaid
flowchart LR
    code["Your code<br/>jobs.enqueue(...)"] -->|INSERT| jobs[("taskdule_jobs")]
    rec[("taskdule_recurring_jobs")] -->|one job per scheduled time| jobs
    subgraph instances["Application instances (any number)"]
        w1["Worker A"]
        w2["Worker B"]
        w3["Worker C"]
    end
    jobs <-->|claim, heartbeat, outcome| w1
    jobs <-->|claim, heartbeat, outcome| w2
    jobs <-->|claim, heartbeat, outcome| w3
    w1 & w2 & w3 -->|one row per attempt| att[("taskdule_job_attempts")]
```

- **Workers** in every application instance poll the table and **claim** due jobs, one
  `UPDATE ... SET status = 'RUNNING' WHERE id = ? AND status = 'PENDING'` per job. Only one
  worker's update can match, so only one worker wins a job. Each worker picks at random among the
  next jobs of the same priority, so workers rarely compete for the same row. Jobs run on virtual
  threads.
- A running job holds a **lease** that its worker renews (heartbeat). If the instance dies, the
  lease expires and another instance runs the job again.
- No database transaction is open while a job runs.

### Guarantees

| | |
|---|---|
| Delivery | **At least once.** A job runs again only if its instance died (or lost its lease) before the outcome was stored. Make handlers idempotent where a second run would hurt. |
| Durability | Jobs survive restarts, crashes and deployments. |
| Transactions | A job created inside a Spring transaction is stored in it: rolled back with your data. |
| Uniqueness | With an idempotency key, at most one job per key and job type. A recurring job creates one job per scheduled time, whatever the number of instances. |
| Ordering | Higher priority first, then oldest first, **best effort**: jobs run in parallel and retries change the order. |

### Job statuses

```mermaid
stateDiagram-v2
    direction LR
    [*] --> PENDING: enqueue
    [*] --> SCHEDULED: schedule (runAt in the future)
    SCHEDULED --> PENDING: runAt reached
    PENDING --> RUNNING: claimed by a worker
    RUNNING --> SUCCEEDED
    RUNNING --> RETRYING: failed, attempts left
    RETRYING --> PENDING: retry delay over
    RUNNING --> FAILED: no attempts left / non-retryable
    RUNNING --> RETRYING: instance died (lease expired)
    PENDING --> CANCELLED: cancel
    SCHEDULED --> CANCELLED: cancel
    RETRYING --> CANCELLED: cancel
    RUNNING --> CANCELLED: cancel (job is interrupted)
    FAILED --> PENDING: retry
    CANCELLED --> PENDING: retry
    SUCCEEDED --> [*]: deleted by retention
    FAILED --> [*]: deleted by retention
```

## Installation

Requirements: Java 21+, Spring Boot 4, and one of the [supported databases](../operations/database.md).

The library is published with [JitPack](https://jitpack.io/#gurkanucar/taskdule).

::: code-group

```kotlin [Gradle (Kotlin)]
repositories {
    mavenCentral()
    maven("https://jitpack.io")
}
dependencies {
    implementation("com.github.gurkanucar.taskdule:taskdule-spring-boot-starter:<version>")
    // optional web dashboard (Spring MVC applications)
    implementation("com.github.gurkanucar.taskdule:taskdule-spring-boot-dashboard:<version>")
}
```

```xml [Maven]
<repositories>
  <repository>
    <id>jitpack.io</id>
    <url>https://jitpack.io</url>
  </repository>
</repositories>

<dependency>
  <groupId>com.github.gurkanucar.taskdule</groupId>
  <artifactId>taskdule-spring-boot-starter</artifactId>
  <version>VERSION</version>
</dependency>
```

:::

The starter uses your application's `DataSource`. With the defaults it creates its tables at
startup; see [Database](../operations/database.md#who-creates-the-tables) to create them yourself.

| Module | Contents |
|---|---|
| `taskdule-core` | API, worker, retries, recurring jobs. No Spring, no JSON library. |
| `taskdule-jdbc` | Storage on plain JDBC, schema scripts |
| `taskdule-jackson` | JSON serialization with Jackson 3 |
| `taskdule-spring-boot-autoconfigure` | Spring Boot integration |
| `taskdule-spring-boot-starter` | The dependency to add |
| `taskdule-spring-boot-dashboard` | Optional dashboard |

## Your first job

1. Write the job: a method of a Spring bean with `@Job`.

   ```java
   @Service
   public class MailJobs {

       @Job(name = "send-welcome-email", maxAttempts = 5, timeout = "2m")
       public void sendWelcome(Welcome welcome) {
           mailer.send(welcome.email(), "Welcome!");
       }
   }

   public record Welcome(String email) {}
   ```

2. Create jobs with the `Jobs` bean.

   ```java
   @Service
   public class SignupService {

       private final Jobs jobs;

       @Transactional
       public void register(User user) {
           users.save(user);
           jobs.enqueue(MailJobs::sendWelcome, new Welcome(user.email()));      // now
           jobs.schedule(MailJobs::sendWelcome, new Welcome(user.email()),
                   Instant.now().plus(3, ChronoUnit.DAYS));                     // later
       }
   }
   ```

3. Start the application. The worker picks the job up within the poll interval (2 seconds by
   default), retries it on failure and stores every attempt.

4. Optionally, see it in the [dashboard](../operations/monitoring.md#dashboard):

   ```yaml
   taskdule:
     dashboard:
       enabled: true   # http://localhost:8080/taskdule
   ```

   Every job shows its payload, result and the history of its attempts, with the error of each
   failed one:

   ![A job that succeeded on its second attempt, with its attempt history](../public/images/dashboard-job-detail.png)

## Next steps

- [Use cases](../use-cases/README.md): exports by mail, notifications, REST integrations with
  retries, batches, and when to use something else
- [Defining jobs](../guide/defining-jobs.md) and [creating jobs](../guide/creating-jobs.md) in all their forms
- [Failures and retries](../guide/failures-and-retries.md)
- [Recurring jobs](../guide/recurring-jobs.md)
- [Running several instances](../operations/multiple-instances.md)
- [Configuration reference](../operations/configuration.md)
- [FAQ](../faq/README.md)
