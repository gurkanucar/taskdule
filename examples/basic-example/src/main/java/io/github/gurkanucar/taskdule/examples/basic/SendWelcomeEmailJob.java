package io.github.gurkanucar.taskdule.examples.basic;

import io.github.gurkanucar.taskdule.core.job.JobContext;
import io.github.gurkanucar.taskdule.core.job.Job;
import io.github.gurkanucar.taskdule.core.job.JobHandler;
import io.github.gurkanucar.taskdule.core.retry.NonRetryableJobException;
import io.github.gurkanucar.taskdule.core.retry.RetryableJobException;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Pretends to send an email. Fails half of the time to show retries, and rejects invalid
 * addresses permanently.
 */
@Component
@Job(name = "send-welcome-email", queue = "notifications", maxAttempts = 5)
public class SendWelcomeEmailJob implements JobHandler<SendWelcomeEmailJob.Payload,
        SendWelcomeEmailJob.Result> {

    private static final Logger log = LoggerFactory.getLogger(SendWelcomeEmailJob.class);

    public record Payload(String email, String name) {
    }

    public record Result(String messageId, Instant sentAt) {
    }

    @Override
    public Result execute(Payload payload, JobContext context) {
        log.info("Sending welcome email to {} (attempt {}/{})", payload.email(),
                context.attempt(), context.maxAttempts());
        if (!payload.email().contains("@")) {
            throw new NonRetryableJobException("Invalid email address: " + payload.email());
        }
        if (ThreadLocalRandom.current().nextBoolean()) {
            throw new RetryableJobException("SMTP server unavailable");
        }
        return new Result(UUID.randomUUID().toString(), Instant.now());
    }
}
