package io.github.gurkanucar.taskdule.core.recurring;

import io.github.gurkanucar.taskdule.core.job.JobHandler;
import io.github.gurkanucar.taskdule.core.job.JobTypes;
import java.time.Duration;
import java.time.ZoneId;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * A recurring job to register:
 *
 * <pre>{@code
 * RecurringJobDefinition.builder("daily-sales-report", GenerateReportJob.class)
 *         .payload(new ReportRequest("sales"))
 *         .cron("0 0 8 * * *")
 *         .zone(ZoneId.of("Europe/Istanbul"))
 *         .build();
 * }</pre>
 */
public record RecurringJobDefinition(
        String id,
        String jobType,
        @Nullable Object payload,
        String schedule,
        ZoneId zone,
        MisfirePolicy misfirePolicy,
        OverlapPolicy overlapPolicy) {

    static final int MAX_ID_LENGTH = 200;

    public RecurringJobDefinition {
        Objects.requireNonNull(id, "id");
        if (id.isBlank() || id.length() > MAX_ID_LENGTH) {
            throw new IllegalArgumentException("id must be non-blank and at most "
                    + MAX_ID_LENGTH + " characters");
        }
        Objects.requireNonNull(jobType, "jobType");
        Schedule.parse(schedule);
        Objects.requireNonNull(zone, "zone");
        Objects.requireNonNull(misfirePolicy, "misfirePolicy");
        Objects.requireNonNull(overlapPolicy, "overlapPolicy");
    }

    public static <P> Builder<P> builder(String id,
            Class<? extends JobHandler<P, ?>> handlerType) {
        return new Builder<>(id, JobTypes.nameOf(handlerType));
    }

    /** For a job type registered by name, such as a {@code @Job} method. */
    public static Builder<Object> builder(String id, String jobType) {
        return new Builder<>(id, jobType);
    }

    public static final class Builder<P> {

        private final String id;
        private final String jobType;
        private @Nullable P payload;
        private @Nullable String schedule;
        private ZoneId zone = ZoneId.of("UTC"); // stored and shown as "UTC", like @RecurringJob
        private MisfirePolicy misfirePolicy = MisfirePolicy.FIRE_ONCE;
        private OverlapPolicy overlapPolicy = OverlapPolicy.SKIP;

        private Builder(String id, String jobType) {
            this.id = id;
            this.jobType = jobType;
        }

        public Builder<P> payload(@Nullable P payload) {
            this.payload = payload;
            return this;
        }

        /** Cron expression or macro; see {@link Schedule}. */
        public Builder<P> cron(String cron) {
            this.schedule = cron;
            return this;
        }

        /** A cron expression, a macro such as {@code @daily}, or {@code @every 15m}. */
        public Builder<P> schedule(String expression) {
            this.schedule = expression;
            return this;
        }

        public Builder<P> every(Duration interval) {
            this.schedule = "@every " + interval;
            return this;
        }

        /** Time zone of the cron expression. Default UTC. */
        public Builder<P> zone(ZoneId zone) {
            this.zone = zone;
            return this;
        }

        public Builder<P> misfirePolicy(MisfirePolicy misfirePolicy) {
            this.misfirePolicy = misfirePolicy;
            return this;
        }

        public Builder<P> overlapPolicy(OverlapPolicy overlapPolicy) {
            this.overlapPolicy = overlapPolicy;
            return this;
        }

        public RecurringJobDefinition build() {
            if (schedule == null) {
                throw new IllegalStateException("Set cron(...) or every(...)");
            }
            return new RecurringJobDefinition(id, jobType, payload, schedule, zone,
                    misfirePolicy, overlapPolicy);
        }
    }
}
