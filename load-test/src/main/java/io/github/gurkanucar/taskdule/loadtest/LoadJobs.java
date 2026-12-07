package io.github.gurkanucar.taskdule.loadtest;

import io.github.gurkanucar.taskdule.core.client.Jobs;
import io.github.gurkanucar.taskdule.core.job.Job;
import io.github.gurkanucar.taskdule.core.job.JobContext;
import io.github.gurkanucar.taskdule.core.job.JobOptions;
import io.github.gurkanucar.taskdule.core.job.JobRequest;
import io.github.gurkanucar.taskdule.core.recurring.RecurringJob;
import io.github.gurkanucar.taskdule.core.recurring.RecurringJobDefinition;
import io.github.gurkanucar.taskdule.core.recurring.RecurringJobs;
import io.github.gurkanucar.taskdule.core.retry.NonRetryableJobException;
import io.github.gurkanucar.taskdule.core.retry.RetryableJobException;
import org.springframework.stereotype.Component;

/** The jobs of the load test. Registered on every instance, run by the workers. */
@Component
public class LoadJobs {

    private final ExecLog execLog;
    private final Jobs jobs;

    public LoadJobs(ExecLog execLog, Jobs jobs, RecurringJobs recurringJobs) {
        this.execLog = execLog;
        this.jobs = jobs;
        // Defined in code (lambda), on every instance at startup.
        recurringJobs.register(RecurringJobDefinition.builder("lt-code-tick", "lt-code-tick")
                        .every(java.time.Duration.ofSeconds(2)).build(),
                new JobOptions("ticks", null, 10, null),
                context -> execLog.record(context, "code-tick", System.currentTimeMillis()));
    }

    @Job(name = "lt-work")
    public void work(Work work, JobContext context) throws InterruptedException {
        long started = System.currentTimeMillis();
        run(work, context);
        execLog.record(context, work.scenario(), started);
    }

    /** At most 2 at a time per instance (taskdule.worker.queue-concurrency.limited=2). */
    @Job(name = "lt-limited", queue = "limited")
    public void limited(Work work, JobContext context) throws InterruptedException {
        long started = System.currentTimeMillis();
        run(work, context);
        execLog.record(context, work.scenario(), started);
    }

    /** Creates the same keyed child jobs as every other fan-out job: they race on the keys. */
    @Job(name = "lt-fanout", maxAttempts = 3)
    public void fanout(int children, JobContext context) {
        long started = System.currentTimeMillis();
        for (int i = 0; i < children; i++) {
            jobs.submit(JobRequest.builder(LoadJobs::work, Work.ok("fanout-child", 0))
                    .idempotencyKey("child-" + i)
                    .correlationId("fanout-child")
                    .build());
        }
        execLog.record(context, "fanout", started);
    }

    @RecurringJob(id = "lt-tick", every = "1s")
    @Job(name = "lt-tick", queue = "ticks", priority = 10)
    public void tick(JobContext context) {
        execLog.record(context, "tick", System.currentTimeMillis());
    }

    private static void run(Work work, JobContext context) throws InterruptedException {
        if (work.sleepMs() > 0) {
            Thread.sleep(work.sleepMs());
        }
        switch (work.failMode()) {
            case "RETRYABLE" -> {
                if (context.attempt() <= work.failTimes()) {
                    throw new RetryableJobException("planned failure " + context.attempt());
                }
            }
            case "PERMANENT" -> throw new NonRetryableJobException("planned permanent failure");
            default -> { }
        }
    }
}
