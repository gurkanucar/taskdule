package io.github.gurkanucar.taskdule.core;

/**
 * Base class for all exceptions thrown by Taskdule.
 */
public class TaskduleException extends RuntimeException {

    public TaskduleException(String message) {
        super(message);
    }

    public TaskduleException(String message, Throwable cause) {
        super(message, cause);
    }
}
