package io.github.gurkanucar.taskdule.core.retry;

public enum RetryAction {
    /** Run again after a delay; uses up an attempt. */
    RETRY,
    /** Stop: the job becomes FAILED. */
    FAIL,
    /** Run again after a delay without using up an attempt (for example rate limited). */
    DEFER
}
