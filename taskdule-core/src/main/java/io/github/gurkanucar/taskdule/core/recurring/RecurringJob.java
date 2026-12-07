package io.github.gurkanucar.taskdule.core.recurring;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Runs a bean method on a schedule. The method may take a {@code JobContext} and no payload.
 *
 * <pre>{@code
 * @RecurringJob(id = "daily-report", cron = "0 0 8 * * *", zone = "Europe/Istanbul")
 * public void generateDailyReport() { ... }
 * }</pre>
 *
 * <p>The method is also registered as a job type named after {@link #id()}, unless it has a
 * {@link io.github.gurkanucar.taskdule.core.job.Job} with its own name (which also
 * sets queue, attempts and timeout). Removing the annotation does not delete the stored
 * schedule; use {@link RecurringJobs#delete(String)}.
 */
@Documented
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface RecurringJob {

    /** Unique, stable id of the recurring job. */
    String id();

    /** Cron expression or macro; see {@link Schedule}. Exactly one of cron and every is set. */
    String cron() default "";

    /** Fixed interval such as {@code "5m"}. */
    String every() default "";

    /** Time zone of the cron expression. */
    String zone() default "UTC";

    MisfirePolicy misfirePolicy() default MisfirePolicy.FIRE_ONCE;

    OverlapPolicy overlapPolicy() default OverlapPolicy.SKIP;
}
