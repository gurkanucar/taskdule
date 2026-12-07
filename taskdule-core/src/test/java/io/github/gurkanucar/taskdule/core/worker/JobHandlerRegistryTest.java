package io.github.gurkanucar.taskdule.core.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.gurkanucar.taskdule.core.job.JobHandler;
import org.junit.jupiter.api.Test;

class JobHandlerRegistryTest {

    private final JobHandler<String, String> echo = (payload, context) -> payload;

    @Test
    void rejectsNewJobTypesAfterStartup() {
        JobHandlerRegistry registry = new JobHandlerRegistry();
        registry.register("echo", String.class, String.class, echo);
        registry.seal();

        // The same handler again changes nothing and is allowed.
        assertThat(registry.register("echo", String.class, String.class, echo).handler())
                .isSameAs(echo);
        assertThatThrownBy(() -> registry.register("late", String.class, String.class, echo))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("after startup")
                .hasMessageContaining("RecurringJobDefinition");
        assertThat(registry.find("late")).isEmpty();
    }
}
