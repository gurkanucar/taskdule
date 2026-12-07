package io.github.gurkanucar.taskdule.core.storage;

import io.github.gurkanucar.taskdule.core.job.JobId;
import io.github.gurkanucar.taskdule.core.job.JobStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A job row as stored.
 *
 * @param executionToken set while RUNNING; identifies the current claim so that a worker that lost
 *     its lease cannot overwrite the outcome of a newer run
 * @param lockVersion incremented on every state change, used for optimistic locking
 */
public record StoredJob(
        JobId id,
        String jobType,
        @Nullable String name,
        @Nullable String payload,
        @Nullable String result,
        JobStatus status,
        String queue,
        int priority,
        int attemptCount,
        int maxAttempts,
        @Nullable String idempotencyKey,
        @Nullable String correlationId,
        Instant availableAt,
        @Nullable String leaseOwner,
        @Nullable Instant leaseUntil,
        @Nullable UUID executionToken,
        int lockVersion,
        @Nullable String lastError,
        Instant createdAt,
        Instant updatedAt,
        @Nullable Instant startedAt,
        @Nullable Instant completedAt,
        @Nullable Duration timeout) {
}
