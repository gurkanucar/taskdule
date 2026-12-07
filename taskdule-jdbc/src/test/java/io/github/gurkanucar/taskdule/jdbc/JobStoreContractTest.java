package io.github.gurkanucar.taskdule.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import io.github.gurkanucar.taskdule.core.client.DefaultJobs;
import io.github.gurkanucar.taskdule.core.client.JobDefaults;
import io.github.gurkanucar.taskdule.core.job.AttemptOutcome;
import io.github.gurkanucar.taskdule.core.job.JobAttempt;
import io.github.gurkanucar.taskdule.core.job.JobFilter;
import io.github.gurkanucar.taskdule.core.job.JobId;
import io.github.gurkanucar.taskdule.core.job.JobInfo;
import io.github.gurkanucar.taskdule.core.job.JobPage;
import io.github.gurkanucar.taskdule.core.job.JobStatus;
import io.github.gurkanucar.taskdule.core.recurring.DefaultRecurringJobs;
import io.github.gurkanucar.taskdule.core.recurring.MisfirePolicy;
import io.github.gurkanucar.taskdule.core.recurring.OverlapPolicy;
import io.github.gurkanucar.taskdule.core.recurring.RecurringJobDefinition;
import io.github.gurkanucar.taskdule.core.recurring.RecurringJobProcessor;
import io.github.gurkanucar.taskdule.core.storage.ClaimRequest;
import io.github.gurkanucar.taskdule.core.storage.DuplicateJobException;
import io.github.gurkanucar.taskdule.core.storage.NewJob;
import io.github.gurkanucar.taskdule.core.storage.RecurringJobRecord;
import io.github.gurkanucar.taskdule.core.storage.StoredJob;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The behaviour every database must show. Each supported database has a subclass.
 */
abstract class JobStoreContractTest {

    static final String PREFIX = "tdtest_";
    static final Instant NOW = Instant.parse("2026-01-01T10:00:00.123456Z");

    ConnectionProvider connections;
    JdbcJobStore store;
    JdbcRecurringJobStore recurringStore;

    abstract DataSource dataSource();

    @BeforeEach
    void setUp() {
        connections = new DataSourceConnectionProvider(dataSource());
        JdbcSchema.initialize(connections, PREFIX);
        connections.execute(connection -> {
            try (Statement statement = connection.createStatement()) {
                statement.executeUpdate("DELETE FROM " + JdbcSchema.jobsTable(PREFIX));
                statement.executeUpdate("DELETE FROM " + JdbcSchema.attemptsTable(PREFIX));
                statement.executeUpdate("DELETE FROM " + JdbcSchema.recurringTable(PREFIX));
            }
            return null;
        });
        store = new JdbcJobStore(connections, PREFIX);
        recurringStore = new JdbcRecurringJobStore(connections, PREFIX);
    }

    @Test
    void insertsAndReadsBackAllFields() {
        String largePayload = "{\"text\":\"" + "x".repeat(200_000) + "\"}";
        NewJob job = new NewJob(JobId.random(), "send-email", "Welcome mail", largePayload,
                JobStatus.SCHEDULED, "notifications", 7, 3, "send-email:42", "order-42",
                NOW.plusSeconds(60), NOW, Duration.ofSeconds(90));
        store.insert(job);

        StoredJob stored = store.find(job.id()).orElseThrow();
        assertThat(stored.jobType()).isEqualTo("send-email");
        assertThat(stored.name()).isEqualTo("Welcome mail");
        assertThat(stored.payload()).isEqualTo(largePayload);
        assertThat(stored.result()).isNull();
        assertThat(stored.status()).isEqualTo(JobStatus.SCHEDULED);
        assertThat(stored.queue()).isEqualTo("notifications");
        assertThat(stored.priority()).isEqualTo(7);
        assertThat(stored.attemptCount()).isZero();
        assertThat(stored.maxAttempts()).isEqualTo(3);
        assertThat(stored.idempotencyKey()).isEqualTo("send-email:42");
        assertThat(stored.correlationId()).isEqualTo("order-42");
        assertThat(stored.availableAt()).isEqualTo(NOW.plusSeconds(60));
        assertThat(stored.createdAt()).isEqualTo(NOW);
        assertThat(stored.timeout()).isEqualTo(Duration.ofSeconds(90));
        assertThat(stored.executionToken()).isNull();
        assertThat(store.find(JobId.random())).isEmpty();
    }

