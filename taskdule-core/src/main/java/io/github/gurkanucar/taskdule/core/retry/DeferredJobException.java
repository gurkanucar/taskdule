package io.github.gurkanucar.taskdule.core.retry;

import io.github.gurkanucar.taskdule.core.TaskduleException;
import java.time.Duration;
import java.util.Objects;

/**
 * The job cannot run right now (for example a downstream rate limit). It runs again after
 * {@link #delay()} and the attempt is not counted.
 */
public class DeferredJobException extends TaskduleException {

    private final Duration delay;

    public DeferredJobException(Duration delay, String message) {
        super(message);
        this.delay = Objects.requireNonNull(delay, "delay");
    }

    public Duration delay() {
        return delay;
    }
}
