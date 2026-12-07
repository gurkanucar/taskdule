package io.github.gurkanucar.taskdule.core.storage;

import java.time.Instant;
import java.util.Set;

/**
 * @param queues queues to take jobs from; empty means all queues
 * @param excludedQueues queues to skip (used when {@code queues} is empty)
 * @param limit maximum number of jobs to claim
 * @param now current time; jobs with {@code availableAt <= now} are eligible
 * @param leaseUntil lease expiry to set on claimed jobs
 */
public record ClaimRequest(String workerId, Set<String> queues, Set<String> excludedQueues,
        int limit, Instant now, Instant leaseUntil) {

    public ClaimRequest {
        queues = Set.copyOf(queues);
        excludedQueues = Set.copyOf(excludedQueues);
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be at least 1");
        }
    }

    public ClaimRequest(String workerId, Set<String> queues, int limit, Instant now,
            Instant leaseUntil) {
        this(workerId, queues, Set.of(), limit, now, leaseUntil);
    }
}