    @Test
    void rejectsDuplicateIdempotencyKeys() {
        NewJob first = pending("job", "key-1");
        store.insert(first);
        store.insert(pending("job", null));
        store.insert(pending("job", null));

        assertThatThrownBy(() -> store.insert(pending("job", "key-1")))
                .isInstanceOf(DuplicateJobException.class);
        assertThat(store.findIdByIdempotencyKey("key-1")).contains(first.id());
        assertThat(store.findIdByIdempotencyKey("other")).isEmpty();
    }

    @Test
    void claimsOnlyDueJobsFromRequestedQueuesByPriority() {
        NewJob low = pendingIn("a", 0);
        NewJob high = pendingIn("a", 10);
        NewJob otherQueue = pendingIn("b", 100);
        NewJob future = new NewJob(JobId.random(), "job", null, null, JobStatus.SCHEDULED, "a",
                50, 3, null, null, NOW.plusSeconds(10), NOW, null);
        List.of(low, high, otherQueue, future).forEach(store::insert);

        List<StoredJob> claimed = store.claim(claim(Set.of("a"), 10));

        assertThat(claimed).extracting(StoredJob::id).containsExactly(high.id(), low.id());
        StoredJob first = claimed.getFirst();
        assertThat(first.status()).isEqualTo(JobStatus.RUNNING);
        assertThat(first.attemptCount()).isEqualTo(1);
        assertThat(first.leaseOwner()).isEqualTo("worker-1");
        assertThat(first.leaseUntil()).isEqualTo(NOW.plusSeconds(60));
        assertThat(first.executionToken()).isNotNull();
        assertThat(first.startedAt()).isEqualTo(NOW);

        assertThat(store.claim(claim(Set.of("a"), 10))).isEmpty();
        assertThat(store.claim(claim(Set.of(), 10))).extracting(StoredJob::id)
                .containsExactly(otherQueue.id());
    }

    @Test
    void respectsTheClaimLimit() {
        for (int i = 0; i < 5; i++) {
            store.insert(pending("job", null));
        }
        assertThat(store.claim(claim(Set.of(), 2))).hasSize(2);
        assertThat(store.claim(claim(Set.of(), 10))).hasSize(3);
    }

