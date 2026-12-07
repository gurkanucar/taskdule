package io.github.gurkanucar.taskdule.core.retry;

import io.github.gurkanucar.taskdule.core.job.JobContext;

/**
 * Decides whether and when a failed job runs again.
 */
@FunctionalInterface
public interface RetryPolicy {

    RetryDecision evaluate(JobContext context, Throwable failure);
}
