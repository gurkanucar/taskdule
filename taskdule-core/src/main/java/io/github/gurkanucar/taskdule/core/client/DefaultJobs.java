package io.github.gurkanucar.taskdule.core.client;

import io.github.gurkanucar.taskdule.core.job.JobArguments;
import io.github.gurkanucar.taskdule.core.job.JobAttempt;
import io.github.gurkanucar.taskdule.core.job.JobFilter;
import io.github.gurkanucar.taskdule.core.job.JobId;
import io.github.gurkanucar.taskdule.core.job.JobInfo;
import io.github.gurkanucar.taskdule.core.job.JobOptions;
import io.github.gurkanucar.taskdule.core.job.JobPage;
import io.github.gurkanucar.taskdule.core.job.JobRequest;
import io.github.gurkanucar.taskdule.core.job.JobStatus;
import io.github.gurkanucar.taskdule.core.job.JobTypes;
import io.github.gurkanucar.taskdule.core.serialization.JobSerializer;
import io.github.gurkanucar.taskdule.core.storage.DuplicateJobException;
import io.github.gurkanucar.taskdule.core.storage.JobStore;
import io.github.gurkanucar.taskdule.core.storage.NewJob;
import io.github.gurkanucar.taskdule.core.storage.StoredJob;
import io.github.gurkanucar.taskdule.core.worker.JobHandlerRegistry;
import io.github.gurkanucar.taskdule.core.worker.RegisteredHandler;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

public final class DefaultJobs implements Jobs {

    private final JobStore store;
    private final JobSerializer serializer;
    private final Clock clock;
    private final JobDefaults defaults;
    private final @Nullable JobHandlerRegistry registry;

    public DefaultJobs(JobStore store, JobSerializer serializer, Clock clock,
            JobDefaults defaults) {
        this(store, serializer, clock, defaults, null);
    }

    /**
     * @param registry used to look up {@code @Job} defaults of job types submitted by
     *     name; may be {@code null}
     */
    public DefaultJobs(JobStore store, JobSerializer serializer, Clock clock,
            JobDefaults defaults, @Nullable JobHandlerRegistry registry) {
        this.store = Objects.requireNonNull(store, "store");
        this.serializer = Objects.requireNonNull(serializer, "serializer");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.defaults = Objects.requireNonNull(defaults, "defaults");
        this.registry = registry;
    }

    @Override
    public JobId submit(JobRequest<?> request) {
        String jobType = request.jobType();
        JobOptions options = optionsFor(request);

        String queue = firstNonBlank(request.queue(), options.queue(), defaults.queue());
        int maxAttempts = firstNonNull(request.maxAttempts(), options.maxAttempts(),
                defaults.maxAttempts());
        int priority = firstNonNull(request.priority(), options.priority(), 0);
        Duration timeout = request.timeout() != null ? request.timeout()
                : options.timeout() != null ? options.timeout() : defaults.timeout();

        Instant now = clock.instant();
        Instant runAt = request.runAt() != null ? request.runAt() : now;
        JobStatus status = runAt.isAfter(now) ? JobStatus.SCHEDULED : JobStatus.PENDING;
        String idempotencyKey = request.idempotencyKey() != null
                ? scopedKey(jobType, request.idempotencyKey()) : null;

        if (idempotencyKey != null) {
            Optional<JobId> existing = store.findIdByIdempotencyKey(idempotencyKey);
            if (existing.isPresent()) {
                return existing.get();
            }
        }

        JobId id = JobId.random();
        String payload = request.isPayloadSerialized() ? (String) request.payload()
                : JobArguments.serialize(serializer, request.payload());
        NewJob job = new NewJob(id, jobType, request.name(), payload, status, queue, priority, maxAttempts,
                idempotencyKey, request.correlationId(), runAt, now, timeout);
        try {
            store.insert(job);
            return id;
        } catch (DuplicateJobException duplicate) {
            // Lost a race with a concurrent submit using the same key.
            return findAfterDuplicate(idempotencyKey, duplicate);
        }
    }

    @Override
    public Optional<JobInfo> get(JobId id) {
        return store.find(id).map(job -> toSnapshot(job, true));
    }

