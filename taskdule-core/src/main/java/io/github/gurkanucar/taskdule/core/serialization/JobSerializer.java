package io.github.gurkanucar.taskdule.core.serialization;

import java.lang.reflect.Type;
import org.jspecify.annotations.Nullable;

/**
 * Converts job payloads and results to and from the text stored in the database.
 * Implementations must be thread-safe.
 */
public interface JobSerializer {

    /** Returns {@code null} for a {@code null} value. */
    @Nullable String serialize(@Nullable Object value);

    /** Returns {@code null} for {@code null} data. */
    <T> @Nullable T deserialize(@Nullable String data, Class<T> type);

    /**
     * Reads the arguments of a job method with several parameters: {@code data} is the array
     * {@code serialize(List)} wrote, converted element by element to {@code types}. Returns
     * {@code null} for {@code null} data.
     */
    default @Nullable Object @Nullable [] deserializeArguments(@Nullable String data,
            Type[] types) {
        throw new UnsupportedOperationException(getClass().getName()
                + " does not support job methods with several parameters");
    }
}
