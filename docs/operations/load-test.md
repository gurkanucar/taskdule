# Load test

🇬🇧 English | [🇹🇷 Türkçe](load-test.tr.md)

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
