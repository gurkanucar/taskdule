package io.github.gurkanucar.taskdule.jackson;

import io.github.gurkanucar.taskdule.core.job.JobId;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.deser.std.StdScalarDeserializer;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.ser.std.ToStringSerializer;

/**
 * Writes {@link JobId} as a plain string ({@code "6f1c..."}) instead of {@code {"value": ...}},
 * and reads it back. Registered by the Spring Boot starter in the application's JSON mapper, so
 * controllers can return job ids directly.
 */
public final class TaskduleJacksonModule extends SimpleModule {

    private static final long serialVersionUID = 1L;

    public TaskduleJacksonModule() {
        super("taskdule");
        addSerializer(JobId.class, ToStringSerializer.instance);
        addDeserializer(JobId.class, new JobIdDeserializer());
    }

    private static final class JobIdDeserializer extends StdScalarDeserializer<JobId> {

        JobIdDeserializer() {
            super(JobId.class);
        }

        @Override
        public JobId deserialize(JsonParser parser, DeserializationContext context)
                throws JacksonException {
            String text = parser.getValueAsString();
            try {
                return JobId.parse(text);
            } catch (IllegalArgumentException e) {
                return (JobId) context.handleWeirdStringValue(JobId.class, text,
                        "not a job id");
            }
        }
    }
}
