# Queues, priority and concurrency

🇬🇧 English | [🇹🇷 Türkçe](queues-and-concurrency.tr.md)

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
  instance takes, and how many database connections it may need (see [Sizing](../operations/multiple-instances.md#sizing)).

## Deployment shapes

```mermaid
flowchart LR
    subgraph api["API instances<br/>worker.enabled=false"]
        a1["api-1"]
        a2["api-2"]
    end
    subgraph general["Worker instances<br/>queues: [default, mail]"]
        g1["worker-1"]
        g2["worker-2"]
    end
    subgraph heavy["Report instances<br/>queues: [reports]"]
        r1["reports-1"]
    end
    db[("Database")]
    a1 & a2 -->|create jobs| db
    db -->|default, mail| g1 & g2
    db -->|reports| r1
```

| Shape | Settings |
|---|---|
| Every instance runs everything (default) | nothing |
| API instances only create jobs, worker instances run them | API: `taskdule.worker.enabled=false`; worker: default |
| Dedicated instances for a queue | reports instances: `worker.queues: [reports]`; others: `worker.queues: [default, mail]` |

An instance with the worker disabled still creates and manages jobs, serves the dashboard and
registers recurring definitions; it just runs nothing.