    @Test
    void concurrentWorkersNeverClaimTheSameJob() throws Exception {
        int jobs = 60;
        for (int i = 0; i < jobs; i++) {
            store.insert(pending("job", null));
        }
        int workers = 8;
        ExecutorService pool = Executors.newFixedThreadPool(workers);
        try {
            List<Callable<List<JobId>>> tasks = new ArrayList<>();
            for (int w = 0; w < workers; w++) {
                String workerId = "worker-" + w;
                tasks.add(() -> {
                    List<JobId> mine = new ArrayList<>();
                    for (int round = 0; round < 50; round++) {
                        List<StoredJob> claimed = store.claim(new ClaimRequest(workerId,
                                Set.of(), 3, NOW, NOW.plusSeconds(60)));
                        claimed.forEach(job -> mine.add(job.id()));
                    }
                    return mine;
                });
            }
            List<JobId> all = Collections.synchronizedList(new ArrayList<>());
            for (Future<List<JobId>> result : pool.invokeAll(tasks)) {
                all.addAll(result.get());
            }
            assertThat(all).hasSize(jobs);
            assertThat(new HashSet<>(all)).hasSize(jobs);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void completesOnlyWithTheCurrentExecutionToken() {
        store.insert(pending("job", null));
        StoredJob running = store.claim(claim(Set.of(), 1)).getFirst();
        UUID token = running.executionToken();

        assertThat(store.markSucceeded(running.id(), UUID.randomUUID(), "{}", NOW)).isFalse();
        assertThat(store.renewLease(running.id(), UUID.randomUUID(), NOW, NOW)).isFalse();
        assertThat(store.renewLease(running.id(), token, NOW.plusSeconds(120), NOW)).isTrue();
        assertThat(store.markSucceeded(running.id(), token, "{\"ok\":true}", NOW.plusSeconds(5)))
                .isTrue();
        assertThat(store.markFailed(running.id(), token, "late", NOW)).isFalse();

        StoredJob done = store.find(running.id()).orElseThrow();
        assertThat(done.status()).isEqualTo(JobStatus.SUCCEEDED);
        assertThat(done.result()).isEqualTo("{\"ok\":true}");
        assertThat(done.completedAt()).isEqualTo(NOW.plusSeconds(5));
        assertThat(done.executionToken()).isNull();
        assertThat(done.leaseOwner()).isNull();
    }

    @Test
    void retriesAndDefersWithCorrectAttemptCounting() {
        store.insert(pending("job", null));
        StoredJob first = store.claim(claim(Set.of(), 1)).getFirst();
        assertThat(store.markForRetry(first.id(), first.executionToken(), NOW.plusSeconds(30),
                "boom", true, NOW)).isTrue();

        StoredJob waiting = store.find(first.id()).orElseThrow();
        assertThat(waiting.status()).isEqualTo(JobStatus.RETRYING);
        assertThat(waiting.attemptCount()).isEqualTo(1);
        assertThat(waiting.lastError()).isEqualTo("boom");
        assertThat(store.claim(claim(Set.of(), 1))).isEmpty();

        Instant later = NOW.plusSeconds(31);
        StoredJob second = store.claim(new ClaimRequest("w", Set.of(), 1, later,
                later.plusSeconds(60))).getFirst();
        assertThat(second.attemptCount()).isEqualTo(2);
        store.markForRetry(second.id(), second.executionToken(), later, "rate limited", false,
                later);
        assertThat(store.find(first.id()).orElseThrow().attemptCount()).isEqualTo(1);

        Instant last = later.plusSeconds(1);
        StoredJob third = store.claim(new ClaimRequest("w", Set.of(), 1, last,
                last.plusSeconds(60))).getFirst();
        assertThat(store.markSucceeded(third.id(), third.executionToken(), null, last)).isTrue();
        assertThat(store.find(first.id()).orElseThrow().lastError()).isNull();
    }

    @Test
    void doesNotClaimJobsWithoutAttemptsLeft() {
        store.insert(new NewJob(JobId.random(), "job", null, null, JobStatus.PENDING, "default",
                0, 1, null, null, NOW, NOW, null));
        StoredJob job = store.claim(claim(Set.of(), 1)).getFirst();
        store.markForRetry(job.id(), job.executionToken(), NOW, "boom", true, NOW);

        assertThat(store.claim(claim(Set.of(), 1))).isEmpty();
    }

    @Test
    void recoversExpiredLeases() {
        NewJob retryable = pending("job", null);
        NewJob lastAttempt = new NewJob(JobId.random(), "job", null, null, JobStatus.PENDING,
                "default", 0, 1, null, null, NOW, NOW, null);
        store.insert(retryable);
        store.insert(lastAttempt);
        List<StoredJob> claimed = store.claim(claim(Set.of(), 2));
        assertThat(claimed).hasSize(2);

        assertThat(store.recoverExpiredLeases(NOW.plusSeconds(59))).isZero();
        assertThat(store.recoverExpiredLeases(NOW.plusSeconds(61))).isEqualTo(2);

        StoredJob recovered = store.find(retryable.id()).orElseThrow();
        assertThat(recovered.status()).isEqualTo(JobStatus.RETRYING);
        assertThat(recovered.executionToken()).isNull();
        assertThat(recovered.lastError()).contains("worker-1");
        assertThat(store.find(lastAttempt.id()).orElseThrow().status())
                .isEqualTo(JobStatus.FAILED);

        // The old worker can no longer report an outcome.
        StoredJob stale = claimed.stream().filter(j -> j.id().equals(retryable.id()))
                .findFirst().orElseThrow();
        assertThat(store.markSucceeded(stale.id(), stale.executionToken(), null, NOW)).isFalse();
    }

    @Test
    void cancelsRequeuesAndDeletes() {
        NewJob job = pending("job", null);
        store.insert(job);

        assertThat(store.requeue(job.id(), NOW)).isFalse();
        assertThat(store.cancel(job.id(), NOW)).isTrue();
        assertThat(store.find(job.id()).orElseThrow().status()).isEqualTo(JobStatus.CANCELLED);
        assertThat(store.claim(claim(Set.of(), 1))).isEmpty();

        assertThat(store.requeue(job.id(), NOW)).isTrue();
        StoredJob running = store.claim(claim(Set.of(), 1)).getFirst();
        assertThat(store.delete(job.id())).isFalse();

        // Cancelling a running job releases it; its worker can no longer renew or report.
        assertThat(store.cancel(job.id(), NOW)).isTrue();
        assertThat(store.renewLease(job.id(), running.executionToken(), NOW, NOW)).isFalse();
        assertThat(store.markFailed(running.id(), running.executionToken(), "boom", NOW))
                .isFalse();
        StoredJob cancelled = store.find(job.id()).orElseThrow();
        assertThat(cancelled.status()).isEqualTo(JobStatus.CANCELLED);
        assertThat(cancelled.executionToken()).isNull();
        assertThat(store.cancel(job.id(), NOW)).isFalse();
        assertThat(store.delete(job.id())).isTrue();
        assertThat(store.find(job.id())).isEmpty();
    }

    @Test
    void claimSkipsExcludedQueues() {
        NewJob reports = pendingIn("reports", 0);
        NewJob mail = pendingIn("mail", 0);
        store.insert(reports);
        store.insert(mail);

        List<StoredJob> claimed = store.claim(new ClaimRequest("w", Set.of(), Set.of("reports"),
                10, NOW, NOW.plusSeconds(60)));
        assertThat(claimed).extracting(StoredJob::id).containsExactly(mail.id());
    }

    @Test
    void recordsAttemptsAndRecoveryHistory() {
        NewJob job = pending("job", null);
        store.insert(job);
        StoredJob first = store.claim(claim(Set.of(), 1)).getFirst();
        store.markForRetry(first.id(), first.executionToken(), NOW, "boom", true, NOW);
        store.recordAttempt(new JobAttempt(job.id(), 1, "worker-1", NOW, NOW.plusSeconds(1),
                AttemptOutcome.RETRY_SCHEDULED, "boom"));
        store.claim(claim(Set.of(), 1));
        store.recoverExpiredLeases(NOW.plusSeconds(120));

        List<JobAttempt> attempts = store.findAttempts(job.id());
        assertThat(attempts).extracting(JobAttempt::outcome)
                .containsExactly(AttemptOutcome.RETRY_SCHEDULED, AttemptOutcome.LEASE_EXPIRED);
        assertThat(attempts).extracting(JobAttempt::attempt).containsExactly(1, 2);
        assertThat(attempts.getFirst().startedAt()).isEqualTo(NOW);
        assertThat(attempts.getLast().workerId()).isEqualTo("worker-1");

        store.markFailed(first.id(), first.executionToken(), "x", NOW); // no-op, not running
        store.cancel(job.id(), NOW);
        assertThat(store.delete(job.id())).isTrue();
        assertThat(store.findAttempts(job.id())).isEmpty();
    }

    @Test
    void pagesThroughJobsCreatedAtTheSameInstantWithoutGapsOrRepeats() {
        DefaultJobs client = new DefaultJobs(store, new StringSerializer(),
                Clock.fixed(NOW, ZoneOffset.UTC), JobDefaults.defaults());
        Set<JobId> inserted = new java.util.HashSet<>();
        for (int i = 0; i < 11; i++) {
            // Three timestamps, several jobs each, so page boundaries fall inside a timestamp.
            NewJob job = new NewJob(JobId.random(), "job", null, "{}", JobStatus.PENDING,
                    "default", 0, 3, null, null, NOW, NOW.plusSeconds(i % 3), null);
            store.insert(job);
            inserted.add(job.id());
        }

        List<JobId> seen = new ArrayList<>();
        String cursor = null;
        do {
            JobPage page = client.search(JobFilter.all(), cursor, 4);
            page.jobs().forEach(job -> seen.add(job.id()));
            cursor = page.nextCursor();
        } while (cursor != null);

        assertThat(seen).doesNotHaveDuplicates().containsExactlyInAnyOrderElementsOf(inserted);
    }

    @Test
    void searchesNewestFirstWithKeysetPaging() {
        DefaultJobs client = new DefaultJobs(store, new StringSerializer(),
                Clock.fixed(NOW, ZoneOffset.UTC), JobDefaults.defaults());
        List<JobId> ids = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            NewJob job = new NewJob(JobId.random(), i % 2 == 0 ? "even" : "odd", null, "{}",
                    JobStatus.PENDING, "default", 0, 3, null, "corr-" + (i % 3),
                    NOW, NOW.plusSeconds(i), null);
            store.insert(job);
            ids.add(job.id());
        }
        store.cancel(ids.get(6), NOW);

        JobPage first = client.search(JobFilter.all(), null, 3);
        assertThat(first.jobs()).extracting(JobInfo::id)
                .containsExactly(ids.get(6), ids.get(5), ids.get(4));
        assertThat(first.jobs().getFirst().serializedPayload()).isNull();
        JobPage second = client.search(JobFilter.all(), first.nextCursor(), 3);
        assertThat(second.jobs()).extracting(JobInfo::id)
                .containsExactly(ids.get(3), ids.get(2), ids.get(1));
        JobPage last = client.search(JobFilter.all(), second.nextCursor(), 3);
        assertThat(last.jobs()).extracting(JobInfo::id).containsExactly(ids.get(0));
        assertThat(last.nextCursor()).isNull();

        assertThat(client.search(new JobFilter(Set.of(JobStatus.PENDING), null, "even", null),
                null, 10).jobs()).extracting(JobInfo::id)
                .containsExactly(ids.get(4), ids.get(2), ids.get(0));
        assertThat(client.search(new JobFilter(Set.of(), null, null, "corr-1"), null, 10)
                .jobs()).hasSize(2);

        assertThat(client.countByStatus()).containsEntry(JobStatus.PENDING, 6L)
                .containsEntry(JobStatus.CANCELLED, 1L).containsEntry(JobStatus.FAILED, 0L);
    }

    @Test
    void deletesOnlyOldFinishedJobs() {
        NewJob old = pending("job", null);
        NewJob recent = pending("job", null);
        NewJob waiting = pending("job", null);
        List.of(old, recent, waiting).forEach(store::insert);
        store.cancel(old.id(), NOW.minus(Duration.ofDays(10)));
        store.cancel(recent.id(), NOW);

        assertThat(store.deleteFinished(JobStatus.CANCELLED, NOW.minus(Duration.ofDays(7)), 100))
                .isEqualTo(1);
        assertThat(store.find(old.id())).isEmpty();
        assertThat(store.find(recent.id())).isPresent();
        assertThat(store.find(waiting.id())).isPresent();
    }

    @Test
    void storesRecurringJobsWithOptimisticUpdates() {
        RecurringJobRecord record = new RecurringJobRecord("daily", "report", "payload",
                "0 0 8 * * *", "Europe/Istanbul", MisfirePolicy.SKIP, OverlapPolicy.QUEUE,
                false, NOW.plusSeconds(60), null, null, 0, NOW, NOW);
        assertThat(recurringStore.insert(record)).isTrue();
        assertThat(recurringStore.insert(record)).isFalse();
        assertThat(recurringStore.find("daily")).contains(record);

        assertThat(recurringStore.findDue(NOW, 10)).isEmpty();
        assertThat(recurringStore.findDue(NOW.plusSeconds(60), 10)).containsExactly(record);

        JobId jobId = JobId.random();
        RecurringJobRecord advanced = record.withNextRun(NOW.plusSeconds(120),
                NOW.plusSeconds(60), jobId, NOW);
        assertThat(recurringStore.update(advanced, 0)).isTrue();
        assertThat(recurringStore.update(advanced, 0)).isFalse();
        assertThat(recurringStore.find("daily").orElseThrow().lastJobId()).isEqualTo(jobId);

        RecurringJobRecord paused = advanced.withPaused(true, advanced.nextRunAt(), NOW);
        assertThat(recurringStore.update(paused, 1)).isTrue();
        assertThat(recurringStore.findDue(NOW.plusSeconds(500), 10)).isEmpty();
        assertThat(recurringStore.findAll()).hasSize(1);
        assertThat(recurringStore.delete("daily")).isTrue();
        assertThat(recurringStore.find("daily")).isEmpty();
    }

    @Test
    void recurringJobsFireOncePerRunAcrossInstances() throws Exception {
        Instant registeredAt = Instant.parse("2026-01-01T07:00:00Z");
        manager(registeredAt).register(RecurringJobDefinition.builder("hourly", "report")
                .cron("0 0 * * * *").payload("p").build());
        assertThat(recurringStore.find("hourly").orElseThrow().nextRunAt())
                .isEqualTo("2026-01-01T08:00:00Z");

        // Two instances process the same due run at the same moment.
        Instant at = Instant.parse("2026-01-01T08:00:01Z");
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<?>> runs = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                runs.add(pool.submit(() -> processor().run(at)));
            }
            for (Future<?> run : runs) {
                run.get();
            }
        } finally {
            pool.shutdownNow();
        }
        List<StoredJob> jobs = store.search(JobFilter.all(), null, null, 10);
        assertThat(jobs).hasSize(1);
        assertThat(jobs.getFirst().jobType()).isEqualTo("report");
        assertThat(jobs.getFirst().payload()).isEqualTo("p");
        assertThat(jobs.getFirst().availableAt()).isEqualTo("2026-01-01T08:00:00Z");
        RecurringJobRecord after = recurringStore.find("hourly").orElseThrow();
        assertThat(after.nextRunAt()).isEqualTo("2026-01-01T09:00:00Z");
        assertThat(after.lastJobId()).isEqualTo(jobs.getFirst().id());

