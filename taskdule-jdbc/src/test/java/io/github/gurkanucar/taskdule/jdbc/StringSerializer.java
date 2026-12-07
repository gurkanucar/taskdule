package io.github.gurkanucar.taskdule.jdbc;

import io.github.gurkanucar.taskdule.core.serialization.JobSerializer;

/** Stores payloads with toString(); enough for storage tests. */
final class StringSerializer implements JobSerializer {

    @Override
    public String serialize(Object value) {
        return value == null ? null : value.toString();
    }

    @Override
    public <T> T deserialize(String data, Class<T> type) {
        return data == null ? null : type.cast(data);
    }
}
