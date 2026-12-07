package io.github.gurkanucar.taskdule.core.worker;

import io.github.gurkanucar.taskdule.core.job.JobHandler;
import io.github.gurkanucar.taskdule.core.job.JobOptions;

/**
 * A handler with the job type it serves, the types used to deserialize payloads, and the
 * defaults declared for the type.
 */
public record RegisteredHandler(String jobType, Class<?> payloadType, Class<?> resultType,
        JobHandler<?, ?> handler, JobOptions options) {
}
