package io.github.gurkanucar.taskdule.core.retry;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.gurkanucar.taskdule.core.job.JobContext;
import io.github.gurkanucar.taskdule.core.job.JobId;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class ExponentialBackoffRetryPolicyTest {

    private final ExponentialBackoffRetryPolicy policy = new ExponentialBackoffRetryPolicy(
            Duration.ofSeconds(30), Duration.ofMinutes(3), 2.0, false);

    @Test
    void growsExponentiallyUpToTheMaximum() {
        assertThat(policy.backoff(1)).isEqualTo(Duration.ofSeconds(30));
        assertThat(policy.backoff(2)).isEqualTo(Duration.ofSeconds(60));
        assertThat(policy.backoff(3)).isEqualTo(Duration.ofSeconds(120));
        assertThat(policy.backoff(4)).isEqualTo(Duration.ofMinutes(3));
        assertThat(policy.backoff(40)).isEqualTo(Duration.ofMinutes(3));
    }

    @Test
    void jitterStaysBetweenHalfAndFullDelay() {
        var jittered = new ExponentialBackoffRetryPolicy(Duration.ofSeconds(10),
                Duration.ofMinutes(1), 2.0, true);
        for (int i = 0; i < 1000; i++) {
            assertThat(jittered.backoff(2)).isBetween(Duration.ofSeconds(10),
                    Duration.ofSeconds(20));
        }
    }

    @Test
    void classifiesFailures() {
        assertThat(policy.evaluate(context(1, 5), new IllegalStateException()).action())
                .isEqualTo(RetryAction.RETRY);
        assertThat(policy.evaluate(context(5, 5), new IllegalStateException()).action())
                .isEqualTo(RetryAction.FAIL);
        assertThat(policy.evaluate(context(1, 5),
                new RuntimeException(new NonRetryableJobException("bad"))).action())
                .isEqualTo(RetryAction.FAIL);

        RetryDecision deferred = policy.evaluate(context(5, 5),
                new DeferredJobException(Duration.ofSeconds(7), "rate limited"));
        assertThat(deferred.action()).isEqualTo(RetryAction.DEFER);
        assertThat(deferred.delay()).isEqualTo(Duration.ofSeconds(7));

        RetryDecision explicit = policy.evaluate(context(1, 5),
                new RetryableJobException("busy", Duration.ofSeconds(3)));
        assertThat(explicit.delay()).isEqualTo(Duration.ofSeconds(3));
    }

    private static JobContext context(int attempt, int maxAttempts) {
        return new JobContext() {
            public JobId jobId() {
                return JobId.random();
            }

            public String jobType() {
                return "test";
            }

            public String jobName() {
                return null;
            }

            public String queue() {
                return "default";
            }

            public int attempt() {
                return attempt;
            }

            public int maxAttempts() {
                return maxAttempts;
            }

            public String correlationId() {
                return null;
            }

            public boolean isCancellationRequested() {
                return false;
            }
        };
    }
}
