package io.github.gurkanucar.taskdule.core.storage;

import io.github.gurkanucar.taskdule.core.job.JobId;
import io.github.gurkanucar.taskdule.core.job.JobStatus;
import java.time.Duration;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * A job to insert.
 *
 * @param idempotencyKey storage key, already scoped to the job type
 * @param timeout maximum run time of one attempt, or {@code null} for none
 */
public record NewJob(
        JobId id,
        String jobType,
        @Nullable String name,
        @Nullable String payload,
        JobStatus status,
        String queue,
        int priority,
        int maxAttempts,
        @Nullable String idempotencyKey,
        @Nullable String correlationId,
        Instant availableAt,
        Instant createdAt,
        @Nullable Duration timeout) {
}
