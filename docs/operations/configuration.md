# Configuration reference

🇬🇧 English | [🇹🇷 Türkçe](configuration.tr.md)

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
