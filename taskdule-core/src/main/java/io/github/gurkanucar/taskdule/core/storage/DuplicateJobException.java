package io.github.gurkanucar.taskdule.core.storage;

import io.github.gurkanucar.taskdule.core.TaskduleException;

/**
 * A job with the same idempotency key already exists.
 */
public class DuplicateJobException extends TaskduleException {

    public DuplicateJobException(String message, Throwable cause) {
        super(message, cause);
    }
}
