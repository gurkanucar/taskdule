package io.github.gurkanucar.taskdule.core.storage;

import io.github.gurkanucar.taskdule.core.job.JobAttempt;
import io.github.gurkanucar.taskdule.core.job.JobFilter;
import io.github.gurkanucar.taskdule.core.job.JobId;
import io.github.gurkanucar.taskdule.core.job.JobStatus;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Persistence for jobs. Every state change is a conditional update, so implementations stay
 * correct when many workers on many instances share the same store.
 *
 * <p>Methods that take an {@code executionToken} only apply while the job is still RUNNING under
 * that token, and return {@code false} otherwise (the lease was lost and the job recovered).
 */
public interface JobStore {

    /** @throws DuplicateJobException if the idempotency key is already used */
    void insert(NewJob job);

    Optional<JobId> findIdByIdempotencyKey(String idempotencyKey);

    Optional<StoredJob> find(JobId id);

    /**
     * Atomically moves up to {@code limit} waiting jobs whose time has come to RUNNING, assigning
     * them to the worker, and returns them. A job is never returned to two concurrent callers.
     */
    List<StoredJob> claim(ClaimRequest request);

    boolean renewLease(JobId id, UUID executionToken, Instant leaseUntil, Instant now);

    boolean markSucceeded(JobId id, UUID executionToken, @Nullable String result, Instant now);

    /**
     * Puts the job back to RETRYING until {@code availableAt}.
     *
     * @param countAttempt {@code false} to give back the attempt used by this run (deferral)
     */
    boolean markForRetry(JobId id, UUID executionToken, Instant availableAt, String error,
            boolean countAttempt, Instant now);

    boolean markFailed(JobId id, UUID executionToken, String error, Instant now);

    /**
     * Releases RUNNING jobs whose lease expired before {@code now} (their worker died or hung):
     * back to RETRYING, or FAILED when no attempts remain. Records a LEASE_EXPIRED attempt.
     *
     * @return the number of jobs recovered
     */
    int recoverExpiredLeases(Instant now);

    /** Manual retry: FAILED or CANCELLED back to PENDING with a fresh attempt count. */
    boolean requeue(JobId id, Instant now);

    /** Cancels a job that has not started yet. */
    boolean cancel(JobId id, Instant now);

    /** Deletes a job that is not running, with its attempts. */
    boolean delete(JobId id);

    /** Stores the history entry of one run. */
    void recordAttempt(JobAttempt attempt);

    /** The runs of a job, oldest first. */
    List<JobAttempt> findAttempts(JobId id);

    /**
     * Jobs matching the filter, newest first ({@code createdAt}, then {@code id}, descending).
     * For the next page pass the last job's {@code createdAt} and {@code id}.
     */
    List<StoredJob> search(JobFilter filter, @Nullable Instant createdBefore,
            @Nullable JobId idBefore, int limit);

    /** Number of jobs per status; statuses without jobs may be missing. */
    Map<JobStatus, Long> countByStatus();

    /**
     * Deletes up to {@code limit} jobs in a finished {@code status} that completed before
     * {@code completedBefore}, with their attempts.
     *
     * @return the number of jobs deleted
     */
    int deleteFinished(JobStatus status, Instant completedBefore, int limit);
}
