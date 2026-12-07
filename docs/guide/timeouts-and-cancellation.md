# Timeouts and cancellation

🇬🇧 English | [🇹🇷 Türkçe](timeouts-and-cancellation.tr.md)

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
