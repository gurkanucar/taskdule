package io.github.gurkanucar.taskdule.core.retry;

import java.time.Duration;
import java.util.Objects;

/**
 * What to do after a job run fails.
 */
public record RetryDecision(RetryAction action, Duration delay, String reason) {

    public RetryDecision {
        Objects.requireNonNull(action, "action");
        Objects.requireNonNull(delay, "delay");
        Objects.requireNonNull(reason, "reason");
        if (delay.isNegative()) {
            throw new IllegalArgumentException("delay must not be negative");
        }
    }

    public static RetryDecision retry(Duration delay, String reason) {
        return new RetryDecision(RetryAction.RETRY, delay, reason);
    }

    public static RetryDecision defer(Duration delay, String reason) {
        return new RetryDecision(RetryAction.DEFER, delay, reason);
    }

    public static RetryDecision fail(String reason) {
        return new RetryDecision(RetryAction.FAIL, Duration.ZERO, reason);
    }
}
