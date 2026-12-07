package io.github.gurkanucar.taskdule.core.worker;

import io.github.gurkanucar.taskdule.core.job.JobStatus;
import io.github.gurkanucar.taskdule.core.storage.JobStore;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Deletes finished jobs (and their attempts) once they are older than the retention period of
 * their status. Running and waiting jobs are never deleted.
 *
 * <p>An idempotency key becomes usable again once its job has been deleted.
 */
public final class RetentionTask implements MaintenanceTask {

    private static final Logger log = LoggerFactory.getLogger(RetentionTask.class);
    private static final int BATCH = 500;
    private static final int MAX_BATCHES_PER_RUN = 100;

    private final JobStore store;
    private final Map<JobStatus, Duration> retention;
    private final Duration interval;

    /**
     * @param retention how long to keep jobs per finished status; statuses not in the map, or
     *     with a zero duration, are kept forever
     */
    public RetentionTask(JobStore store, Map<JobStatus, Duration> retention, Duration interval) {
        this.store = Objects.requireNonNull(store, "store");
        this.retention = new EnumMap<>(JobStatus.class);
        retention.forEach((status, duration) -> {
            if (!status.isTerminal()) {
                throw new IllegalArgumentException("Only finished jobs can be cleaned up");
            }
            if (duration != null && !duration.isZero() && !duration.isNegative()) {
                this.retention.put(status, duration);
            }
        });
        this.interval = Objects.requireNonNull(interval, "interval");
    }

    @Override
    public String name() {
        return "retention";
    }

    @Override
    public Duration interval() {
        return interval;
    }

    @Override
    public void run(Instant now) {
        retention.forEach((status, keep) -> {
            int total = 0;
            for (int batch = 0; batch < MAX_BATCHES_PER_RUN; batch++) {
                int deleted = store.deleteFinished(status, now.minus(keep), BATCH);
                total += deleted;
                if (deleted < BATCH) {
                    break;
                }
            }
            if (total > 0) {
                log.info("Deleted {} {} job(s) older than {}", total, status, keep);
            }
        });
    }
}
