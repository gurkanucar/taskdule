package io.github.gurkanucar.taskdule.dashboard;

import io.github.gurkanucar.taskdule.core.client.Jobs;
import io.github.gurkanucar.taskdule.core.job.JobAttempt;
import io.github.gurkanucar.taskdule.core.job.JobFilter;
import io.github.gurkanucar.taskdule.core.job.JobId;
import io.github.gurkanucar.taskdule.core.job.JobPage;
import io.github.gurkanucar.taskdule.core.job.JobInfo;
import io.github.gurkanucar.taskdule.core.job.JobStatus;
import io.github.gurkanucar.taskdule.core.recurring.RecurringJobs;
import io.github.gurkanucar.taskdule.core.storage.RecurringJobRecord;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.RouterFunctions;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * The dashboard page and its JSON API under {@code basePath}:
 *
 * <pre>
 * GET    {base}                              the page
 * GET    {base}/api/stats                    job counts by status
 * GET    {base}/api/jobs?status=&amp;queue=&amp;type=&amp;correlationId=&amp;cursor=&amp;limit=
 * GET    {base}/api/jobs/{id}                one job with payload, result and error
 * GET    {base}/api/jobs/{id}/attempts       its attempt history
 * POST   {base}/api/jobs/{id}/retry | cancel
 * DELETE {base}/api/jobs/{id}
 * GET    {base}/api/recurring
 * POST   {base}/api/recurring/{name}/pause | resume | trigger
 * </pre>
 */
final class DashboardRoutes {

    private static final String PAGE = "META-INF/taskdule/dashboard/index.html";

    private final Jobs jobs;
    private final RecurringJobs recurringJobs;
    private final TaskduleDashboardProperties properties;
    private final String page;

    DashboardRoutes(Jobs jobs, RecurringJobs recurringJobs,
            TaskduleDashboardProperties properties) {
        this.jobs = jobs;
        this.recurringJobs = recurringJobs;
        this.properties = properties;
        this.page = loadPage().replace("__TASKDULE_BASE__", properties.basePath())
                .replace("__TASKDULE_READ_ONLY__", Boolean.toString(properties.readOnly()));
    }

    RouterFunction<ServerResponse> routes() {
        String base = properties.basePath().equals("/") ? "" : properties.basePath();
        String api = base + "/api";
        return RouterFunctions.route()
                .GET(base.isEmpty() ? "/" : base, this::page)
                .GET(base + "/", this::page)
                .GET(api + "/stats", request -> ok(stats()))
                .GET(api + "/jobs", this::listJobs)
                .GET(api + "/jobs/{id}", this::getJob)
                .GET(api + "/jobs/{id}/attempts", request ->
                        ok(jobs.getAttempts(jobId(request)).stream()
                                .map(DashboardRoutes::attempt).toList()))
                .POST(api + "/jobs/{id}/retry", request ->
                        change(() -> jobs.retry(jobId(request))))
                .POST(api + "/jobs/{id}/cancel", request ->
                        change(() -> jobs.cancel(jobId(request))))
                .DELETE(api + "/jobs/{id}", request ->
                        change(() -> jobs.delete(jobId(request))))
                .GET(api + "/recurring", request ->
                        ok(recurringJobs.list().stream().map(DashboardRoutes::recurring)
                                .toList()))
                .POST(api + "/recurring/{name}/pause", request ->
                        change(() -> recurringJobs.pause(request.pathVariable("name"))))
                .POST(api + "/recurring/{name}/resume", request ->
                        change(() -> recurringJobs.resume(request.pathVariable("name"))))
                .POST(api + "/recurring/{name}/trigger", request ->
                        change(() -> recurringJobs.trigger(request.pathVariable("name"))
                                .isPresent()))
                .onError(IllegalArgumentException.class, (e, request) ->
                        error(HttpStatus.BAD_REQUEST, e.getMessage()))
                .build();
    }

