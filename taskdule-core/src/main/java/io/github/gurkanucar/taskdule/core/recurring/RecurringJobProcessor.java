package io.github.gurkanucar.taskdule.core.recurring;

import io.github.gurkanucar.taskdule.core.client.Jobs;
import io.github.gurkanucar.taskdule.core.job.JobId;
import io.github.gurkanucar.taskdule.core.job.JobInfo;
import io.github.gurkanucar.taskdule.core.job.JobRequest;
import io.github.gurkanucar.taskdule.core.storage.RecurringJobRecord;
import io.github.gurkanucar.taskdule.core.storage.RecurringJobStore;
import io.github.gurkanucar.taskdule.core.worker.JobHandlerRegistry;
import io.github.gurkanucar.taskdule.core.worker.MaintenanceTask;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Creates the jobs of due recurring jobs.
 *
 * <p>Safe on any number of instances without transactions: each run's job is created with the
 * idempotency key {@code recurring:<id>:<scheduled time>}, so a run never creates two jobs, and
 * the next run time is advanced with an optimistic update. If an instance dies between the two
 * steps, the next pass repeats them and the duplicate job is not created.
 */
public final class RecurringJobProcessor implements MaintenanceTask {

    private static final Logger log = LoggerFactory.getLogger(RecurringJobProcessor.class);
    static final Duration MISFIRE_THRESHOLD = Duration.ofMinutes(1);
    static final int MAX_CATCH_UP = 100;
    private static final int BATCH = 50;

    private final RecurringJobStore store;
    private final Jobs jobs;
    private final Duration interval;
    private final @Nullable JobHandlerRegistry registry;
    private final AtomicBoolean checkedAll = new AtomicBoolean();
    private final Set<String> warned = ConcurrentHashMap.newKeySet();

    public RecurringJobProcessor(RecurringJobStore store, Jobs jobs,
            Duration interval) {
        this(store, jobs, interval, null);
    }

    /**
     * @param registry this worker's handlers; recurring jobs whose job type has none are
     *     reported once in the log. May be null to skip the check.
     */
    public RecurringJobProcessor(RecurringJobStore store, Jobs jobs, Duration interval,
            @Nullable JobHandlerRegistry registry) {
        this.store = Objects.requireNonNull(store, "store");
        this.jobs = Objects.requireNonNull(jobs, "jobs");
        this.interval = Objects.requireNonNull(interval, "interval");
        this.registry = registry;
    }

    // A definition whose code was removed or renamed, or one registered with a lambda on another
    // instance at runtime: its runs would wait for a handler forever.
    private void warnIfNoHandler(RecurringJobRecord record) {
        if (registry == null || registry.find(record.jobType()).isPresent()
                || !warned.add(record.name())) {
            return;
        }
        log.warn("Recurring job '{}' runs job type '{}', which has no handler on this worker. "
                + "Unless another application sharing this database handles it, its runs will "
                + "wait forever: register the job at startup, or remove the definition with "
                + "RecurringJobs.delete(\"{}\").", record.name(), record.jobType(), record.name());
    }

    @Override
    public String name() {
        return "recurring jobs";
    }

    @Override
    public Duration interval() {
        return interval;
    }

    @Override
    public void run(Instant now) {
        if (registry != null && checkedAll.compareAndSet(false, true)) {
            store.findAll().forEach(this::warnIfNoHandler);
        }
        for (RecurringJobRecord record : store.findDue(now, BATCH)) {
            warnIfNoHandler(record);
            try {
                process(record, now);
            } catch (RuntimeException e) {
                log.error("Could not run recurring job '{}'", record.name(), e);
            }
        }
    }

    void process(RecurringJobRecord record, Instant now) {
        Schedule schedule = Schedule.parse(record.schedule());
        ZoneId zone = ZoneId.of(record.zoneId());

        List<Instant> due = new ArrayList<>();
        for (Instant run = record.nextRunAt(); !run.isAfter(now) && due.size() < MAX_CATCH_UP;
                run = schedule.next(run, zone)) {
            due.add(run);
        }
        Instant latest = due.getLast();
        List<Instant> toCreate = switch (record.misfirePolicy()) {
            case CATCH_UP -> due;
            case FIRE_ONCE -> List.of(latest);
            case SKIP -> Duration.between(latest, now).compareTo(MISFIRE_THRESHOLD) <= 0
                    ? List.of(latest) : List.of();
        };
        if (due.size() > toCreate.size()) {
            log.info("Recurring job '{}' missed {} run(s); misfire policy {}", record.name(),
                    due.size() - toCreate.size(), record.misfirePolicy());
        }

        if (!toCreate.isEmpty() && record.overlapPolicy() != OverlapPolicy.ALLOW
                && previousStillActive(record)) {
            if (record.overlapPolicy() == OverlapPolicy.QUEUE) {
                return; // stay due; create the job once the previous one finishes
            }
            log.info("Recurring job '{}': previous job {} still active, skipping this run",
                    record.name(), record.lastJobId());
            toCreate = List.of();
        }

        Instant lastRunAt = record.lastRunAt();
        JobId lastJobId = record.lastJobId();
        for (Instant run : toCreate) {
            lastJobId = jobs.submit(JobRequest
                    .builderWithSerializedPayload(record.jobType(), record.payload())
                    .name(record.name())
                    .runAt(run)
                    .idempotencyKey("recurring:" + record.name() + ":" + run.toEpochMilli())
                    .correlationId(correlationId(record.name()))
                    .build());
            lastRunAt = run;
        }
        Instant nextRunAt = schedule.next(now, zone);
        // A concurrent instance may have advanced it already; that is fine.
        store.update(record.withNextRun(nextRunAt, lastRunAt, lastJobId, now),
                record.lockVersion());
    }

    private boolean previousStillActive(RecurringJobRecord record) {
        if (record.lastJobId() == null) {
            return false;
        }
        Optional<JobInfo> previous = jobs.get(record.lastJobId());
        return previous.isPresent() && !previous.get().status().isTerminal();
    }

    static String correlationId(String recurringId) {
        String id = "recurring:" + recurringId;
        return id.length() <= 255 ? id : id.substring(0, 255);
    }
}
