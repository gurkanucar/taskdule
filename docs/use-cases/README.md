# Use cases

🇬🇧 English | [🇹🇷 Türkçe](README.tr.md)

Taskdule fits work that **your application** does in the background, may take a while, may fail
and must not get lost. Below are the cases it was built for, with code, and the cases where
something else fits better.

| Scenario | Fits? |
|---|---|
| [Report exported to Excel and sent by mail](#report-exported-to-excel-and-sent-by-mail) | ✅ |
| [Notifying a business unit when a form is submitted](#notifying-a-business-unit-when-a-form-is-submitted) | ✅ |
| [Calling external REST services with retries](#calling-external-rest-services-with-retries) | ✅ |
| [Reminders and escalations after a delay](#reminders-and-escalations-after-a-delay) | ✅ |
| [Nightly synchronization and reconciliation](#nightly-synchronization-and-reconciliation) | ✅ |
| [Monthly batch for every customer](#monthly-batch-for-every-customer) | ✅ |
| [Schedules that users configure](#schedules-that-users-configure) | ✅ |
| [Documents, PDFs and files](#documents-pdfs-and-files) | ✅ |
| [High-volume event streams, messages between systems, strict ordering, sub-second latency, long workflows](#when-taskdule-is-not-the-right-tool) | ❌ |

## Report exported to Excel and sent by mail

A user filters a large list in the back office and clicks **Export**. Building the file takes
minutes; the request must return at once, and the file must arrive even if the instance restarts
in between.

```java
public record ExportRequest(String requestedBy, OrderFilter filter) {}

@Service
class ExportJobs {

    @Job(name = "export-orders", queue = "reports", timeout = "20m", maxAttempts = 3)
    public String exportOrders(ExportRequest request, JobContext context) {
        Path file = Files.createTempFile("orders", ".xlsx");
        try (var workbook = new SXSSFWorkbook(); var out = Files.newOutputStream(file)) {
            var sheet = workbook.createSheet("Orders");
            int row = 0;
            for (var page : orders.pages(request.filter())) {     // read page by page
                if (context.isCancellationRequested()) {           // "Cancel" in the dashboard
                    throw new NonRetryableJobException("Cancelled by the user");
                }
                for (var order : page) {
                    writeRow(sheet.createRow(row++), order);
                }
            }
            workbook.write(out);
        }
        String url = storage.upload(file);                       // S3, file share, ...
        mailer.send(request.requestedBy(), "Your export is ready", url);
        return url;                                              // stored as the job's result
    }
}
```

```java
@PostMapping("/orders/export")
JobId export(@RequestBody OrderFilter filter, @RequestHeader("X-Request-Id") String requestId,
        Principal user) {
    return jobs.submit(JobRequest.builder(ExportJobs::exportOrders,
                    new ExportRequest(user.getName(), filter))
            .idempotencyKey("export:" + requestId)     // a double click creates one job
            .correlationId("user:" + user.getName())   // "my exports" with jobs.search(...)
            .build());
}
```

- `queue-concurrency.reports: 2` keeps at most two exports per instance, so they never take all
  workers away from other jobs.
- If the instance dies halfway, another one starts the export again; the mail is sent only after
  the file is complete.
- Send a link, not the file: mail servers reject large attachments, and the payload stays small
  (only the filter).
- The screen can show progress with `jobs.get(id)`: status, attempts, result (the URL) or error.

## Notifying a business unit when a form is submitted

A purchase request, a leave request or a complaint form is saved, and the responsible unit must
get a mail. The mail must go **only if** the form was really saved, and a mail server outage must
not lose it.

```java
@Transactional
public PurchaseRequest submit(PurchaseRequestForm form) {
    PurchaseRequest saved = requests.save(PurchaseRequest.from(form));
    jobs.submit(JobRequest.builder(NotificationJobs::notifyPurchasing, saved.id())
            .idempotencyKey("purchase-request-submitted:" + saved.id())
            .build());
    return saved;
}
```

```java
@Job(name = "notify-purchasing", queue = "mail", maxAttempts = 10)
public void notifyPurchasing(long requestId) {
    PurchaseRequest request = requests.findById(requestId).orElseThrow();   // fresh data
    mailer.send(purchasingTeam(request.department()), "New purchase request", render(request));
}
```

- The job row is written in **the same transaction** as the form: if the save rolls back, there is
  no job and no mail (no "mail sent for a form that does not exist").
- SMTP down for an hour? The job is retried with exponential backoff (30s, 1m, 2m ... up to 1h);
  10 attempts cover several hours.
- The payload is the id, not the form: the mail always shows the current data.
- The same pattern works for SMS, push notifications, Slack/Teams messages, and audit records
  sent to another system.

## Calling external REST services with retries

The application talks to many services: ERP, CRM, payment, e-invoice, logistics. They are
sometimes slow, sometimes down, sometimes limit requests. A failed call must be repeated, but
not forever, and not for errors that will never succeed.

```java
@Job(name = "send-invoice-to-erp", queue = "erp", timeout = "30s", maxAttempts = 8)
public void sendInvoice(long invoiceId, JobContext context) {
    Invoice invoice = invoices.findById(invoiceId).orElseThrow();
    try {
        erp.post()
                .uri("/invoices")
                .header("Idempotency-Key", context.jobId().toString())   // same id on every attempt
                .body(ErpInvoice.from(invoice))
                .retrieve()
                .toBodilessEntity();
    } catch (HttpClientErrorException.TooManyRequests e) {
        Duration wait = retryAfter(e).orElse(Duration.ofMinutes(1));
        throw new DeferredJobException(wait, "ERP rate limit");          // not counted as an attempt
    } catch (HttpClientErrorException e) {
        throw new NonRetryableJobException("ERP rejected the invoice: " + e.getStatusCode(), e);
    }
    // 5xx, timeouts, connection errors: thrown as they are, retried with backoff
}
```

| Error | Behavior |
|---|---|
| 5xx, timeout, connection refused | Retried with exponential backoff and jitter |
| 429 Too Many Requests | `DeferredJobException`: waits as long as the service asks, the attempt is not counted |
| 400, 404, 422 (bad data) | `NonRetryableJobException`: `FAILED` at once, error kept |
| Retries used up | `FAILED`; every attempt's error stays in the history |

- **One queue per integration** with its own limit (`queue-concurrency.erp: 4`): a slow ERP
  cannot block calls to the CRM, and the partner gets at most 4 parallel calls per instance.
- A job runs **at least once**: send the job id as an idempotency key if the service supports it,
  so a repeated call after a crash does not create the invoice twice.
- When the partner fixes their side, retry the failed jobs from the dashboard or with
  `jobs.retry(id)`; nothing has to be rebuilt by hand.

## Reminders and escalations after a delay

"If the customer has not completed the order in 24 hours, send a reminder." "If nobody answers
the ticket in 4 hours, notify the manager."

```java
@Transactional
public Ticket open(TicketForm form) {
    Ticket ticket = tickets.save(Ticket.from(form));
    jobs.schedule(TicketJobs::escalateIfUnanswered, ticket.id(),
            Instant.now().plus(Duration.ofHours(4)));
    return ticket;
}

@Job(name = "escalate-ticket")
public void escalateIfUnanswered(long ticketId) {
    Ticket ticket = tickets.findById(ticketId).orElseThrow();
    if (ticket.isAnswered()) {
        return;                         // answered in time: nothing to do
    }
    mailer.send(ticket.manager(), "Ticket waiting for 4 hours", render(ticket));
}
```

- The job survives restarts and deployments during those 4 hours.
- Checking the state when the job runs is simpler than cancelling it when the ticket is answered;
  both work (`jobs.cancel(id)`).

## Nightly synchronization and reconciliation

Every night, compare yesterday's payments with the bank statement; every 15 minutes, pull
changed products from the supplier.

```java
@RecurringJob(name = "reconcile-payments", cron = "0 30 2 * * *", zone = "Europe/Istanbul",
              queue = "batch", timeout = "1h", maxAttempts = 3)
public void reconcilePayments() { ... }

@RecurringJob(name = "sync-supplier-products", every = "15m", queue = "integrations")
public void syncSupplierProducts() { ... }
```

- With 5 instances it still runs **once** per scheduled time.
- If the previous run is still going, the next one is skipped (`overlapPolicy = SKIP`, the
  default), so two syncs never overlap.
- If every instance was down at 02:30 (a long deployment), it runs once when they are back
  (`misfirePolicy = FIRE_ONCE`).
- Pause it from the dashboard during a bank maintenance window, run it by hand with **Run now**.

## Monthly batch for every customer

Generate 50,000 invoices on the first of the month. One huge job would take hours, fail as a
whole and run on one instance. Split it instead:

```java
@RecurringJob(name = "monthly-invoices", cron = "0 0 1 1 * *", zone = "Europe/Istanbul")
public void createInvoiceJobs() {
    YearMonth month = YearMonth.now(ZoneId.of("Europe/Istanbul")).minusMonths(1);
    for (long customerId : customers.activeIds()) {
        jobs.submit(JobRequest.builder(InvoiceJobs::createInvoice, new InvoiceFor(customerId, month))
                .idempotencyKey("invoice:" + month + ":" + customerId)
                .correlationId("invoices:" + month)
                .build());
    }
}
```

- Every instance works on the invoices in parallel.
- One customer with bad data fails alone and shows up in the dashboard; the other 49,999 are done.
- The idempotency key makes the whole thing safe to run again: customers who already have a job
  are skipped.
- `jobs.search(new JobFilter(Set.of(JobStatus.FAILED), null, null, "invoices:2026-11"), ...)`
  lists what is left to fix.

## Schedules that users configure

Each customer picks when they want their report ("every Monday at 8", "first day of the month").
The schedule is data, created at runtime; the code is the same for everyone.

```java
public void saveSchedule(long customerId, String cron, String timeZone) {
    recurringJobs.register(RecurringJobDefinition.builder("report:" + customerId, "customer-report")
            .cron(cron)
            .zone(ZoneId.of(timeZone))
            .payload(new ReportFor(customerId))
            .build());
}

public void disableSchedule(long customerId) {
    recurringJobs.pause("report:" + customerId);
}
```

## Documents, PDFs and files

Contracts as PDF, thumbnails for uploaded images, OCR of scanned documents, virus scans,
archive exports. Each is a job with a timeout, an id as payload, and its own queue so that heavy
work does not slow down the rest.

## When Taskdule is not the right tool

| Need | Why not | Use instead |
|---|---|---|
| Tens of thousands of events per second (clickstream, telemetry, logs) | Every job is a few database writes; the database becomes the limit (the load test reaches 1,000–2,500 jobs/s). | Kafka, a stream processor |
| Messages that **other** systems or teams consume | Jobs are run by the application that defines them. Another service would need your code and your tables. | A message broker (Kafka, RabbitMQ), events |
| Strict order per key (ledger entries of one account, in order) | Jobs run in parallel; retries change the order. Priority and age are best effort. | Kafka partitions, or one job that processes a sequence |
| Work that must start within milliseconds | Workers poll the database (2 seconds by default). | Do it in the request, or use a broker |
| The user waits for the answer (validate a form, calculate a price) | A job adds a database round trip and a poll interval for nothing. | A normal method call |
| Long workflows with many steps, human approvals and compensation (sagas) | Taskdule runs single jobs; it does not model steps, waiting for approvals or rollback of earlier steps. A job can start the next one, but there is no workflow state. | A workflow engine (Temporal, Camunda) |
| Large data in the job (files, whole result sets) | Payloads are stored in the jobs table. | Store the file elsewhere, put its id in the payload |
| Side effects that must happen exactly once, with no way to make them idempotent | A job runs at least once: after a crash it can run again. | Make the call idempotent (keys, "already done?" checks), or a transactional outbox to a system that deduplicates |

If you hesitate, ask: *"Is this work my application does for itself, that may take a while or
fail, and must not be lost?"* If yes, it is a job.
