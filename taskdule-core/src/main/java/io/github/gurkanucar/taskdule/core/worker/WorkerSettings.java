package io.github.gurkanucar.taskdule.core.worker;

import java.net.InetAddress;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Worker configuration.
 *
 * @param workerId unique name of this worker, stored as the lease owner
 * @param queues queues to process; empty means all
 * @param concurrency maximum jobs running at the same time on this worker
 * @param queueConcurrency lower limits for some queues, so that for example slow reports cannot
 *     take every slot; queues not listed share the remaining {@code concurrency}
 * @param pollInterval how often to look for jobs when idle
 * @param leaseDuration how long a claimed job stays reserved without a heartbeat; another worker
 *     takes the job over after that. Keep it well above {@code heartbeatInterval} and above the
 *     possible clock difference between machines.
 * @param heartbeatInterval how often leases of running jobs are renewed
 * @param recoveryInterval how often expired leases are looked for
 * @param shutdownTimeout how long to wait for running jobs on shutdown
 */
public record WorkerSettings(
        String workerId,
        Set<String> queues,
        int concurrency,
        Map<String, Integer> queueConcurrency,
        Duration pollInterval,
        Duration leaseDuration,
        Duration heartbeatInterval,
        Duration recoveryInterval,
        Duration shutdownTimeout) {

    public WorkerSettings {
        Objects.requireNonNull(workerId, "workerId");
        queues = Set.copyOf(queues);
        if (concurrency < 1) {
            throw new IllegalArgumentException("concurrency must be at least 1");
        }
        queueConcurrency = Map.copyOf(queueConcurrency);
        queueConcurrency.forEach((queue, limit) -> {
            if (limit < 1 || limit > concurrency) {
                throw new IllegalArgumentException("Concurrency of queue '" + queue
                        + "' must be between 1 and " + concurrency);
            }
        });
        requirePositive("pollInterval", pollInterval);
        requirePositive("heartbeatInterval", heartbeatInterval);
        requirePositive("recoveryInterval", recoveryInterval);
        Objects.requireNonNull(shutdownTimeout, "shutdownTimeout");
        if (leaseDuration.compareTo(heartbeatInterval.multipliedBy(2)) < 0) {
            throw new IllegalArgumentException(
                    "leaseDuration must be at least twice heartbeatInterval");
        }
    }

    public static WorkerSettings defaults() {
        return new WorkerSettings(defaultWorkerId(), Set.of(), 8, Map.of(), Duration.ofSeconds(2),
                Duration.ofSeconds(60), Duration.ofSeconds(15), Duration.ofSeconds(30),
                Duration.ofSeconds(30));
    }

    /** {@code host:pid:random}, unique per process. */
    public static String defaultWorkerId() {
        String host;
        try {
            host = InetAddress.getLocalHost().getHostName();
        } catch (Exception e) {
            host = "unknown";
        }
        long pid = ProcessHandle.current().pid();
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String id = host + ":" + pid + ":" + suffix;
        return id.length() <= 255 ? id : id.substring(id.length() - 255);
    }

    private static void requirePositive(String name, Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }
}
