package io.github.gurkanucar.taskdule.loadtest;

/**
 * What a test job does.
 *
 * @param scenario written to the execution log, to check each scenario separately
 * @param sleepMs time the job takes
 * @param failMode NONE, RETRYABLE (fails {@code failTimes} attempts) or PERMANENT
 */
public record Work(String scenario, long sleepMs, String failMode, int failTimes) {

    public static Work ok(String scenario, long sleepMs) {
        return new Work(scenario, sleepMs, "NONE", 0);
    }
}
