package io.github.gurkanucar.taskdule.core.job;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * One run of a job.
 *
 * @param attempt the attempt number, starting at 1
 * @param error failure description, or {@code null} on success
 */
public record JobAttempt(
        JobId jobId,
        int attempt,
        @Nullable String workerId,
        @Nullable Instant startedAt,
        Instant finishedAt,
        AttemptOutcome outcome,
        @Nullable String error) {
}
