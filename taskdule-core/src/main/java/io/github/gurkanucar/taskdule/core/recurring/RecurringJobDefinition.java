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
        String name,
        String jobType,
        @Nullable Object payload,
        String schedule,
        ZoneId zone,
        MisfirePolicy misfirePolicy,
        OverlapPolicy overlapPolicy) {

    static final int MAX_NAME_LENGTH = 200;

    public RecurringJobDefinition {
        Objects.requireNonNull(name, "name");
        if (name.isBlank() || name.length() > MAX_NAME_LENGTH) {
            throw new IllegalArgumentException("name must be non-blank and at most "
                    + MAX_NAME_LENGTH + " characters");
        }
        Objects.requireNonNull(jobType, "jobType");
        Schedule.parse(schedule);
        Objects.requireNonNull(zone, "zone");
        Objects.requireNonNull(misfirePolicy, "misfirePolicy");
        Objects.requireNonNull(overlapPolicy, "overlapPolicy");
    }

    /**
     * @param name unique name of the recurring job; several recurring jobs may run the same job
     *     type, for example with different payloads
     */
    public static <P> Builder<P> builder(String name,
            Class<? extends JobHandler<P, ?>> handlerType) {
        return new Builder<>(name, JobTypes.nameOf(handlerType));
    }

    /** For a job type registered by name, such as a {@code @Job} method. */
    public static Builder<Object> builder(String name, String jobType) {
        return new Builder<>(name, jobType);
    }

    public static final class Builder<P> {

        private final String name;
        private final String jobType;
        private @Nullable P payload;
        private @Nullable String schedule;
        private ZoneId zone = ZoneId.of("UTC"); // stored and shown as "UTC", like @RecurringJob
        private MisfirePolicy misfirePolicy = MisfirePolicy.FIRE_ONCE;
        private OverlapPolicy overlapPolicy = OverlapPolicy.SKIP;

        private Builder(String name, String jobType) {
            this.name = name;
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
            return new RecurringJobDefinition(name, jobType, payload, schedule, zone,
                    misfirePolicy, overlapPolicy);
        }
    }
}
