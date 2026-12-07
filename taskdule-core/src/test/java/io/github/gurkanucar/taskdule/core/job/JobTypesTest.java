package io.github.gurkanucar.taskdule.core.job;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class JobTypesTest {

    record Payload(String value) {
    }

    @Job(name = "named")
    static class NamedJob implements JobHandler<Payload, List<String>> {
        public List<String> execute(Payload payload, JobContext context) {
            return List.of();
        }
    }

    static class UnnamedJob implements JobHandler<Payload, Void> {
        public Void execute(Payload payload, JobContext context) {
            return null;
        }
    }

    static class SubclassOfNamed extends NamedJob {
    }

    interface PayloadHandler extends JobHandler<Payload, String> {
    }

    static class ViaInterface implements PayloadHandler {
        public String execute(Payload payload, JobContext context) {
            return "";
        }
    }

    @Test
    void resolvesNames() {
        assertThat(JobTypes.nameOf(NamedJob.class)).isEqualTo("named");
        assertThat(JobTypes.nameOf(UnnamedJob.class)).isEqualTo(UnnamedJob.class.getName());
    }

    @Test
    void resolvesPayloadAndResultTypes() {
        assertThat(JobTypes.resolveTypeArguments(NamedJob.class))
                .containsExactly(Payload.class, List.class);
        assertThat(JobTypes.resolveTypeArguments(SubclassOfNamed.class))
                .containsExactly(Payload.class, List.class);
        assertThat(JobTypes.resolveTypeArguments(ViaInterface.class))
                .containsExactly(Payload.class, String.class);

        JobHandler<Payload, String> lambda = (payload, context) -> "";
        assertThat(JobTypes.resolveTypeArguments(lambda.getClass()))
                .containsExactly(Object.class, Object.class);
    }
}
