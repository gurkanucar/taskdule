package io.github.gurkanucar.taskdule.core.client;

import java.time.Duration;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Values used when neither the request nor the handler's
 * {@link io.github.gurkanucar.taskdule.core.job.Job} sets them.
 *
 * @param timeout maximum run time of one attempt; {@code null} for no limit
 */
public record JobDefaults(String queue, int maxAttempts, @Nullable Duration timeout) {

    public JobDefaults {
        Objects.requireNonNull(queue, "queue");
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("maxAttempts must be at least 1");
        }
    }

    public static JobDefaults defaults() {
        return new JobDefaults("default", 5, null);
    }
}
