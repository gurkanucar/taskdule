package io.github.gurkanucar.taskdule.core.job;

import java.util.Objects;
import java.util.UUID;

/**
 * Unique identifier of a job.
 */
public record JobId(UUID value) {

    public JobId {
        Objects.requireNonNull(value, "value");
    }

    public static JobId random() {
        return new JobId(UUID.randomUUID());
    }

    /** @throws IllegalArgumentException if {@code value} is not a UUID */
    public static JobId parse(String value) {
        return new JobId(UUID.fromString(value));
    }

    /**
     * Same as {@link #parse(String)}. Its name lets frameworks convert text on their own: in
     * Spring MVC, {@code @PathVariable JobId id} works without any setup, and an invalid id is
     * answered with 400 Bad Request.
     */
    public static JobId valueOf(String value) {
        return parse(value);
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