        // Registering the same definition again changes nothing.
        manager(at).register(RecurringJobDefinition.builder("hourly", "report")
                .cron("0 0 * * * *").payload("p").build());
        assertThat(recurringStore.find("hourly").orElseThrow().lockVersion())
                .isEqualTo(after.lockVersion());
    }

    @Test
    void appliesMisfirePolicies() {
        Instant start = Instant.parse("2026-01-01T07:30:00Z");
        Instant threeHoursLate = Instant.parse("2026-01-01T10:30:00Z");
        for (MisfirePolicy policy : MisfirePolicy.values()) {
            manager(start).register(RecurringJobDefinition.builder(policy.name(), "job")
                    .cron("0 0 * * * *").misfirePolicy(policy)
                    .overlapPolicy(OverlapPolicy.ALLOW).build());
        }
        processor().run(threeHoursLate);

        assertThat(jobsOf(MisfirePolicy.SKIP)).isEmpty();
        assertThat(jobsOf(MisfirePolicy.FIRE_ONCE)).extracting(StoredJob::availableAt)
                .containsExactly(Instant.parse("2026-01-01T10:00:00Z"));
        assertThat(jobsOf(MisfirePolicy.CATCH_UP)).hasSize(3);
        for (MisfirePolicy policy : MisfirePolicy.values()) {
            assertThat(recurringStore.find(policy.name()).orElseThrow().nextRunAt())
                    .isEqualTo("2026-01-01T11:00:00Z");
        }
        // On time (within a minute) even SKIP fires.
        processor().run(Instant.parse("2026-01-01T11:00:30Z"));
        assertThat(jobsOf(MisfirePolicy.SKIP)).hasSize(1);
    }

    @Test
    void appliesOverlapPolicies() {
        Instant start = Instant.parse("2026-01-01T07:30:00Z");
        manager(start).register(RecurringJobDefinition.builder("skip", "job")
                .cron("0 0 * * * *").overlapPolicy(OverlapPolicy.SKIP).build());
        manager(start).register(RecurringJobDefinition.builder("queue", "job")
                .cron("0 0 * * * *").overlapPolicy(OverlapPolicy.QUEUE).build());
        processor().run(Instant.parse("2026-01-01T08:00:01Z"));
        assertThat(store.search(JobFilter.all(), null, null, 10)).hasSize(2);

        // The 08:00 jobs are still pending at 09:00.
        processor().run(Instant.parse("2026-01-01T09:00:01Z"));
        assertThat(store.search(JobFilter.all(), null, null, 10)).hasSize(2);
        assertThat(recurringStore.find("skip").orElseThrow().nextRunAt())
                .isEqualTo("2026-01-01T10:00:00Z");
        assertThat(recurringStore.find("queue").orElseThrow().nextRunAt())
                .isEqualTo("2026-01-01T09:00:00Z");

        // Once the queued job's predecessor finishes, the waiting run is created.
        JobId previous = recurringStore.find("queue").orElseThrow().lastJobId();
        store.cancel(previous, NOW);
        processor().run(Instant.parse("2026-01-01T09:00:20Z"));
        assertThat(store.search(new JobFilter(Set.of(), null, null, "recurring:queue"), null,
                null, 10)).hasSize(2);
    }

    private List<StoredJob> jobsOf(MisfirePolicy policy) {
        return store.search(new JobFilter(Set.of(), null, null, "recurring:" + policy.name()),
                null, null, 100);
    }

    private DefaultRecurringJobs manager(Instant now) {
        Clock clock = Clock.fixed(now, ZoneOffset.UTC);
        return new DefaultRecurringJobs(recurringStore, new DefaultJobs(store,
                new StringSerializer(), clock, JobDefaults.defaults()), new StringSerializer(),
                clock);
    }

    private RecurringJobProcessor processor() {
        return new RecurringJobProcessor(recurringStore, new DefaultJobs(store,
                new StringSerializer(), Clock.systemUTC(), JobDefaults.defaults()),
                Duration.ofSeconds(5));
    }

    @Test
    void initializeIsSafeWhenInstancesStartTogether() throws Exception {
        JdbcSchema.drop(connections, PREFIX);
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Boolean>> results = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    return JdbcSchema.initialize(connections, PREFIX);
                }));
            }
            start.countDown();
            for (Future<Boolean> result : results) {
                result.get(); // throws if any instance failed
            }
        } finally {
            pool.shutdownNow();
        }
        JdbcSchema.validate(connections, PREFIX);
        store.insert(pending("job", null));
    }

    @Test
    void validateNamesWhatIsMissing() {
        JdbcSchema.drop(connections, PREFIX);
        assertThatThrownBy(() -> JdbcSchema.validate(connections, PREFIX))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(JdbcSchema.jobsTable(PREFIX))
                .hasMessageContaining(JdbcSchema.SCRIPTS);
        JdbcSchema.initialize(connections, PREFIX);
    }

    @Test
    void initializeIsIdempotent() {
        assertThat(JdbcSchema.initialize(connections, PREFIX)).isFalse();
    }

    static NewJob pending(String type, String idempotencyKey) {
        return new NewJob(JobId.random(), type, null, "{}", JobStatus.PENDING, "default", 0, 3,
                idempotencyKey, null, NOW, NOW, null);
    }

    static NewJob pendingIn(String queue, int priority) {
        return new NewJob(JobId.random(), "job", null, null, JobStatus.PENDING, queue, priority,
                3, null, null, NOW.minus(Duration.ofSeconds(1)), NOW, null);
    }

    static ClaimRequest claim(Set<String> queues, int limit) {
        return new ClaimRequest("worker-1", queues, limit, NOW, NOW.plusSeconds(60));
    }
}
