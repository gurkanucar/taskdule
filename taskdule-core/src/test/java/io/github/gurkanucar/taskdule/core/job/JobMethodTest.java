package io.github.gurkanucar.taskdule.core.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.gurkanucar.taskdule.core.client.Jobs;
import io.github.gurkanucar.taskdule.core.recurring.RecurringJob;
import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class JobMethodTest {

    record Welcome(String email) {
    }

    static class EmailJobs {
        @Job(name = "send-welcome")
        public void sendWelcome(Welcome welcome) {
        }

        @Job(name = "with-context")
        public String withContext(Welcome welcome, JobContext context) {
            return "returns are fine";
        }

        @Job
        public void unnamed() {
        }

        @Job(name = "context-only")
        public void contextOnly(JobContext context) {
        }

        @RecurringJob(name = "nightly", every = "1d")
        public void nightly() {
        }

        public void notAJob(Welcome welcome) {
        }

        @Job(name = "send")
        public void send(String email, String name) {
        }

        @Job(name = "send-with-context")
        public void sendWithContext(String email, int retries, JobContext context) {
        }

        @Job(name = "send-three")
        public void sendThree(String email, String name, List<Welcome> history) {
        }
    }

    static class SpecialEmailJobs extends EmailJobs {
    }

    @Test
    void resolvesJobTypesFromAnnotations() {
        assertThat(JobMethod.jobTypeOf((JobMethod.WithPayload<EmailJobs, Welcome>)
                EmailJobs::sendWelcome)).isEqualTo("send-welcome");
        assertThat(JobMethod.jobTypeOf((JobMethod.NoArgs<EmailJobs>) EmailJobs::unnamed))
                .isEqualTo(EmailJobs.class.getName() + "#unnamed");
        assertThat(JobMethod.jobTypeOf((JobMethod.NoArgs<SpecialEmailJobs>)
                SpecialEmailJobs::unnamed))
                .isEqualTo(SpecialEmailJobs.class.getName() + "#unnamed");
        assertThat(JobMethod.jobTypeOf((JobMethod.NoArgs<EmailJobs>) EmailJobs::nightly))
                .isEqualTo("nightly");
    }

    @Test
    void rejectsLambdasAndPlainMethods() {
        assertThatThrownBy(() -> JobMethod.jobTypeOf(
                (JobMethod.WithPayload<EmailJobs, Welcome>) EmailJobs::notAJob))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("@Job");
        assertThatThrownBy(() -> JobMethod.jobTypeOf(
                (JobMethod.NoArgs<EmailJobs>) jobs -> jobs.sendWelcome(null)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("lambda");
    }

    @Test
    void overloadsPickTheRightShape() {
        List<JobRequest<?>> submitted = new ArrayList<>();
        Jobs jobs = recording(submitted);
        Instant later = Instant.parse("2030-01-01T00:00:00Z");

        jobs.enqueue(EmailJobs::sendWelcome, new Welcome("a@example.com"));
        jobs.enqueue(EmailJobs::withContext, new Welcome("b@example.com"));
        jobs.enqueue(EmailJobs::unnamed);
        jobs.enqueue(EmailJobs::contextOnly);
        jobs.schedule(EmailJobs::sendWelcome, new Welcome("c@example.com"), later);
        jobs.schedule(EmailJobs::unnamed, later);
        jobs.submit(JobRequest.builder(EmailJobs::sendWelcome, new Welcome("d@example.com"))
                .queue("mail").build());
        jobs.enqueue(EmailJobs::send, "e@example.com", "Eve");
        jobs.enqueue(EmailJobs::sendWithContext, "f@example.com", 3);
        jobs.schedule(EmailJobs::sendThree, "g@example.com", "Gil", List.of(), later);

        assertThat(submitted).extracting(JobRequest::jobType).containsExactly("send-welcome",
                "with-context", EmailJobs.class.getName() + "#unnamed", "context-only",
                "send-welcome", EmailJobs.class.getName() + "#unnamed", "send-welcome",
                "send", "send-with-context", "send-three");
        assertThat(submitted.get(7).payload()).isEqualTo(JobArguments.of("e@example.com", "Eve"));
        assertThat(submitted.get(8).payload()).isEqualTo(JobArguments.of("f@example.com", 3));
        assertThat(submitted.get(9).runAt()).isEqualTo(later);
        assertThat(submitted.get(0).payload()).isEqualTo(new Welcome("a@example.com"));
        assertThat(submitted.get(4).runAt()).isEqualTo(later);
        assertThat(submitted.get(6).queue()).isEqualTo("mail");
    }

    private static Jobs recording(List<JobRequest<?>> submitted) {
        return (Jobs) Proxy.newProxyInstance(Jobs.class.getClassLoader(),
                new Class<?>[] {Jobs.class}, (proxy, method, args) -> {
                    if (method.isDefault()) {
                        return java.lang.reflect.InvocationHandler.invokeDefault(proxy, method,
                                args);
                    }
                    if (method.getName().equals("submit")) {
                        submitted.add((JobRequest<?>) args[0]);
                        return JobId.random();
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }
}
