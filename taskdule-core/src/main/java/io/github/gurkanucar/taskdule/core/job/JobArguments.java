package io.github.gurkanucar.taskdule.core.job;

import io.github.gurkanucar.taskdule.core.serialization.JobSerializer;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The arguments of a job method with several parameters, such as
 * {@code send(String email, String name)}. Stored as a JSON array; a worker converts each element
 * to the declared type of its parameter.
 *
 * <p>Usually created for you by {@code jobs.enqueue(EmailJobs::send, email, name)}. To create such
 * a job by name: {@code jobs.enqueue("send-email", JobArguments.of(email, name))}.
 */
public record JobArguments(List<@Nullable Object> values) {

    public JobArguments {
        values = Collections.unmodifiableList(Arrays.asList(values.toArray()));
    }

    public static JobArguments of(@Nullable Object... values) {
        return new JobArguments(Arrays.asList(values));
    }

    /** Serializes a payload, writing {@link JobArguments} as a plain array. */
    public static @Nullable String serialize(JobSerializer serializer, @Nullable Object payload) {
        return payload instanceof JobArguments arguments
                ? serializer.serialize(arguments.values())
                : serializer.serialize(payload);
    }
}
