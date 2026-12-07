package io.github.gurkanucar.taskdule.core.job;

import org.jspecify.annotations.Nullable;

/**
 * Information about the job run in progress, passed to {@link JobHandler#execute}.
 */
public interface JobContext {

    JobId jobId();

    String jobType();

    @Nullable String jobName();

    String queue();

    /** The current attempt, starting at 1. */
    int attempt();

    int maxAttempts();

    @Nullable String correlationId();

    /**
     * Whether the worker has lost this job (its lease could not be renewed, so another worker may
     * take it over) or is shutting down. Long-running handlers should check this and stop early.
     */
    boolean isCancellationRequested();

    default boolean isLastAttempt() {
        return attempt() >= maxAttempts();
    }
}
