package io.github.gurkanucar.taskdule.core.client;

import io.github.gurkanucar.taskdule.core.job.JobAttempt;
import io.github.gurkanucar.taskdule.core.job.JobFilter;
import io.github.gurkanucar.taskdule.core.job.JobHandler;
import io.github.gurkanucar.taskdule.core.job.JobId;
import io.github.gurkanucar.taskdule.core.job.JobPage;
import io.github.gurkanucar.taskdule.core.job.JobRequest;
import io.github.gurkanucar.taskdule.core.job.JobInfo;
import io.github.gurkanucar.taskdule.core.job.JobMethod;
import io.github.gurkanucar.taskdule.core.job.JobStatus;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The entry point: creates jobs, reads their state and acts on them.
 *
 * <p>With a transaction-aware connection provider (the default in Spring Boot), jobs created
 * inside a transaction are stored in that transaction: they only exist if it commits.
 */
public interface Jobs {

    /** Creates a job that runs as soon as a worker is free. */
    default <P> JobId enqueue(Class<? extends JobHandler<P, ?>> handlerType, @Nullable P payload) {
        return submit(JobRequest.builder(handlerType, payload).build());
    }

    /** Creates a job that runs no earlier than {@code runAt}. */
    default <P> JobId schedule(Class<? extends JobHandler<P, ?>> handlerType, @Nullable P payload,
            Instant runAt) {
        return submit(JobRequest.builder(handlerType, payload).runAt(runAt).build());
    }

    /** Creates a job of a type registered by name, such as a {@code @Job} method. */
    default JobId enqueue(String jobType, @Nullable Object payload) {
        return submit(JobRequest.builder(jobType, payload).build());
    }

    /** Creates a job of a type registered by name that runs no earlier than {@code runAt}. */
    default JobId schedule(String jobType, @Nullable Object payload, Instant runAt) {
        return submit(JobRequest.builder(jobType, payload).runAt(runAt).build());
    }

    // Method references to @Job methods, for example jobs.enqueue(EmailJobs::send, payload).
    // Use JobRequest.builder(EmailJobs::send, payload) with submit(...) for more settings.

    default <T> JobId enqueue(JobMethod.NoArgs<T> method) {
        return submit(JobRequest.builder(method).build());
    }

    default <T> JobId enqueue(JobMethod.WithContext<T> method) {
        return submit(JobRequest.builder(method).build());
    }

    default <T, P> JobId enqueue(JobMethod.WithPayload<T, P> method, @Nullable P payload) {
        return submit(JobRequest.builder(method, payload).build());
    }

    default <T, P> JobId enqueue(JobMethod.WithPayloadAndContext<T, P> method,
            @Nullable P payload) {
        return submit(JobRequest.builder(method, payload).build());
    }

    default <T> JobId schedule(JobMethod.NoArgs<T> method, Instant runAt) {
        return submit(JobRequest.builder(method).runAt(runAt).build());
    }

    default <T> JobId schedule(JobMethod.WithContext<T> method, Instant runAt) {
        return submit(JobRequest.builder(method).runAt(runAt).build());
    }

    default <T, P> JobId schedule(JobMethod.WithPayload<T, P> method, @Nullable P payload,
            Instant runAt) {
        return submit(JobRequest.builder(method, payload).runAt(runAt).build());
    }

    default <T, P> JobId schedule(JobMethod.WithPayloadAndContext<T, P> method,
            @Nullable P payload, Instant runAt) {
        return submit(JobRequest.builder(method, payload).runAt(runAt).build());
    }

    default <T, A, B> JobId enqueue(JobMethod.WithTwoArgs<T, A, B> method, @Nullable A a,
            @Nullable B b) {
        return submit(JobRequest.builder(method, a, b).build());
    }

    default <T, A, B> JobId enqueue(JobMethod.WithTwoArgsAndContext<T, A, B> method,
            @Nullable A a, @Nullable B b) {
        return submit(JobRequest.builder(method, a, b).build());
    }

    default <T, A, B, C> JobId enqueue(JobMethod.WithThreeArgs<T, A, B, C> method,
            @Nullable A a, @Nullable B b, @Nullable C c) {
        return submit(JobRequest.builder(method, a, b, c).build());
    }

    default <T, A, B, C> JobId enqueue(JobMethod.WithThreeArgsAndContext<T, A, B, C> method,
            @Nullable A a, @Nullable B b, @Nullable C c) {
        return submit(JobRequest.builder(method, a, b, c).build());
    }

    default <T, A, B> JobId schedule(JobMethod.WithTwoArgs<T, A, B> method, @Nullable A a,
            @Nullable B b, Instant runAt) {
        return submit(JobRequest.builder(method, a, b).runAt(runAt).build());
    }

    default <T, A, B> JobId schedule(JobMethod.WithTwoArgsAndContext<T, A, B> method,
            @Nullable A a, @Nullable B b, Instant runAt) {
        return submit(JobRequest.builder(method, a, b).runAt(runAt).build());
    }

    default <T, A, B, C> JobId schedule(JobMethod.WithThreeArgs<T, A, B, C> method,
            @Nullable A a, @Nullable B b, @Nullable C c, Instant runAt) {
        return submit(JobRequest.builder(method, a, b, c).runAt(runAt).build());
    }

    default <T, A, B, C> JobId schedule(JobMethod.WithThreeArgsAndContext<T, A, B, C> method,
            @Nullable A a, @Nullable B b, @Nullable C c, Instant runAt) {
        return submit(JobRequest.builder(method, a, b, c).runAt(runAt).build());
    }

    /**
     * Creates a job with full control over its settings. If the request has an idempotency key
     * that is already used for this job type, no job is created and the existing id is returned.
     */
    JobId submit(JobRequest<?> request);

    Optional<JobInfo> get(JobId id);

    /** The result of a SUCCEEDED job; empty if it has not succeeded or returned nothing. */
    <R> Optional<R> getResult(JobId id, Class<R> resultType);

    /** The runs of a job, oldest first. */
    List<JobAttempt> getAttempts(JobId id);

    /**
     * Searches jobs, newest first.
     *
     * @param cursor {@link JobPage#nextCursor()} of the previous page, or {@code null}
     * @param limit page size, 1 to 500
     */
    JobPage search(JobFilter filter, @Nullable String cursor, int limit);

    /** Number of jobs per status, including statuses with none. */
    Map<JobStatus, Long> countByStatus();

    // The actions below return false if the job does not exist or its state does not allow it.

    /** Runs a FAILED or CANCELLED job again now, with a fresh attempt count. */
    boolean retry(JobId id);

    /**
     * Cancels a job. A waiting job never runs. A running job is marked CANCELLED at once; its
     * worker notices at the next heartbeat and interrupts it. Work the handler already did is
     * not undone, and a handler that ignores interrupts may still finish, but its outcome is
     * discarded.
     */
    boolean cancel(JobId id);

    /** Deletes a job that is not running, with its attempt history. */
    boolean delete(JobId id);
}
