# Database

🇬🇧 English | [🇹🇷 Türkçe](database.tr.md)

## Supported databases

| Database | Tested | Script |
|---|---|---|
| PostgreSQL | 17 | `postgresql.sql` |
| MySQL | 8.4 | `mysql.sql` |
| MariaDB | 11.4 | `mysql.sql` |
| Oracle | 23 Free (12c or later) | `oracle.sql` |
| H2 | 2.x (tests, demos) | `h2.sql` |

The SQL is the same on every database (no `SKIP LOCKED`, `RETURNING`, upserts or functions),
except for the row limit: `LIMIT n`, and `FETCH FIRST n ROWS ONLY` on Oracle, which therefore
needs 12c or later. With the limit in the query the database reads only the rows it returns;
without it PostgreSQL and Oracle sorted every waiting job on each claim. The schema differs
only in the large-text and timestamp types. SQL Server is not supported yet.

## Tables

| Table | Rows |
|---|---|
| `taskdule_jobs` | One per job |
| `taskdule_job_attempts` | One per finished attempt; deleted with the job |
| `taskdule_recurring_jobs` | One per recurring definition |

```mermaid
erDiagram
    taskdule_jobs ||--o{ taskdule_job_attempts : "attempts (job_id)"
    taskdule_recurring_jobs ||--o{ taskdule_jobs : "creates (idempotency_key)"
    taskdule_jobs {
        varchar id PK
        varchar job_type
        text payload
        text result
        varchar status
        varchar queue_name
        int priority
        int attempt_count
        int max_attempts
        varchar idempotency_key UK
        timestamp available_at
        varchar lease_owner
        timestamp lease_until
        text last_error
    }
    taskdule_job_attempts {
        varchar id PK
        varchar job_id
        int attempt
        varchar worker_id
        varchar outcome
        text error
    }
    taskdule_recurring_jobs {
        varchar id PK
        varchar job_type
        varchar schedule_expression
        varchar zone_id
        timestamp next_run_at
    }
```

Change the prefix with `taskdule.jdbc.table-prefix` (letters, digits, `_`, at most 12 characters,
so that every name fits Oracle's 30-character limit).

## Who creates the tables

**Taskdule (default).** `taskdule.jdbc.initialize-schema=true` creates missing tables and indexes
at startup. Safe with several instances starting at once.

**You** (DBA, Flyway, Liquibase, no DDL rights for the application):

```yaml
taskdule.jdbc.initialize-schema: false
```

Run the script for your database, found in the `taskdule-jdbc` jar under
`META-INF/taskdule/schema/` and in the repository at
[`taskdule-jdbc/src/main/resources/META-INF/taskdule/schema/`](https://github.com/gurkanucar/taskdule/tree/master/taskdule-jdbc/src/main/resources/META-INF/taskdule/schema).
With another prefix, replace `taskdule_` in it. As a Flyway migration, copy it to
`db/migration/V1__taskdule.sql`. You can also render it in code:
`JdbcSchema.script("taskdule_", JdbcSchema.Database.POSTGRESQL)`.

With `initialize-schema: false` Taskdule checks at startup that every table and column exists and
otherwise **refuses to start**, naming what is missing and the script to run.

## Indexes

| Index | Used by |
|---|---|
| `jobs (status, priority DESC, available_at, id, queue_name)` | Claiming: the next PENDING jobs in order, without sorting the backlog |
| `jobs (status, queue_name, priority DESC, available_at, id)` | Claiming for a queue with its own limit |
| `jobs (status, available_at)` | Moving due SCHEDULED / RETRYING jobs to PENDING, counts per status |
| `jobs (status, lease_until)` | Finding expired leases |
| `jobs (status, completed_at)` | Retention |
| `jobs (idempotency_key)` unique | Idempotency, recurring runs |
| `jobs (correlation_id)` | Search by correlation id |
| `jobs (created_at, id)` | Listing newest first, page by page (dashboard, `search`) |
| `job_attempts (job_id)` | Attempt history, deleting with the job |
| `recurring_jobs (paused, next_run_at)` | Finding due recurring jobs |

## Retention

Finished jobs are deleted after a while, with their history, in batches of 500:

```yaml
taskdule.retention:
  succeeded: 7d
  failed: 30d
  cancelled: 7d
  cleanup-interval: 1h       # 0 for a status keeps those jobs forever
```

Runs on worker instances; several instances deleting at once is safe.
