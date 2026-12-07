package io.github.gurkanucar.taskdule.core.worker;

import io.github.gurkanucar.taskdule.core.job.JobContext;
import io.github.gurkanucar.taskdule.core.job.JobId;
import io.github.gurkanucar.taskdule.core.storage.StoredJob;
import org.jspecify.annotations.Nullable;

final class DefaultJobContext implements JobContext {

    private final StoredJob job;
    private volatile boolean cancellationRequested;
    private volatile boolean timedOut;

    DefaultJobContext(StoredJob job) {
        this.job = job;
    }

    void requestCancellation() {
        cancellationRequested = true;
    }

    void markTimedOut() {
        timedOut = true;
    }

    boolean isTimedOut() {
        return timedOut;
    }

    @Override
    public JobId jobId() {
        return job.id();
    }

    @Override
    public String jobType() {
        return job.jobType();
    }

    @Override
    public @Nullable String jobName() {
        return job.name();
    }

    @Override
    public String queue() {
        return job.queue();
    }

    @Override
    public int attempt() {
        return job.attemptCount();
    }

    @Override
    public int maxAttempts() {
        return job.maxAttempts();
    }

    @Override
    public @Nullable String correlationId() {
        return job.correlationId();
    }

    @Override
    public boolean isCancellationRequested() {
        return cancellationRequested || timedOut || Thread.currentThread().isInterrupted();
    }
}
