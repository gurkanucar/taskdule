package io.github.gurkanucar.taskdule.core.storage;

import io.github.gurkanucar.taskdule.core.job.JobId;
import io.github.gurkanucar.taskdule.core.recurring.MisfirePolicy;
import io.github.gurkanucar.taskdule.core.recurring.OverlapPolicy;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * A recurring job as stored.
 *
 * @param name unique name of the recurring job (column {@code id})
 * @param schedule cron expression, macro such as {@code @daily}, or {@code @every 5m}
 * @param zoneId time zone the schedule is evaluated in
 * @param nextRunAt the next scheduled run
 * @param lastRunAt the scheduled time of the last run that created a job
 * @param lastJobId the job created for that run
 */
public record RecurringJobRecord(
        String name,
        String jobType,
        @Nullable String payload,
        String schedule,
        String zoneId,
        MisfirePolicy misfirePolicy,
        OverlapPolicy overlapPolicy,
        boolean paused,
        Instant nextRunAt,
        @Nullable Instant lastRunAt,
        @Nullable JobId lastJobId,
        int lockVersion,
        Instant createdAt,
        Instant updatedAt) {

    public RecurringJobRecord withNextRun(Instant nextRunAt, @Nullable Instant lastRunAt,
            @Nullable JobId lastJobId, Instant now) {
        return new RecurringJobRecord(name, jobType, payload, schedule, zoneId, misfirePolicy,
                overlapPolicy, paused, nextRunAt, lastRunAt, lastJobId, lockVersion + 1,
                createdAt, now);
    }

    public RecurringJobRecord withPaused(boolean paused, Instant nextRunAt, Instant now) {
        return new RecurringJobRecord(name, jobType, payload, schedule, zoneId, misfirePolicy,
                overlapPolicy, paused, nextRunAt, lastRunAt, lastJobId, lockVersion + 1,
                createdAt, now);
    }
}
