package io.github.gurkanucar.taskdule.core.job;

import org.jspecify.annotations.Nullable;

/**
 * The code that runs a job. A handler receives the job's payload and may return a result,
 * which is stored with the job.
 *
 * <p>Jobs run <em>at least once</em>: a job may run again after a crash or lost lease, so
 * handlers should be idempotent or tolerate repeated side effects.
 *
 * <p>Throw {@link io.github.gurkanucar.taskdule.core.retry.NonRetryableJobException} for
 * permanent failures, {@link io.github.gurkanucar.taskdule.core.retry.DeferredJobException} to
 * postpone without using up an attempt; any other exception is retried.
 *
 * @param <P> payload type, serialized when the job is created
 * @param <R> result type ({@link Void} if there is none)
 */
@FunctionalInterface
public interface JobHandler<P, R> {

    @Nullable R execute(P payload, JobContext context) throws Exception;
}
