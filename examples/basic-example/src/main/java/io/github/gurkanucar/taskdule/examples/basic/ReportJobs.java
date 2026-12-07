package io.github.gurkanucar.taskdule.examples.basic;

import io.github.gurkanucar.taskdule.core.job.JobContext;
import io.github.gurkanucar.taskdule.core.job.Job;
import io.github.gurkanucar.taskdule.core.recurring.RecurringJob;
import io.github.gurkanucar.taskdule.core.recurring.RecurringJobs;
import java.time.LocalDate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class ReportJobs {

    private static final Logger log = LoggerFactory.getLogger(ReportJobs.class);

    public ReportJobs(RecurringJobs recurringJobs) {
        // A recurring job defined in code: the schedule goes to the database, the lambda stays
        // in memory on every instance.
        recurringJobs.register("heartbeat", "@every 1m",
                context -> log.info("Still alive ({})", context.jobId()));
    }

    /** Several arguments, created with {@code jobs.enqueue(ReportJobs::export, "csv", day)}. */
    @Job(name = "export-report", queue = "reports")
    public void export(String format, LocalDate day) {
        log.info("Exporting the {} report for {}", format, day);
    }

    /** Every 30 seconds, once across all instances. */
    @RecurringJob(id = "usage-report", every = "30s")
    @Job(name = "usage-report", queue = "reports", timeout = "5m")
    public void usageReport(JobContext context) throws InterruptedException {
        log.info("Building usage report (attempt {})", context.attempt());
        Thread.sleep(2_000);
    }

    /** Weekdays at 08:00 Istanbul time. */
    @RecurringJob(id = "daily-digest", cron = "0 0 8 * * MON-FRI", zone = "Europe/Istanbul")
    public void dailyDigest() {
        log.info("Sending the daily digest");
    }
}
