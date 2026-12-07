package io.github.gurkanucar.taskdule.core.worker;

import io.github.gurkanucar.taskdule.core.TaskduleException;
import java.time.Duration;

/**
 * Recorded as the failure of an attempt that ran longer than its timeout. Retried like any
 * other failure while attempts remain.
 */
public class JobTimeoutException extends TaskduleException {

    public JobTimeoutException(Duration timeout, Throwable cause) {
        super("Job exceeded its timeout of " + timeout, cause);
    }
}
