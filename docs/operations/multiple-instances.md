# Running several instances

🇬🇧 English | [🇹🇷 Türkçe](multiple-instances.tr.md)

Any number of instances can share one database; nothing else (no broker, no leader election).

```mermaid
sequenceDiagram
    participant A as Instance A
    participant DB as Database
    participant B as Instance B
    A->>DB: claim job 42 (RUNNING, lease until t+60s)
    loop every heartbeat-interval
        A->>DB: renew lease
    end
    Note over A: crash (kill -9, OOM, power)
    Note over DB: lease expires
    B->>DB: recover expired leases
    DB-->>B: job 42 back to RETRYING,<br/>attempt LEASE_EXPIRED recorded
    B->>DB: claim job 42 again
    B->>DB: SUCCEEDED
```

## What happens when an instance...

| Event | Result |
|---|---|
| shuts down normally (SIGTERM) | Stops taking jobs, waits `worker.shutdown-timeout` for running ones, then interrupts the rest; those are recovered after their lease expires. |
| crashes / is killed (SIGKILL, OOM, power) | Its running jobs keep their lease until `lease.duration` passes, then another instance runs them again (`LEASE_EXPIRED` in the history). |
| loses the database for a while | Polls fail and are retried; leases that cannot be renewed expire and the jobs are re-run elsewhere. |
| runs a different version (rolling deploy) | Jobs of types it does not know are postponed for others; new job types should be deployed to workers before producers use them. |

## Leases

```yaml
taskdule.lease:
  duration: 60s             # how long a job stays reserved without a heartbeat
  heartbeat-interval: 15s   # renewal; duration must be at least 2× this
  recovery-interval: 30s    # how often expired leases are looked for
```

A shorter `duration` re-runs jobs of a dead instance sooner, but a long GC pause or a slow
database could then make a healthy instance lose its job (it is interrupted and the outcome
discarded). The defaults suit most applications.

## Sizing

Per instance, a worker uses database connections for polling, heartbeats and storing outcomes,
and your jobs use their own. A safe pool size is `concurrency + 4` plus what your jobs need.
Throughput is limited mostly by the database: each job is about five short statements (claim,
outcome, attempt history, and your own work). See [Load test](load-test.md) for numbers.
