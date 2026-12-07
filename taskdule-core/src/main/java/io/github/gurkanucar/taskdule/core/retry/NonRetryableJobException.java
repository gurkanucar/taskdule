package io.github.gurkanucar.taskdule.core.retry;

import io.github.gurkanucar.taskdule.core.TaskduleException;

/**
 * A permanent failure (invalid payload, rejected request...). The job fails without retrying.
 */
public class NonRetryableJobException extends TaskduleException {

    public NonRetryableJobException(String message) {
        super(message);
    }

    public NonRetryableJobException(String message, Throwable cause) {
        super(message, cause);
    }
}
