package io.github.gurkanucar.taskdule.core.recurring;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;

/** Runs every fixed interval, counted from the previous run. */
record IntervalSchedule(String expression, Duration interval) implements Schedule {

    @Override
    public Instant next(Instant after, ZoneId zone) {
        return after.plus(interval);
    }
}
