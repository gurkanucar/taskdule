package io.github.gurkanucar.taskdule.core.job;

/**
 * Lifecycle states of a job.
 *
 * <pre>
 * SCHEDULED / PENDING / RETRYING  --claim-->  RUNNING
 * RUNNING  --success-->  SUCCEEDED
 * RUNNING  --retryable failure / lease expired-->  RETRYING
 * RUNNING  --permanent failure / attempts exhausted-->  FAILED
 * SCHEDULED / PENDING / RETRYING  --cancel-->  CANCELLED
 * FAILED / CANCELLED  --manual retry-->  PENDING
 * </pre>
 */
public enum JobStatus {

    /** Waiting for a run time in the future. */
    SCHEDULED,
    /** Ready to run. */
    PENDING,
    /** Claimed by a worker and running. */
    RUNNING,
    /** Failed, waiting for the next attempt. */
    RETRYING,
    /** Finished successfully. */
    SUCCEEDED,
    /** Failed permanently or ran out of attempts. */
    FAILED,
    /** Cancelled before it ran. */
    CANCELLED;

    /** Whether a worker may pick up a job in this state (once its run time has come). */
    public boolean isWaiting() {
        return this == SCHEDULED || this == PENDING || this == RETRYING;
    }

    /** Whether the job is finished and will not run again unless retried manually. */
    public boolean isTerminal() {
        return this == SUCCEEDED || this == FAILED || this == CANCELLED;
    }
}
