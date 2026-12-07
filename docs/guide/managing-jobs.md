# Reading and managing jobs

🇬🇧 English | [🇹🇷 Türkçe](managing-jobs.tr.md)

```java
Optional<JobInfo> job = jobs.get(id);              // status, attempts, error, times, payload...
Optional<ReportFile> r = jobs.getResult(id, ReportFile.class);   // only when SUCCEEDED
List<JobAttempt> history = jobs.getAttempts(id);   // one entry per finished attempt

JobPage page = jobs.search(new JobFilter(Set.of(JobStatus.FAILED), "mail", null, null), null, 50);
JobPage next = jobs.search(filter, page.nextCursor(), 50);   // newest first, cursor paging
Map<JobStatus, Long> counts = jobs.countByStatus();

jobs.retry(id);    // FAILED or CANCELLED: run again now with a fresh attempt count
jobs.cancel(id);   // waiting or running
jobs.delete(id);   // anything but RUNNING; also deletes its attempt history
```

`JobFilter(statuses, queue, jobType, correlationId)`; `null` or empty means any.
`JobFilter.all()`, `JobFilter.withStatus(...)`.

Attempt outcomes: `SUCCEEDED`, `RETRY_SCHEDULED`, `DEFERRED`, `FAILED`, `LEASE_EXPIRED` (the
instance died; recorded by the instance that recovered it), `ABANDONED` (finished after the job
was cancelled or taken over; outcome discarded).

**Job ids in web code.** `JobId` converts by itself:

```java
@GetMapping("/jobs/{id}")
ResponseEntity<JobInfo> job(@PathVariable JobId id) {     // invalid id → 400
    return ResponseEntity.of(jobs.get(id));
}
// JSON: "jobId": "1f318d25-..." (plain string), both ways
```

Elsewhere use `JobId.parse(text)`. Methods taking a job id never accept a `String`, so a job
type, key or recurring job name cannot be passed by mistake.
