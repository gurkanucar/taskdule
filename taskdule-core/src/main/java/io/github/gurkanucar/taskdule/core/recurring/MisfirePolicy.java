package io.github.gurkanucar.taskdule.core.recurring;

/**
 * What to do with runs that were missed, for example while every instance was down.
 */
public enum MisfirePolicy {
    /** Skip missed runs; a run is only created if it is at most a minute late. */
    SKIP,
    /** Create one job for all missed runs together. */
    FIRE_ONCE,
    /** Create a job for every missed run (at most 100 at a time). */
    CATCH_UP
}
