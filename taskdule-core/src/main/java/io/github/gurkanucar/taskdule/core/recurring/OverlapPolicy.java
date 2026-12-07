package io.github.gurkanucar.taskdule.core.recurring;

/**
 * What to do when a run is due while the job created for the previous run has not finished.
 */
public enum OverlapPolicy {
    /** Skip this run. */
    SKIP,
    /** Wait, and create the job once the previous one has finished. */
    QUEUE,
    /** Create the job anyway; runs may overlap. */
    ALLOW
}
