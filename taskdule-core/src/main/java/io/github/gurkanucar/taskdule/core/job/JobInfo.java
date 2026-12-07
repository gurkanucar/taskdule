package io.github.gurkanucar.taskdule.core.job;

import java.time.Duration;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * A read-only view of a job's current state.
 *
 * @param serializedPayload the payload as stored (for example JSON)
 * @param serializedResult the result as stored, once the job has succeeded
 * @param idempotencyKey the key given when the job was submitted
 * @param availableAt when the job may next run
 */
public record JobInfo(
        JobId id,
        String jobType,
        @Nullable String name,
        JobStatus status,
        String queue,
        int priority,
        int attemptCount,
        int maxAttempts,
        @Nullable String idempotencyKey,
        @Nullable String correlationId,
        @Nullable String serializedPayload,
        @Nullable String serializedResult,
        @Nullable String lastError,
        @Nullable String workerId,
        Instant availableAt,
        Instant createdAt,
        Instant updatedAt,
        @Nullable Instant startedAt,
        @Nullable Instant completedAt,
        @Nullable Duration timeout) {
}
