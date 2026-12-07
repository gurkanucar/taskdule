package io.github.gurkanucar.taskdule.loadtest;

import io.github.gurkanucar.taskdule.core.client.Jobs;
import io.github.gurkanucar.taskdule.core.job.JobFilter;
import io.github.gurkanucar.taskdule.core.job.JobId;
import io.github.gurkanucar.taskdule.core.job.JobPage;
import io.github.gurkanucar.taskdule.core.job.JobRequest;
import io.github.gurkanucar.taskdule.core.job.JobStatus;
import io.github.gurkanucar.taskdule.core.storage.JobStore;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Creates the load, waits for the workers and verifies the results with SQL. Exits with 0 if
 * every check passed.
 */
@Component
@ConditionalOnProperty(name = "lt.role", havingValue = "driver")
public class Driver implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(Driver.class);
    private static final String JOBS = "taskdule_jobs";
    private static final String ATTEMPTS = "taskdule_job_attempts";

    private final Jobs jobs;
    private final JobStore store;
    private final JdbcTemplate jdbc;
    private final ConfigurableApplicationContext context;
    private final Report report = new Report();
    private final int scale;
    private final String gracefulWorker;
    private final boolean chaos;

    public Driver(Jobs jobs, JobStore store, JdbcTemplate jdbc,
            ConfigurableApplicationContext context, @Value("${lt.scale:200000}") int scale,
            @Value("${lt.graceful-worker:lt-worker-2}") String gracefulWorker,
            @Value("${lt.chaos:true}") boolean chaos) {
        this.jobs = jobs;
        this.store = store;
        this.jdbc = jdbc;
        this.context = context;
        this.scale = scale;
        this.gracefulWorker = gracefulWorker;
        this.chaos = chaos;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        long start = System.currentTimeMillis();
        boolean crashed = false;
        try {
            awaitWorkers();
            throughput();
            mixedLoad();
            cancellation();
            if (chaos) {
                crashRecovery();
            }
            recurring();
            queries();
            retention();
        } catch (Throwable e) {
            log.error("Load test aborted", e);
            report.check("driver", false, "aborted: " + e);
            crashed = true;
        }
        report.metric("total duration", seconds(System.currentTimeMillis() - start));
        System.out.println(report.render());
        int code = report.failed() || crashed ? 1 : 0;
        System.exit(SpringApplication.exit(context, () -> code));
    }

    // ---- phases --------------------------------------------------------------------------------

    private void awaitWorkers() throws InterruptedException {
        log.info("Waiting for the workers (first recurring ticks)...");
        long deadline = System.currentTimeMillis() + 180_000;
        while (ticks() == 0) {
            if (System.currentTimeMillis() > deadline) {
                throw new IllegalStateException("No worker came up");
            }
            Thread.sleep(1000);
        }
        Thread.sleep(5000);
    }

    /** Plain jobs only: how fast 4 workers drain a large backlog. */
    private void throughput() throws Exception {
        List<Supplier<JobId>> tasks = new ArrayList<>();
        repeat(tasks, scale, () -> jobs.submit(JobRequest.builder(LoadJobs::work,
                Work.ok("bulk", 0)).correlationId("bulk").build()));
        long started = System.currentTimeMillis();
        runAll(tasks, 16, "throughput");
        long enqueued = System.currentTimeMillis();
        report.metric("enqueue rate (16 threads)", rate(scale, enqueued - started));
        timeClaimQuery("claim query, " + scale + " waiting");
        awaitIdle(Duration.ofMinutes(60));
        long finished = System.currentTimeMillis();
        report.metric("throughput: " + scale + " jobs", seconds(finished - started)
                + " incl. enqueue, " + rate(scale, finished - started) + " end to end");
        expectStatus("bulk", Map.of("SUCCEEDED", (long) scale));
        expectExactlyOnce("bulk", "bulk");
        report.metric("bulk executions per instance", perInstance("bulk").toString());
    }

    /** Everything at once, interleaved: plain, retries, failures, timeouts, schedules, limits. */
    private void mixedLoad() throws Exception {
        int recover = scale / 20;
        int permanent = scale / 40;
        int exhaust = scale / 40;
        int timeouts = 500;
        int scheduled = scale / 20;
        int limited = 2000;
        int fanouts = 40;
        int children = 2500;
        Instant now = Instant.now();

        int plain = scale / 4;
        List<Supplier<JobId>> tasks = new ArrayList<>();
        repeat(tasks, plain, () -> jobs.submit(JobRequest.builder(LoadJobs::work,
                Work.ok("mixed", 0)).correlationId("mixed").build()));
        repeat(tasks, recover, () -> jobs.submit(JobRequest.builder(LoadJobs::work,
                new Work("recover", 0, "RETRYABLE", 2)).maxAttempts(5)
                .correlationId("recover").build()));
        repeat(tasks, permanent, () -> jobs.submit(JobRequest.builder(LoadJobs::work,
                new Work("permanent", 0, "PERMANENT", 0)).correlationId("permanent").build()));
        repeat(tasks, exhaust, () -> jobs.submit(JobRequest.builder(LoadJobs::work,
                new Work("exhaust", 0, "RETRYABLE", 99)).maxAttempts(3)
                .correlationId("exhaust").build()));
        repeat(tasks, timeouts, () -> jobs.submit(JobRequest.builder(LoadJobs::work,
                Work.ok("timeout-fail", 3000)).timeout(Duration.ofSeconds(1)).maxAttempts(2)
                .correlationId("timeout-fail").build()));
        repeat(tasks, timeouts, () -> jobs.submit(JobRequest.builder(LoadJobs::work,
                Work.ok("timeout-ok", 100)).timeout(Duration.ofSeconds(2))
                .correlationId("timeout-ok").build()));
        repeat(tasks, scheduled, () -> jobs.submit(JobRequest.builder(LoadJobs::work,
                Work.ok("scheduled", 0)).runAt(now.plusSeconds(
                        ThreadLocalRandom.current().nextInt(20, 90)))
                .correlationId("scheduled").build()));
        repeat(tasks, limited, () -> jobs.submit(JobRequest.builder(LoadJobs::limited,
                Work.ok("limited", 20)).correlationId("limited").build()));
        repeat(tasks, fanouts, () -> jobs.submit(JobRequest.builder(LoadJobs::fanout, children)
                .correlationId("fanout").build()));
        Collections.shuffle(tasks);

        long started = System.currentTimeMillis();
        runAll(tasks, 16, "mixed load");
        awaitIdle(Duration.ofMinutes(60));
        int total = tasks.size() + children + recover * 2 + exhaust * 2 + timeouts;
        report.metric("mixed load", total + " executions in "
                + seconds(System.currentTimeMillis() - started)
                + " (bounded by jobs scheduled up to 90s ahead)");

        expectStatus("mixed", Map.of("SUCCEEDED", (long) plain));
        expectExactlyOnce("mixed", "mixed");

        expectStatus("recover", Map.of("SUCCEEDED", (long) recover));
        report.check("recover: 3 attempts each", count("SELECT COUNT(*) FROM " + JOBS
                + " WHERE correlation_id = 'recover' AND attempt_count <> 3") == 0, "");
        expectAttempts("recover", recover * 3L);
        expectExactlyOnce("recover", "recover");

        expectStatus("permanent", Map.of("FAILED", (long) permanent));
        report.check("permanent: not retried", count("SELECT COUNT(*) FROM " + JOBS
                + " WHERE correlation_id = 'permanent' AND attempt_count <> 1") == 0, "");
        expectAttempts("permanent", permanent);

        expectStatus("exhaust", Map.of("FAILED", (long) exhaust));
        report.check("exhaust: stops at maxAttempts", count("SELECT COUNT(*) FROM " + JOBS
                + " WHERE correlation_id = 'exhaust' AND attempt_count <> 3") == 0, "");
        expectAttempts("exhaust", exhaust * 3L);

        expectStatus("timeout-fail", Map.of("FAILED", (long) timeouts));
        report.check("timeout-fail: error is a timeout", count("SELECT COUNT(*) FROM " + JOBS
                + " WHERE correlation_id = 'timeout-fail' AND last_error LIKE "
                + "'%JobTimeoutException%'") == timeouts, "");
        report.check("timeout-fail: never completed", count("SELECT COUNT(*) FROM lt_exec "
                + "WHERE scenario = 'timeout-fail'") == 0, "");
        expectStatus("timeout-ok", Map.of("SUCCEEDED", (long) timeouts));

        expectStatus("scheduled", Map.of("SUCCEEDED", (long) scheduled));
        expectExactlyOnce("scheduled", "scheduled");
        checkNotEarly();

        expectStatus("limited", Map.of("SUCCEEDED", (long) limited));
        checkQueueLimit(2);

        expectStatus("fanout", Map.of("SUCCEEDED", (long) fanouts));
        expectStatus("fanout-child", Map.of("SUCCEEDED", (long) children));
        report.check("fanout: one job per idempotency key", count("SELECT COUNT(*) FROM " + JOBS
                + " WHERE correlation_id = 'fanout-child'") == children, fanouts + " jobs x "
                + children + " racing creates");
        expectExactlyOnce("fanout-child", "fanout-child");
    }

    /** Cancels a quarter of the jobs at random moments: pending, being claimed or running. */
    private void cancellation() throws Exception {
        int n = Math.max(2000, scale / 10);
        Map<JobId, Boolean> cancelled = new ConcurrentHashMap<>();
        ScheduledExecutorService canceller = Executors.newScheduledThreadPool(8);
        AtomicInteger index = new AtomicInteger();
        List<Supplier<JobId>> tasks = new ArrayList<>();
        repeat(tasks, n, () -> {
            JobId id = jobs.submit(JobRequest.builder(LoadJobs::work, Work.ok("cancel", 50))
                    .correlationId("cancel").build());
            if (index.incrementAndGet() % 4 == 0) {
                canceller.schedule(() -> cancelled.put(id, jobs.cancel(id)),
                        ThreadLocalRandom.current().nextInt(0, 300), TimeUnit.MILLISECONDS);
            }
            return id;
        });
        runAll(tasks, 16, "cancellation");
        canceller.shutdown();
        canceller.awaitTermination(1, TimeUnit.MINUTES);
        awaitIdle(Duration.ofMinutes(20));

        Map<String, String> status = new HashMap<>();
        jdbc.query("SELECT id, status FROM " + JOBS + " WHERE correlation_id = 'cancel'",
                rs -> {
                    status.put(rs.getString(1), rs.getString(2));
                });
        long accepted = cancelled.values().stream().filter(b -> b).count();
        long wrong = cancelled.entrySet().stream().filter(e -> e.getValue()
                && !"CANCELLED".equals(status.get(e.getKey().toString()))).count();
        report.check("cancel: accepted cancels stay CANCELLED", wrong == 0,
                accepted + " of " + cancelled.size() + " accepted, " + wrong + " overwritten");
        long notCancelled = cancelled.entrySet().stream().filter(e -> !e.getValue()
                && !"SUCCEEDED".equals(status.get(e.getKey().toString()))).count();
        report.check("cancel: refused cancels had finished", notCancelled == 0,
                (cancelled.size() - accepted) + " refused");
        long others = status.values().stream().filter(s -> !s.equals("SUCCEEDED")
                && !s.equals("CANCELLED")).count();
        report.check("cancel: everything else succeeded", others == 0, others + " other");
        long ranAfterCancel = count("SELECT COUNT(*) FROM " + JOBS + " j WHERE "
                + "j.correlation_id = 'cancel' AND j.status = 'CANCELLED' AND EXISTS "
                + "(SELECT 1 FROM lt_exec e WHERE e.job_id = j.id) AND NOT EXISTS (SELECT 1 FROM "
                + ATTEMPTS + " a WHERE a.job_id = j.id AND a.outcome = 'ABANDONED')");
        long abandoned = count("SELECT COUNT(*) FROM " + ATTEMPTS + " a JOIN " + JOBS
                + " j ON a.job_id = j.id WHERE j.correlation_id = 'cancel' AND "
                + "a.outcome = 'ABANDONED'");
        report.check("cancel: running ones discarded as ABANDONED", ranAfterCancel == 0,
                abandoned + " cancelled while running");
    }

    /** The run script kills one worker (SIGKILL) and stops another (SIGTERM) meanwhile. */
    private void crashRecovery() throws Exception {
        int n = 1200;
        List<Supplier<JobId>> tasks = new ArrayList<>();
        repeat(tasks, n, () -> jobs.submit(JobRequest.builder(LoadJobs::work,
                Work.ok("chaos", 2000)).correlationId("chaos").build()));
        runAll(tasks, 16, "chaos");
        long deadline = System.currentTimeMillis() + 60_000;
        while (count("SELECT COUNT(*) FROM " + JOBS + " WHERE correlation_id = 'chaos' "
                + "AND status = 'RUNNING'") < 30 && System.currentTimeMillis() < deadline) {
            Thread.sleep(200);
        }
        System.out.println("LT_CHAOS_READY");
        log.info("LT_CHAOS_READY: kill and stop workers now");
        Thread.sleep(5000);
        awaitIdle(Duration.ofMinutes(20));

        expectStatus("chaos", Map.of("SUCCEEDED", (long) n));
        long missing = count("SELECT COUNT(*) FROM " + JOBS + " j WHERE j.correlation_id = "
                + "'chaos' AND NOT EXISTS (SELECT 1 FROM lt_exec e WHERE e.job_id = j.id)");
        report.check("chaos: no job lost", missing == 0, missing + " missing");
        long expired = count("SELECT COUNT(*) FROM " + ATTEMPTS + " a JOIN " + JOBS + " j ON "
                + "a.job_id = j.id WHERE j.correlation_id = 'chaos' AND a.outcome = "
                + "'LEASE_EXPIRED'");
        if (expired == 0) {
            report.warn("chaos: recovery", "no lease expired: was a worker killed?");
        } else {
            report.check("chaos: killed worker's jobs recovered", true,
                    expired + " leases expired and re-run");
        }
        long unexplained = count("SELECT COUNT(*) FROM (SELECT e.job_id FROM lt_exec e JOIN "
                + JOBS + " j ON e.job_id = j.id WHERE j.correlation_id = 'chaos' GROUP BY "
                + "e.job_id HAVING COUNT(*) > 1) d WHERE NOT EXISTS (SELECT 1 FROM " + ATTEMPTS
                + " a WHERE a.job_id = d.job_id AND a.outcome = 'LEASE_EXPIRED')");
        report.check("chaos: duplicates only after a crash", unexplained == 0,
                unexplained + " unexplained");
        long gracefulExpired = count("SELECT COUNT(*) FROM " + ATTEMPTS + " WHERE outcome = "
                + "'LEASE_EXPIRED' AND worker_id LIKE '" + gracefulWorker + ":%'");
        report.check("chaos: graceful stop loses no lease", gracefulExpired == 0,
                gracefulWorker + ": " + gracefulExpired + " expired");
    }

    private void recurring() {
        checkTicks("recurring:lt-tick", Duration.ofSeconds(1));
        checkTicks("recurring:lt-code-tick", Duration.ofSeconds(2));
    }

    private void checkTicks(String correlation, Duration interval) {
        List<Instant> runs = jdbc.query("SELECT available_at FROM " + JOBS
                + " WHERE correlation_id = ? ORDER BY available_at", (rs, i) ->
                rs.getObject(1, LocalDateTime.class).toInstant(ZoneOffset.UTC), correlation);
        long distinct = runs.stream().distinct().count();
        report.check(correlation + ": one job per run", distinct == runs.size(),
                runs.size() + " jobs, " + (runs.size() - distinct) + " duplicates");
        if (runs.size() > 1) {
            long expected = Duration.between(runs.getFirst(), runs.getLast()).toMillis()
                    / interval.toMillis() + 1;
            double coverage = 100.0 * runs.size() / expected;
            String detail = String.format("%d of %d runs (%.1f%%); gaps are runs skipped "
                    + "while the previous one waited (overlap SKIP)", runs.size(), expected,
                    coverage);
            if (coverage >= 80) {
                report.check(correlation + ": runs on schedule", true, detail);
            } else {
                report.warn(correlation + ": runs on schedule", detail);
            }
        }
    }

    private void queries() {
        long rows = count("SELECT COUNT(*) FROM " + JOBS);
        report.metric("table size", rows + " jobs, " + count("SELECT COUNT(*) FROM "
                + ATTEMPTS) + " attempts");
        time("countByStatus", jobs::countByStatus);
        time("search: first page", () -> jobs.search(JobFilter.all(), null, 50));
        time("search: 20 pages deep", () -> {
            String cursor = null;
            for (int i = 0; i < 20; i++) {
                JobPage page = jobs.search(JobFilter.all(), cursor, 50);
                cursor = page.nextCursor();
            }
            return cursor;
        });
        time("search: status FAILED", () -> jobs.search(JobFilter.withStatus(JobStatus.FAILED),
                null, 50));
        time("search: job type lt-limited", () -> jobs.search(new JobFilter(Set.of(), null,
                "lt-limited", null), null, 50));
        time("search: queue limited", () -> jobs.search(new JobFilter(Set.of(), "limited", null,
                null), null, 50));
        time("search: correlation id", () -> jobs.search(new JobFilter(Set.of(), null, null,
                "permanent"), null, 50));
        JobId any = JobId.parse(jdbc.queryForObject("SELECT MAX(id) FROM " + JOBS
                + " WHERE correlation_id = 'recover'", String.class));
        time("job + attempts by id", () -> jobs.get(any).isPresent() && !jobs.getAttempts(any)
                .isEmpty());
        timeClaimQuery("claim query, idle");
    }

    private void retention() {
        Instant cutoff = Instant.now().plus(Duration.ofDays(1));
        for (JobStatus status : List.of(JobStatus.SUCCEEDED, JobStatus.FAILED,
                JobStatus.CANCELLED)) {
            long started = System.currentTimeMillis();
            long deleted = 0;
            int batch;
            do {
                batch = store.deleteFinished(status, cutoff, 500);
                deleted += batch;
            } while (batch > 0);
            report.metric("retention: " + status, deleted + " deleted, "
                    + rate(deleted, System.currentTimeMillis() - started));
        }
        long orphans = count("SELECT COUNT(*) FROM " + ATTEMPTS + " a WHERE NOT EXISTS "
                + "(SELECT 1 FROM " + JOBS + " j WHERE j.id = a.job_id)");
        report.check("retention: attempts deleted with their jobs", orphans == 0,
                orphans + " orphan attempts");
    }

    // ---- checks ------------------------------------------------------------------------------

    private void expectStatus(String correlation, Map<String, Long> expected) {
        Map<String, Long> actual = new TreeMap<>();
        jdbc.query("SELECT status, COUNT(*) FROM " + JOBS + " WHERE correlation_id = ? "
                + "GROUP BY status", rs -> {
                    actual.put(rs.getString(1), rs.getLong(2));
                }, correlation);
        report.check(correlation + ": final states", actual.equals(new TreeMap<>(expected)),
                actual.toString());
    }

    private void expectExactlyOnce(String correlation, String scenario) {
        long missing = count("SELECT COUNT(*) FROM " + JOBS + " j WHERE j.correlation_id = ? "
                + "AND j.status = 'SUCCEEDED' AND NOT EXISTS (SELECT 1 FROM lt_exec e WHERE "
                + "e.job_id = j.id)", correlation);
        long duplicates = count("SELECT COUNT(*) FROM (SELECT job_id FROM lt_exec WHERE "
                + "scenario = ? GROUP BY job_id HAVING COUNT(*) > 1) d", scenario);
        report.check(correlation + ": ran exactly once", missing == 0 && duplicates == 0,
                missing + " lost, " + duplicates + " duplicated");
    }

    private void expectAttempts(String correlation, long expected) {
        long actual = count("SELECT COUNT(*) FROM " + ATTEMPTS + " a JOIN " + JOBS
                + " j ON a.job_id = j.id WHERE j.correlation_id = ?", correlation);
        report.check(correlation + ": attempt history", actual == expected,
                actual + " of " + expected + " attempts recorded");
    }

    private void checkNotEarly() {
        Map<String, Long> availableAt = new HashMap<>();
        jdbc.query("SELECT id, available_at FROM " + JOBS + " WHERE correlation_id = "
                + "'scheduled'", rs -> {
                    availableAt.put(rs.getString(1), rs.getObject(2, LocalDateTime.class)
                            .toInstant(ZoneOffset.UTC).toEpochMilli());
                });
        AtomicInteger early = new AtomicInteger();
        jdbc.query("SELECT job_id, started_ms FROM lt_exec WHERE scenario = 'scheduled'", rs -> {
            Long due = availableAt.get(rs.getString(1));
            if (due != null && rs.getLong(2) < due - 5) {
                early.incrementAndGet();
            }
        });
        report.check("scheduled: none started early", early.get() == 0,
                early + " of " + availableAt.size() + " early");
    }

    private void checkQueueLimit(int limit) {
        Map<String, List<long[]>> intervals = new HashMap<>();
        jdbc.query("SELECT instance, started_ms, finished_ms FROM lt_exec WHERE scenario = "
                + "'limited'", rs -> {
                    intervals.computeIfAbsent(rs.getString(1), k -> new ArrayList<>())
                            .add(new long[] {rs.getLong(2), rs.getLong(3)});
                });
        Map<String, Integer> peaks = new TreeMap<>();
        intervals.forEach((instance, list) -> {
            List<long[]> events = new ArrayList<>();
            for (long[] interval : list) {
                events.add(new long[] {interval[0], 1});
                events.add(new long[] {interval[1], -1});
            }
            events.sort((a, b) -> a[0] != b[0] ? Long.compare(a[0], b[0])
                    : Long.compare(a[1], b[1]));
            int current = 0;
            int peak = 0;
            for (long[] event : events) {
                current += (int) event[1];
                peak = Math.max(peak, current);
            }
            peaks.put(instance, peak);
        });
        report.check("limited: at most " + limit + " at a time per instance",
                peaks.values().stream().allMatch(p -> p <= limit), "peaks " + peaks);
    }

    // ---- helpers -----------------------------------------------------------------------------

    private void awaitIdle(Duration timeout) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeout.toMillis();
        long lastSucceeded = -1;
        long lastTime = System.currentTimeMillis();
        while (true) {
            long open = count("SELECT COUNT(*) FROM " + JOBS + " WHERE status IN ('PENDING', "
                    + "'SCHEDULED', 'RETRYING', 'RUNNING') AND queue_name <> 'ticks'");
            if (open == 0) {
                return;
            }
            if (System.currentTimeMillis() > deadline) {
                throw new IllegalStateException(open + " jobs still open after " + timeout);
            }
            Map<JobStatus, Long> counts = jobs.countByStatus();
            long succeeded = counts.get(JobStatus.SUCCEEDED);
            long now = System.currentTimeMillis();
            String speed = lastSucceeded < 0 ? "" : ", " + rate(succeeded - lastSucceeded,
                    now - lastTime);
            log.info("open {} | {}{}", open, counts, speed);
            lastSucceeded = succeeded;
            lastTime = now;
            Thread.sleep(5000);
        }
    }

    private void runAll(List<Supplier<JobId>> tasks, int threads, String name)
            throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        AtomicInteger done = new AtomicInteger();
        try {
            List<Future<?>> futures = new ArrayList<>();
            int chunk = Math.max(1, tasks.size() / (threads * 4));
            for (int from = 0; from < tasks.size(); from += chunk) {
                List<Supplier<JobId>> part = tasks.subList(from,
                        Math.min(tasks.size(), from + chunk));
                futures.add(pool.submit(() -> {
                    for (Supplier<JobId> task : part) {
                        task.get();
                        int n = done.incrementAndGet();
                        if (n % 50_000 == 0) {
                            log.info("{}: {} of {} created", name, n, tasks.size());
                        }
                    }
                }));
            }
            for (Future<?> future : futures) {
                future.get();
            }
        } finally {
            pool.shutdown();
        }
    }

    private void timeClaimQuery(String name) {
        // Same shape as JdbcJobStore.claim: a window of 10 x 37 free slots, limit in the SQL.
        int window = 370;
        boolean oracle = Boolean.TRUE.equals(jdbc.execute((java.sql.Connection connection) ->
                connection.getMetaData().getDatabaseProductName().toLowerCase().contains("oracle")));
        String sql = "SELECT id, priority FROM " + JOBS + " WHERE status = "
                + "'PENDING' AND available_at <= ? AND attempt_count < max_attempts "
                + "AND queue_name NOT IN ('limited') ORDER BY priority DESC, available_at, id"
                + (oracle ? " FETCH FIRST " + window + " ROWS ONLY" : " LIMIT " + window);
        time(name, () -> jdbc.query(con -> {
            var ps = con.prepareStatement(sql);
            ps.setMaxRows(window);
            ps.setObject(1, LocalDateTime.now(ZoneOffset.UTC));
            return ps;
        }, (rs, i) -> rs.getString(1)).size());
    }

    private void time(String name, Supplier<?> query) {
        query.get(); // warm up
        long[] samples = new long[5];
        for (int i = 0; i < samples.length; i++) {
            long start = System.nanoTime();
            query.get();
            samples[i] = (System.nanoTime() - start) / 1_000_000;
        }
        java.util.Arrays.sort(samples);
        long median = samples[2];
        String detail = "median " + median + " ms (max " + samples[4] + " ms)";
        if (median > 1000) {
            report.warn("query: " + name, detail);
        } else {
            report.metric("query: " + name, detail);
        }
    }

    private Map<String, Long> perInstance(String scenario) {
        Map<String, Long> result = new TreeMap<>();
        jdbc.query("SELECT instance, COUNT(*) FROM lt_exec WHERE scenario = ? GROUP BY instance",
                rs -> {
                    result.put(rs.getString(1), rs.getLong(2));
                }, scenario);
        return result;
    }

    /** Ticks recorded so far; 0 while no worker has created {@code lt_exec} yet. */
    private long ticks() {
        try {
            return count("SELECT COUNT(*) FROM lt_exec WHERE scenario = 'tick'");
        } catch (org.springframework.dao.DataAccessException tableNotThereYet) {
            return 0;
        }
    }

    private long count(String sql, Object... args) {
        Long value = jdbc.queryForObject(sql, Long.class, args);
        return value != null ? value : 0;
    }

    private static void repeat(List<Supplier<JobId>> tasks, int times, Supplier<JobId> task) {
        for (int i = 0; i < times; i++) {
            tasks.add(task);
        }
    }

    private static String rate(long count, long millis) {
        return String.format("%.0f/s", count * 1000.0 / Math.max(1, millis));
    }

    private static String seconds(long millis) {
        return String.format("%.1fs", millis / 1000.0);
    }
}
