package io.github.gurkanucar.taskdule.core.job;

/** How one run of a job ended. */
public enum AttemptOutcome {
    SUCCEEDED,
    /** Failed; another attempt was scheduled. */
    RETRY_SCHEDULED,
    /** Postponed without using up an attempt. */
    DEFERRED,
    /** Failed permanently or used the last attempt. */
    FAILED,
    /** The worker stopped responding; the lease expired and the job was released. */
    LEASE_EXPIRED,
    /** The job was cancelled or taken over while running; its outcome was discarded. */
    ABANDONED
}
