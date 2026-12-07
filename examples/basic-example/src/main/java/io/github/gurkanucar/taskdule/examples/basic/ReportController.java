package io.github.gurkanucar.taskdule.examples.basic;

import io.github.gurkanucar.taskdule.core.client.Jobs;
import io.github.gurkanucar.taskdule.core.job.JobId;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ReportController {

    private final Jobs jobs;

    public ReportController(Jobs jobs) {
        this.jobs = jobs;
    }

    /** {@code curl -X POST 'localhost:8080/reports/usage?delaySeconds=10'} */
    @PostMapping("/reports/usage")
    public Map<String, JobId> usageReport(@RequestParam(defaultValue = "0") long delaySeconds) {
        // A method reference instead of the job name; runs on whichever instance is free.
        JobId id = jobs.schedule(ReportJobs::usageReport,
                Instant.now().plus(Duration.ofSeconds(delaySeconds)));
        return Map.of("jobId", id);
    }

    /** {@code curl -X POST 'localhost:8080/reports/export?format=csv'} */
    @PostMapping("/reports/export")
    public Map<String, JobId> export(@RequestParam(defaultValue = "csv") String format) {
        JobId id = jobs.enqueue(ReportJobs::export, format, LocalDate.now());
        return Map.of("jobId", id);
    }
}
