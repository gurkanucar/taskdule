package io.github.gurkanucar.taskdule.core.recurring;

import io.github.gurkanucar.taskdule.core.job.JobAction;
import io.github.gurkanucar.taskdule.core.job.JobId;
import io.github.gurkanucar.taskdule.core.job.JobOptions;
import io.github.gurkanucar.taskdule.core.storage.RecurringJobRecord;
import java.util.List;
import java.util.Optional;

/**
 * Registers and manages recurring jobs. Definitions are stored in the database, so every
 * instance shares them and each scheduled run creates exactly one job.
 */
public interface RecurringJobs {

    /**
     * Creates or updates a recurring job. Registering the same definition again (for example on
     * every application start) changes nothing; a changed schedule takes effect immediately.
     */
    void register(RecurringJobDefinition definition);

    /**
     * Defines a recurring job in code: its name, schedule and the code it runs. The name is also
     * its job type name.
     *
     * <pre>{@code
     * recurringJobs.register("cleanup", "@every 1h", context -> cleanupService.run());
     * recurringJobs.register("digest", "0 0 8 * * MON-FRI", context -> mailer.sendDigest());
     * }</pre>
     *
     * <p>The schedule is stored in the database; the code stays in memory. Call this on every
     * instance at startup, before the worker starts (for example in a constructor or
     * {@code @PostConstruct}), so that every worker can run it.
     *
     * @param schedule a cron expression (5 or 6 fields), a macro such as {@code @daily}, or
     *     {@code @every 15m}; evaluated in UTC
     */
    default void register(String name, String schedule, JobAction action) {
        register(RecurringJobDefinition.builder(name, name).schedule(schedule).build(),
                JobOptions.NONE, action);
    }

    /**
     * Like {@link #register(String, String, JobAction)} with full control: time zone and
     * policies from the definition, queue, timeout and attempts from {@code options}. The job
     * type is {@link RecurringJobDefinition#jobType()}.
     */
    void register(RecurringJobDefinition definition, JobOptions options, JobAction action);

    Optional<RecurringJobRecord> find(String name);

    List<RecurringJobRecord> list();

    /** Stops creating jobs until resumed. */
    boolean pause(String name);

    /** Resumes; missed runs are handled according to the misfire policy. */
    boolean resume(String name);

    /** Creates a job right away, outside the schedule. */
    Optional<JobId> trigger(String name);

    boolean delete(String name);
}
