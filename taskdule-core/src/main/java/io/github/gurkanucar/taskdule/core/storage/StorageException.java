package io.github.gurkanucar.taskdule.core.storage;

import io.github.gurkanucar.taskdule.core.TaskduleException;

public class StorageException extends TaskduleException {

    public StorageException(String message, Throwable cause) {
        super(message, cause);
    }
}
