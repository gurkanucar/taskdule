package io.github.gurkanucar.taskdule.core.job;

import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Criteria for searching jobs; every set criterion must match.
 *
 * @param statuses statuses to include; empty means all
 */
public record JobFilter(
        Set<JobStatus> statuses,
        @Nullable String queue,
        @Nullable String jobType,
        @Nullable String correlationId) {

    public JobFilter {
        statuses = Set.copyOf(statuses);
    }

    public static JobFilter all() {
        return new JobFilter(Set.of(), null, null, null);
    }

    public static JobFilter withStatus(JobStatus... statuses) {
        return new JobFilter(Set.of(statuses), null, null, null);
    }
}
