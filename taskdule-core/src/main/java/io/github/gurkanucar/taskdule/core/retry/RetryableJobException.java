package io.github.gurkanucar.taskdule.core.retry;

import io.github.gurkanucar.taskdule.core.TaskduleException;
import java.time.Duration;
import org.jspecify.annotations.Nullable;

/**
 * A temporary failure. The job is retried while attempts remain, after {@link #retryAfter()} if
 * given, otherwise after the policy's backoff delay. Any other exception is retried the same way;
 * this one only exists to pass an explicit delay or to make the intent clear.
 */
public class RetryableJobException extends TaskduleException {

    private final @Nullable Duration retryAfter;

    public RetryableJobException(String message) {
        this(message, null, null);
    }

    public RetryableJobException(String message, @Nullable Duration retryAfter) {
        this(message, retryAfter, null);
    }

    public RetryableJobException(String message, @Nullable Duration retryAfter,
            @Nullable Throwable cause) {
        super(message, cause);
        this.retryAfter = retryAfter;
    }

    public @Nullable Duration retryAfter() {
        return retryAfter;
    }
}
