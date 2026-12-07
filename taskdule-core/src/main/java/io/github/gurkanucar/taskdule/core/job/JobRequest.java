package io.github.gurkanucar.taskdule.core.job;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Everything needed to create a job. Build one with {@link #builder(Class, Object)} for a
 * {@link JobHandler} class or {@link #builder(String, Object)} for a job type name (for example a
 * method annotated with {@link Job}).
 *
 * <pre>{@code
 * JobRequest.builder(SendEmailJob.class, new SendEmailPayload(userId))
 *         .queue("notifications")
 *         .maxAttempts(5)
 *         .idempotencyKey("welcome-email:" + userId)
 *         .build();
 * }</pre>
 *
 * @param <P> payload type
 */
public final class JobRequest<P> {

    static final int MAX_TEXT_LENGTH = 255;
    static final int MAX_QUEUE_LENGTH = 100;

    private final String jobType;
    private final @Nullable Class<?> handlerType;
    private final @Nullable P payload;
    private final boolean payloadSerialized;
    private final @Nullable String name;
    private final @Nullable String queue;
    private final @Nullable Integer priority;
    private final @Nullable Integer maxAttempts;
    private final @Nullable Instant runAt;
    private final @Nullable Duration timeout;
    private final @Nullable String idempotencyKey;
    private final @Nullable String correlationId;

    private JobRequest(Builder<P> builder) {
        this.jobType = builder.jobType;
        this.handlerType = builder.handlerType;
        this.payload = builder.payload;
        this.payloadSerialized = builder.payloadSerialized;
        this.name = builder.name;
        this.queue = builder.queue;
        this.priority = builder.priority;
        this.maxAttempts = builder.maxAttempts;
        this.runAt = builder.runAt;
        this.timeout = builder.timeout;
        this.idempotencyKey = builder.idempotencyKey;
        this.correlationId = builder.correlationId;
    }

    public static <P> Builder<P> builder(Class<? extends JobHandler<P, ?>> handlerType,
            @Nullable P payload) {
        Objects.requireNonNull(handlerType, "handlerType");
        return new Builder<>(JobTypes.nameOf(handlerType), handlerType, payload);
    }

    /** For a job type registered by name, such as a {@link Job} method. */
    public static <P> Builder<P> builder(String jobType, @Nullable P payload) {
        Objects.requireNonNull(jobType, "jobType");
        if (jobType.isBlank()) {
            throw new IllegalArgumentException("jobType must not be blank");
        }
        return new Builder<>(jobType, null, payload);
    }

    /** For a {@link Job} method without parameters, such as {@code ReportJobs::rebuild}. */
    public static <T> Builder<Void> builder(JobMethod.NoArgs<T> method) {
        return builder(JobMethod.jobTypeOf(method), null);
    }

    /** For a {@link Job} method that takes only the {@link JobContext}. */
    public static <T> Builder<Void> builder(JobMethod.WithContext<T> method) {
        return builder(JobMethod.jobTypeOf(method), null);
    }

    /** For a {@link Job} method with a payload, such as {@code EmailJobs::sendWelcome}. */
    public static <T, P> Builder<P> builder(JobMethod.WithPayload<T, P> method,
            @Nullable P payload) {
        return builder(JobMethod.jobTypeOf(method), payload);
    }

    /** For a {@link Job} method with a payload and the {@link JobContext}. */
    public static <T, P> Builder<P> builder(JobMethod.WithPayloadAndContext<T, P> method,
            @Nullable P payload) {
        return builder(JobMethod.jobTypeOf(method), payload);
    }

    /** For a {@link Job} method with two arguments, such as {@code send(email, name)}. */
    public static <T, A, B> Builder<JobArguments> builder(JobMethod.WithTwoArgs<T, A, B> method,
            @Nullable A a, @Nullable B b) {
        return builder(JobMethod.jobTypeOf(method), JobArguments.of(a, b));
    }

    public static <T, A, B> Builder<JobArguments> builder(
            JobMethod.WithTwoArgsAndContext<T, A, B> method, @Nullable A a, @Nullable B b) {
        return builder(JobMethod.jobTypeOf(method), JobArguments.of(a, b));
    }

    public static <T, A, B, C> Builder<JobArguments> builder(
            JobMethod.WithThreeArgs<T, A, B, C> method, @Nullable A a, @Nullable B b,
            @Nullable C c) {
        return builder(JobMethod.jobTypeOf(method), JobArguments.of(a, b, c));
    }

    public static <T, A, B, C> Builder<JobArguments> builder(
            JobMethod.WithThreeArgsAndContext<T, A, B, C> method, @Nullable A a, @Nullable B b,
            @Nullable C c) {
        return builder(JobMethod.jobTypeOf(method), JobArguments.of(a, b, c));
    }

    /**
     * For a payload that is already serialized, for example one stored by a recurring job; it is
     * stored as is.
     */
    public static Builder<String> builderWithSerializedPayload(String jobType,
            @Nullable String serializedPayload) {
        Builder<String> builder = builder(jobType, serializedPayload);
        builder.payloadSerialized = true;
        return builder;
    }

    public String jobType() {
        return jobType;
    }

    /** Whether {@link #payload()} is already serialized. */
    public boolean isPayloadSerialized() {
        return payloadSerialized;
    }

    /** The handler class, when the request was built from one. */
    public @Nullable Class<?> handlerType() {
        return handlerType;
    }

    public @Nullable P payload() {
        return payload;
    }

    public @Nullable String name() {
        return name;
    }

    public @Nullable String queue() {
        return queue;
    }

    public @Nullable Integer priority() {
        return priority;
    }

    public @Nullable Integer maxAttempts() {
        return maxAttempts;
    }

    public @Nullable Instant runAt() {
        return runAt;
    }

    public @Nullable Duration timeout() {
        return timeout;
    }

    public @Nullable String idempotencyKey() {
        return idempotencyKey;
    }

    public @Nullable String correlationId() {
        return correlationId;
    }

    public static final class Builder<P> {

        private final String jobType;
        private final @Nullable Class<?> handlerType;
        private final @Nullable P payload;
        private boolean payloadSerialized;
        private @Nullable String name;
        private @Nullable String queue;
        private @Nullable Integer priority;
        private @Nullable Integer maxAttempts;
        private @Nullable Instant runAt;
        private @Nullable Duration timeout;
        private @Nullable String idempotencyKey;
        private @Nullable String correlationId;

        private Builder(String jobType, @Nullable Class<?> handlerType, @Nullable P payload) {
            this.jobType = checkLength("jobType", jobType, MAX_TEXT_LENGTH);
            this.handlerType = handlerType;
            this.payload = payload;
        }

        /** A human readable name shown in logs and dashboards. */
        public Builder<P> name(String name) {
            this.name = checkLength("name", name, MAX_TEXT_LENGTH);
            return this;
        }

        public Builder<P> queue(String queue) {
            this.queue = checkLength("queue", queue, MAX_QUEUE_LENGTH);
            return this;
        }

        /** Higher priority jobs are picked first. Default 0. */
        public Builder<P> priority(int priority) {
            this.priority = priority;
            return this;
        }

        /** Maximum attempts including the first run; must be at least 1. */
        public Builder<P> maxAttempts(int maxAttempts) {
            if (maxAttempts < 1) {
                throw new IllegalArgumentException("maxAttempts must be at least 1");
            }
            this.maxAttempts = maxAttempts;
            return this;
        }

        /** Run the job no earlier than this time. Default: now. */
        public Builder<P> runAt(Instant runAt) {
            this.runAt = Objects.requireNonNull(runAt, "runAt");
            return this;
        }

        /**
         * Maximum run time of one attempt. When exceeded the job is interrupted and the attempt
         * counts as failed (and is retried if attempts remain).
         */
        public Builder<P> timeout(Duration timeout) {
            Objects.requireNonNull(timeout, "timeout");
            if (timeout.isZero() || timeout.isNegative()) {
                throw new IllegalArgumentException("timeout must be positive");
            }
            this.timeout = timeout;
            return this;
        }

        /**
         * At most one job of this type is ever created per key: submitting again with the same key
         * returns the existing job's id.
         */
        public Builder<P> idempotencyKey(String idempotencyKey) {
            this.idempotencyKey = checkLength("idempotencyKey", idempotencyKey, MAX_TEXT_LENGTH);
            return this;
        }

        /** Free-form id linking the job to a business process, for searching and logging. */
        public Builder<P> correlationId(String correlationId) {
            this.correlationId = checkLength("correlationId", correlationId, MAX_TEXT_LENGTH);
            return this;
        }

        public JobRequest<P> build() {
            return new JobRequest<>(this);
        }

        private static String checkLength(String field, String value, int max) {
            Objects.requireNonNull(value, field);
            if (value.isBlank() || value.length() > max) {
                throw new IllegalArgumentException(
                        field + " must be non-blank and at most " + max + " characters");
            }
            return value;
        }
    }
}
