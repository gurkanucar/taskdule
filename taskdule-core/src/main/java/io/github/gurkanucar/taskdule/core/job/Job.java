package io.github.gurkanucar.taskdule.core.job;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares a job type, either on a {@link JobHandler} class or on a method of a bean.
 *
 * <p>On a method, the method becomes the job. It may take at most one payload parameter and
 * optionally a {@link JobContext}; its return value is stored as the result:
 *
 * <pre>{@code
 * @Job(name = "send-welcome-email", queue = "notifications", timeout = "30s")
 * public MailReceipt sendWelcomeEmail(WelcomeEmail payload, JobContext context) { ... }
 *
 * jobs.enqueue("send-welcome-email", new WelcomeEmail(userId));
 * }</pre>
 *
 * <p>The name is stored with every job, so keep it stable; without it, the class name (or
 * {@code ClassName#method}) is used and renaming the code would orphan stored jobs.
 */
@Documented
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
public @interface Job {

    /** Stable job type name. */
    String name() default "";

    /** Default queue for jobs of this type. Empty means the global default queue. */
    String queue() default "";

    /** Default maximum attempts, including the first run. 0 means the global default. */
    int maxAttempts() default 0;

    /** Default priority; higher runs first. */
    int priority() default 0;

    /**
     * Maximum run time of one attempt, such as {@code "30s"}, {@code "5m"}, {@code "2h"} or
     * ISO-8601 {@code "PT30S"}. Empty means the global default.
     */
    String timeout() default "";
}
