package io.github.gurkanucar.taskdule.core.retry;

import io.github.gurkanucar.taskdule.core.job.JobContext;
import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Default policy: exponential backoff with optional jitter.
 *
 * <ul>
 *   <li>{@link NonRetryableJobException} anywhere in the cause chain: fail.</li>
 *   <li>{@link DeferredJobException}: defer without counting the attempt.</li>
 *   <li>Attempts used up: fail.</li>
 *   <li>{@link RetryableJobException} with a delay: retry after that delay.</li>
 *   <li>Anything else: retry after {@code initialDelay * multiplier^(attempt - 1)}, capped at
 *   {@code maxDelay}. With jitter the delay is randomized between half and the full value so
 *   that many failing jobs do not retry at the same moment.</li>
 * </ul>
 */
public final class ExponentialBackoffRetryPolicy implements RetryPolicy {

    private final Duration initialDelay;
    private final Duration maxDelay;
    private final double multiplier;
    private final boolean jitter;

    public ExponentialBackoffRetryPolicy(Duration initialDelay, Duration maxDelay,
            double multiplier, boolean jitter) {
        if (initialDelay.isNegative() || maxDelay.compareTo(initialDelay) < 0) {
            throw new IllegalArgumentException("Require 0 <= initialDelay <= maxDelay");
        }
        if (multiplier < 1.0) {
            throw new IllegalArgumentException("multiplier must be at least 1");
        }
        this.initialDelay = initialDelay;
        this.maxDelay = maxDelay;
        this.multiplier = multiplier;
        this.jitter = jitter;
    }

    /** 30 seconds doubling up to 1 hour, with jitter. */
    public static ExponentialBackoffRetryPolicy defaults() {
        return new ExponentialBackoffRetryPolicy(Duration.ofSeconds(30), Duration.ofHours(1), 2.0,
                true);
    }

    @Override
    public RetryDecision evaluate(JobContext context, Throwable failure) {
        for (Throwable t = failure; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof NonRetryableJobException) {
                return RetryDecision.fail("Non-retryable: " + t.getMessage());
            }
            if (t instanceof DeferredJobException deferred) {
                return RetryDecision.defer(deferred.delay(), "Deferred: " + t.getMessage());
            }
        }
        if (context.attempt() >= context.maxAttempts()) {
            return RetryDecision.fail("Maximum attempts (" + context.maxAttempts() + ") reached");
        }
        for (Throwable t = failure; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof RetryableJobException retryable && retryable.retryAfter() != null) {
                return RetryDecision.retry(retryable.retryAfter(), "Retry requested by job");
            }
        }
        return RetryDecision.retry(backoff(context.attempt()), "Retrying after failure");
    }

    Duration backoff(int attempt) {
        double factor = Math.pow(multiplier, Math.max(0, attempt - 1));
        double millis = Math.min(initialDelay.toMillis() * factor, maxDelay.toMillis());
        long delay = (long) millis;
        if (jitter && delay > 1) {
            long half = delay / 2;
            delay = half + ThreadLocalRandom.current().nextLong(delay - half + 1);
        }
        return Duration.ofMillis(delay);
    }
}
