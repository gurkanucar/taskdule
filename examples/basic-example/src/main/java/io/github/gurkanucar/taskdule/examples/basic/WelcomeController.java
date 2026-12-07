package io.github.gurkanucar.taskdule.examples.basic;

import io.github.gurkanucar.taskdule.core.client.Jobs;
import io.github.gurkanucar.taskdule.core.job.JobId;
import io.github.gurkanucar.taskdule.core.job.JobRequest;
import io.github.gurkanucar.taskdule.core.job.JobInfo;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class WelcomeController {

    private final Jobs jobs;

    public WelcomeController(Jobs jobs) {
        this.jobs = jobs;
    }

    /** {@code curl -X POST 'localhost:8080/welcome?email=ada@example.com&name=Ada'} */
    @PostMapping("/welcome")
    public Map<String, JobId> welcome(@RequestParam String email, @RequestParam String name,
            @RequestParam(defaultValue = "0") long delaySeconds) {
        JobId id = jobs.submit(JobRequest.builder(SendWelcomeEmailJob.class,
                        new SendWelcomeEmailJob.Payload(email, name))
                .runAt(Instant.now().plus(Duration.ofSeconds(delaySeconds)))
                .idempotencyKey("welcome:" + email)
                .build());
        return Map.of("jobId", id);
    }

    /** {@code curl localhost:8080/jobs/<id>} */
    @GetMapping("/jobs/{id}")
    public ResponseEntity<JobInfo> job(@PathVariable JobId id) { // converted by Spring
        return ResponseEntity.of(jobs.get(id));
    }

    /** {@code curl -X POST localhost:8080/jobs/<id>/retry} */
    @PostMapping("/jobs/{id}/retry")
    public Map<String, Boolean> retry(@PathVariable JobId id) {
        return Map.of("retried", jobs.retry(id));
    }
}