    private ServerResponse page(ServerRequest request) {
        return ServerResponse.ok().contentType(MediaType.TEXT_HTML)
                .header("Cache-Control", "no-store")
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", "default-src 'self'; "
                        + "script-src 'unsafe-inline'; style-src 'unsafe-inline'")
                .body(page);
    }

    private Map<String, Object> stats() {
        Map<String, Object> counts = new LinkedHashMap<>();
        jobs.countByStatus().forEach((status, count) -> counts.put(status.name(), count));
        return Map.of("counts", counts, "readOnly", properties.readOnly(),
                "serverTime", Instant.now().toString());
    }

    private ServerResponse listJobs(ServerRequest request) {
        Set<JobStatus> statuses = request.param("status").filter(s -> !s.isBlank())
                .map(s -> Arrays.stream(s.split(",")).map(String::trim)
                        .map(v -> JobStatus.valueOf(v.toUpperCase(Locale.ROOT)))
                        .collect(Collectors.toSet()))
                .orElse(Set.of());
        JobFilter filter = new JobFilter(statuses, blankToNull(request.param("queue").orElse(null)),
                blankToNull(request.param("type").orElse(null)),
                blankToNull(request.param("correlationId").orElse(null)));
        int limit = request.param("limit").map(Integer::parseInt).orElse(50);
        JobPage result = jobs.search(filter,
                blankToNull(request.param("cursor").orElse(null)), Math.clamp(limit, 1, 200));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("jobs", result.jobs().stream().map(DashboardRoutes::job).toList());
        body.put("nextCursor", result.nextCursor());
        return ok(body);
    }

    private ServerResponse getJob(ServerRequest request) {
        return jobs.get(jobId(request)).map(job -> ok(job(job)))
                .orElseGet(() -> error(HttpStatus.NOT_FOUND, "Job not found"));
    }

    private ServerResponse change(BooleanSupplier action) {
        if (properties.readOnly()) {
            return error(HttpStatus.FORBIDDEN, "The dashboard is read-only");
        }
        return action.getAsBoolean() ? ok(Map.of("changed", true))
                : error(HttpStatus.CONFLICT, "Not possible in the current state");
    }

    private static JobId jobId(ServerRequest request) {
        return JobId.parse(request.pathVariable("id"));
    }

    // Plain maps keep the JSON independent of the application's Jackson settings.
    private static Map<String, Object> job(JobInfo job) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", job.id().toString());
        map.put("jobType", job.jobType());
        map.put("name", job.name());
        map.put("status", job.status().name());
        map.put("queue", job.queue());
        map.put("priority", job.priority());
        map.put("attemptCount", job.attemptCount());
        map.put("maxAttempts", job.maxAttempts());
        map.put("idempotencyKey", job.idempotencyKey());
        map.put("correlationId", job.correlationId());
        map.put("payload", job.serializedPayload());
        map.put("result", job.serializedResult());
        map.put("lastError", job.lastError());
        map.put("workerId", job.workerId());
        map.put("availableAt", text(job.availableAt()));
        map.put("createdAt", text(job.createdAt()));
        map.put("updatedAt", text(job.updatedAt()));
        map.put("startedAt", text(job.startedAt()));
        map.put("completedAt", text(job.completedAt()));
        map.put("timeout", job.timeout() != null ? job.timeout().toString() : null);
        return map;
    }

    private static Map<String, Object> attempt(JobAttempt attempt) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("attempt", attempt.attempt());
        map.put("workerId", attempt.workerId());
        map.put("startedAt", text(attempt.startedAt()));
        map.put("finishedAt", text(attempt.finishedAt()));
        map.put("outcome", attempt.outcome().name());
        map.put("error", attempt.error());
        return map;
    }

    private static Map<String, Object> recurring(RecurringJobRecord record) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("name", record.name());
        map.put("jobType", record.jobType());
        map.put("schedule", record.schedule());
        map.put("zone", record.zoneId());
        map.put("misfirePolicy", record.misfirePolicy().name());
        map.put("overlapPolicy", record.overlapPolicy().name());
        map.put("paused", record.paused());
        map.put("nextRunAt", text(record.nextRunAt()));
        map.put("lastRunAt", text(record.lastRunAt()));
        map.put("lastJobId", record.lastJobId() != null ? record.lastJobId().toString() : null);
        return map;
    }

    private static @Nullable String text(@Nullable Instant instant) {
        return instant != null ? instant.toString() : null;
    }

    private static @Nullable String blankToNull(@Nullable String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private static ServerResponse ok(Object body) {
        return ServerResponse.ok().contentType(MediaType.APPLICATION_JSON)
                .header("Cache-Control", "no-store").body(body);
    }

    private static ServerResponse error(HttpStatus status, @Nullable String message) {
        return ServerResponse.status(status).contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("error", message != null ? message : status.getReasonPhrase()));
    }

    private static String loadPage() {
        try (InputStream in = DashboardRoutes.class.getClassLoader().getResourceAsStream(PAGE)) {
            if (in == null) {
                throw new IllegalStateException("Missing " + PAGE);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
