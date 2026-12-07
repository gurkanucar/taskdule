package io.github.gurkanucar.taskdule.core.worker;

import java.time.Duration;
import java.time.Instant;

/**
 * Periodic background work run by the {@link JobWorker} besides jobs, such as
 * creating recurring jobs or deleting old ones. Must be safe to run on many instances at once.
 */
public interface MaintenanceTask {

    String name();

    Duration interval();

    void run(Instant now);
}
