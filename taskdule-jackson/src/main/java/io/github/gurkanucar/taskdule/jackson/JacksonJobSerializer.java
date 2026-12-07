package io.github.gurkanucar.taskdule.jackson;

import io.github.gurkanucar.taskdule.core.serialization.JobSerializationException;
import io.github.gurkanucar.taskdule.core.serialization.JobSerializer;
import java.lang.reflect.Type;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Stores payloads and results as JSON with Jackson 3.
 *
 * <p>The default mapper ignores unknown properties, so a job created by a newer version of the
 * application with an extra payload field can still be read by an older worker during a rolling
 * deployment.
 */
public final class JacksonJobSerializer implements JobSerializer {

    private final ObjectMapper mapper;

    public JacksonJobSerializer() {
        this(JsonMapper.builder()
                .addModule(new TaskduleJacksonModule())
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .build());
    }

    public JacksonJobSerializer(ObjectMapper mapper) {
        this.mapper = Objects.requireNonNull(mapper, "mapper");
    }

    @Override
    public @Nullable String serialize(@Nullable Object value) {
        if (value == null) {
            return null;
        }
        try {
            return mapper.writeValueAsString(value);
        } catch (JacksonException e) {
            throw new JobSerializationException(
                    "Could not serialize " + value.getClass().getName(), e);
        }
    }

    @Override
    public <T> @Nullable T deserialize(@Nullable String data, Class<T> type) {
        if (data == null) {
            return null;
        }
        try {
            return mapper.readValue(data, type);
        } catch (JacksonException e) {
            throw new JobSerializationException("Could not deserialize " + type.getName(), e);
        }
    }

    @Override
    public @Nullable Object @Nullable [] deserializeArguments(@Nullable String data,
            Type[] types) {
        if (data == null) {
            return null;
        }
        try {
            JsonNode array = mapper.readTree(data);
            if (!array.isArray() || array.size() != types.length) {
                throw new JobSerializationException("Expected a JSON array of " + types.length
                        + " arguments but got: " + abbreviate(data), null);
            }
            Object[] values = new Object[types.length];
            for (int i = 0; i < types.length; i++) {
                JavaType type = mapper.getTypeFactory().constructType(types[i]);
                values[i] = mapper.treeToValue(array.get(i), type);
            }
            return values;
        } catch (JacksonException e) {
            throw new JobSerializationException("Could not deserialize the job arguments", e);
        }
    }

    private static String abbreviate(String data) {
        return data.length() <= 200 ? data : data.substring(0, 200) + "...";
    }
}
