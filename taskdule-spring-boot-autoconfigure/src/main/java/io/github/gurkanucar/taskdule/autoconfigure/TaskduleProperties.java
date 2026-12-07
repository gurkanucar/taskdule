package io.github.gurkanucar.taskdule.autoconfigure;

import java.time.Duration;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Settings under the {@code taskdule.*} prefix.
 *
 * @param enabled whether Taskdule auto-configuration is active
 */
@ConfigurationProperties("taskdule")
public record TaskduleProperties(
        @DefaultValue("true") boolean enabled,
        @DefaultValue Jdbc jdbc,
        @DefaultValue Jobs jobs,
        @DefaultValue Worker worker,
        @DefaultValue Lease lease,
        @DefaultValue Retry retry,
        @DefaultValue Recurring recurring,
        @DefaultValue Retention retention) {

    /**
     * @param tablePrefix prefix of the Taskdule table names
     * @param initializeSchema create the tables at startup if they do not exist
     */
    public record Jdbc(
            @DefaultValue("taskdule_") String tablePrefix,
            @DefaultValue("true") boolean initializeSchema) {
    }

    /**
     * Defaults for new jobs, used when neither the request nor {@code @Job} sets them.
     *
     * @param defaultQueue queue for jobs that do not name one
     * @param maxAttempts maximum attempts, including the first run
     * @param timeout maximum run time of one attempt; no limit when not set
     */
    public record Jobs(
            @DefaultValue("default") String defaultQueue,
            @DefaultValue("5") int maxAttempts,
            @Nullable Duration timeout) {
    }

    /**
     * @param enabled run jobs in this application; disable for a producer-only instance
     * @param workerId unique id of this worker; generated from host and process when not set
     * @param queues queues to process; empty means all queues
     * @param concurrency maximum jobs running at the same time in this instance
     * @param queueConcurrency lower limits for some queues within {@code concurrency}, for
     *     example {@code reports: 2}
     * @param pollInterval how often to look for new jobs
     * @param shutdownTimeout how long to wait for running jobs on shutdown
     */
    public record Worker(
            @DefaultValue("true") boolean enabled,
            @Nullable String workerId,
            @DefaultValue Set<String> queues,
            @DefaultValue("8") int concurrency,
            @DefaultValue Map<String, Integer> queueConcurrency,
            @DefaultValue("2s") Duration pollInterval,
            @DefaultValue("30s") Duration shutdownTimeout) {
    }

    /**
     * @param duration how long a running job stays reserved without a heartbeat before another
     *     instance may take it over
     * @param heartbeatInterval how often running jobs renew their lease
     * @param recoveryInterval how often expired leases are released
     */
    public record Lease(
            @DefaultValue("60s") Duration duration,
            @DefaultValue("15s") Duration heartbeatInterval,
            @DefaultValue("30s") Duration recoveryInterval) {
    }

    /**
     * @param enabled create the jobs of recurring jobs in this instance (needs the worker)
     * @param pollInterval how often to look for due recurring jobs
     */
    public record Recurring(
            @DefaultValue("true") boolean enabled,
            @DefaultValue("5s") Duration pollInterval) {
    }

    /**
     * How long finished jobs are kept; {@code 0} keeps them forever.
     *
     * @param cleanupInterval how often old jobs are deleted
     */
    public record Retention(
            @DefaultValue("7d") Duration succeeded,
            @DefaultValue("30d") Duration failed,
            @DefaultValue("7d") Duration cancelled,
            @DefaultValue("1h") Duration cleanupInterval) {
    }

    /**
     * Exponential backoff between attempts.
     *
     * @param initialDelay delay before the second attempt
     * @param maxDelay upper bound of the delay
     * @param multiplier growth factor per attempt
     * @param jitter randomize delays so failing jobs do not retry in lockstep
     */
    public record Retry(
            @DefaultValue("30s") Duration initialDelay,
            @DefaultValue("1h") Duration maxDelay,
            @DefaultValue("2.0") double multiplier,
            @DefaultValue("true") boolean jitter) {
    }
}
