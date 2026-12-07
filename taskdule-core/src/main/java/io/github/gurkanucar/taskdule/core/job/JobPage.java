package io.github.gurkanucar.taskdule.core.job;

import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * One page of search results, newest first. Pass {@link #nextCursor()} to get the next page;
 * it is {@code null} on the last page. Payloads and results are not included; use
 * {@code Jobs.get} for those.
 */
public record JobPage(List<JobInfo> jobs, @Nullable String nextCursor) {

    public JobPage {
        jobs = List.copyOf(jobs);
    }
}