    @Override
    public <R> Optional<R> getResult(JobId id, Class<R> resultType) {
        return store.find(id)
                .filter(job -> job.status() == JobStatus.SUCCEEDED)
                .map(job -> serializer.deserialize(job.result(), resultType));
    }

    @Override
    public List<JobAttempt> getAttempts(JobId id) {
        return store.findAttempts(id);
    }

    @Override
    public JobPage search(JobFilter filter, @Nullable String cursor, int limit) {
        if (limit < 1 || limit > 500) {
            throw new IllegalArgumentException("limit must be between 1 and 500");
        }
        Instant createdBefore = null;
        JobId idBefore = null;
        if (cursor != null && !cursor.isBlank()) {
            String[] parts = cursor.split("_", 2);
            try {
                createdBefore = Instant.EPOCH.plus(Long.parseLong(parts[0]),
                        ChronoUnit.MICROS);
                idBefore = JobId.parse(parts[1]);
            } catch (RuntimeException e) {
                throw new IllegalArgumentException("Invalid cursor: " + cursor, e);
            }
        }
        List<StoredJob> found = store.search(filter, createdBefore, idBefore, limit + 1);
        boolean more = found.size() > limit;
        List<StoredJob> page = more ? found.subList(0, limit) : found;
        String next = null;
        if (more) {
            StoredJob last = page.getLast();
            long micros = ChronoUnit.MICROS.between(Instant.EPOCH,
                    last.createdAt());
            next = micros + "_" + last.id();
        }
        return new JobPage(page.stream().map(job -> toSnapshot(job, false)).toList(), next);
    }

    @Override
    public Map<JobStatus, Long> countByStatus() {
        Map<JobStatus, Long> counts = new EnumMap<>(JobStatus.class);
        for (JobStatus status : JobStatus.values()) {
            counts.put(status, 0L);
        }
        counts.putAll(store.countByStatus());
        return counts;
    }

    private JobOptions optionsFor(JobRequest<?> request) {
        if (request.handlerType() != null) {
            return JobOptions.of(JobTypes.definitionOf(request.handlerType()));
        }
        if (registry != null) {
            return registry.find(request.jobType()).map(RegisteredHandler::options)
                    .orElse(JobOptions.NONE);
        }
        return JobOptions.NONE;
    }

    private JobId findAfterDuplicate(@Nullable String idempotencyKey,
            DuplicateJobException duplicate) {
        if (idempotencyKey == null) {
            throw duplicate;
        }
        Optional<JobId> existing;
        try {
            existing = store.findIdByIdempotencyKey(idempotencyKey);
        } catch (RuntimeException lookupFailure) {
            // Some databases (PostgreSQL) abort the surrounding transaction on a constraint error.
            duplicate.addSuppressed(lookupFailure);
            throw duplicate;
        }
        return existing.orElseThrow(() -> duplicate);
    }

    static String scopedKey(String jobType, String idempotencyKey) {
        return jobType + ":" + idempotencyKey;
    }

    static JobInfo toSnapshot(StoredJob job, boolean withData) {
        String key = job.idempotencyKey();
        String prefix = job.jobType() + ":";
        if (key != null && key.startsWith(prefix)) {
            key = key.substring(prefix.length());
        }
        return new JobInfo(job.id(), job.jobType(), job.name(), job.status(), job.queue(),
                job.priority(), job.attemptCount(), job.maxAttempts(), key, job.correlationId(),
                withData ? job.payload() : null, withData ? job.result() : null,
                job.lastError(), job.leaseOwner(), job.availableAt(),
                job.createdAt(), job.updatedAt(), job.startedAt(), job.completedAt(),
                job.timeout());
    }

    private static int firstNonNull(@Nullable Integer first, @Nullable Integer second,
            int fallback) {
        return first != null ? first : second != null ? second : fallback;
    }

    private static String firstNonBlank(@Nullable String first, @Nullable String second,
            String fallback) {
        if (first != null && !first.isBlank()) {
            return first;
        }
        if (second != null && !second.isBlank()) {
            return second;
        }
        return fallback;
    }

    @Override
    public boolean retry(JobId id) {
        return store.requeue(id, clock.instant());
    }

    @Override
    public boolean cancel(JobId id) {
        return store.cancel(id, clock.instant());
    }

    @Override
    public boolean delete(JobId id) {
        return store.delete(id);
    }
}
