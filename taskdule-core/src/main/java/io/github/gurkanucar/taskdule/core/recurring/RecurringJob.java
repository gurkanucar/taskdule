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
 * @RecurringJob(name = "daily-report", cron = "0 0 8 * * *", zone = "Europe/Istanbul",
 *         queue = "reports", timeout = "10m")
 * public void generateDailyReport() { ... }
 * }</pre>
 *
 * <p>The method is also registered as a job type with the same {@link #name()}, so
 * {@code jobs.enqueue("daily-report")} runs it outside the schedule. This annotation holds the
 * job settings as well; a recurring method must not also carry
 * {@link io.github.gurkanucar.taskdule.core.job.Job}. Removing the annotation does not delete
 * the stored schedule; use {@link RecurringJobs#delete(String)}.
 */
@Documented
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface RecurringJob {

    /**
     * Unique, stable name of the recurring job, also its job type name. It is stored, so keep
     * it when renaming the method.
     */
    String name();

    /** Cron expression or macro; see {@link Schedule}. Exactly one of cron and every is set. */
    String cron() default "";

    /** Fixed interval such as {@code "5m"}. */
    String every() default "";

    /** Time zone of the cron expression. */
    String zone() default "UTC";

    MisfirePolicy misfirePolicy() default MisfirePolicy.FIRE_ONCE;

    OverlapPolicy overlapPolicy() default OverlapPolicy.SKIP;
    /** Queue of the jobs it creates. Empty means the global default queue. */
    String queue() default "";
    /** Maximum attempts of each run, including the first. 0 means the global default. */
    int maxAttempts() default 0;
    /** Priority of the jobs it creates; higher runs first. */
    int priority() default 0;
    /**
     * Maximum run time of one attempt, such as {@code "30s"}, {@code "5m"} or ISO-8601
     * {@code "PT30S"}. Empty means the global default.
     */
    String timeout() default "";
}
