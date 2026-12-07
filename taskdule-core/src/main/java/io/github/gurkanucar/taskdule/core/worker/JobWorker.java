package io.github.gurkanucar.taskdule.core.worker;

import io.github.gurkanucar.taskdule.core.job.AttemptOutcome;
import io.github.gurkanucar.taskdule.core.job.JobArguments;
import io.github.gurkanucar.taskdule.core.job.JobAttempt;
import io.github.gurkanucar.taskdule.core.job.JobHandler;
import io.github.gurkanucar.taskdule.core.retry.NonRetryableJobException;
import io.github.gurkanucar.taskdule.core.retry.RetryAction;
import io.github.gurkanucar.taskdule.core.retry.RetryDecision;
import io.github.gurkanucar.taskdule.core.retry.RetryPolicy;
import io.github.gurkanucar.taskdule.core.serialization.JobSerializer;
import io.github.gurkanucar.taskdule.core.storage.ClaimRequest;
import io.github.gurkanucar.taskdule.core.storage.JobStore;
import io.github.gurkanucar.taskdule.core.storage.StoredJob;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.Type;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Finds due jobs in the {@link JobStore} and runs them.
 *
 * <ul>
 *   <li><b>Polling:</b> every {@code pollInterval}, claims as many jobs as there are free slots,
 *   respecting per-queue limits. Claiming is atomic in the store, so any number of servers can
 *   share one database.</li>
 *   <li><b>Execution:</b> each job runs on its own virtual thread; at most {@code concurrency}
 *   at a time. No database transaction is held open while a job runs.</li>
 *   <li><b>Heartbeat:</b> leases of running jobs are renewed every {@code heartbeatInterval}. If
 *   a renewal fails (the job was cancelled or taken over by another worker) the job's thread is
 *   interrupted.</li>
 *   <li><b>Timeout:</b> a job running longer than its timeout is interrupted and the attempt
 *   fails. If it ignores the interrupt its lease is no longer renewed, so it is released to
 *   another attempt when the lease expires: no job holds its slot in the database forever.</li>
 *   <li><b>Recovery:</b> every {@code recoveryInterval}, jobs whose lease expired (their worker
 *   crashed) are released for another attempt.</li>
 *   <li><b>Maintenance:</b> {@link MaintenanceTask}s such as recurring jobs and retention run
 *   at their own intervals.</li>
 * </ul>
 */
public final class JobWorker implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(JobWorker.class);
    private static final int MAX_ERROR_LENGTH = 4000;
    private static final Duration MISSING_HANDLER_DELAY = Duration.ofMinutes(1);

    private final JobStore store;
    private final JobHandlerRegistry registry;
    private final JobSerializer serializer;
    private final RetryPolicy retryPolicy;
    private final Clock clock;
    private final WorkerSettings settings;
    private final List<MaintenanceTask> maintenanceTasks;

    private final Semaphore slots;
    private final Map<String, Semaphore> queueSlots = new LinkedHashMap<>();
    private final Map<UUID, RunningJob> running = new ConcurrentHashMap<>();
    private final AtomicBoolean started = new AtomicBoolean();
    // Polls never overlap: permits counted as free by a poll stay free until it dispatches.
    private final ReentrantLock pollLock = new ReentrantLock();
    private final AtomicBoolean pollRequested = new AtomicBoolean();
    private volatile boolean pollAgain;
    private final int refillThreshold;
    // The last poll found work: more is probably waiting, so freed slots are refilled at once.
    private volatile boolean backlog;
    private volatile boolean accepting;
    private @Nullable ScheduledExecutorService scheduler;
    private @Nullable ExecutorService workers;

    public JobWorker(JobStore store, JobHandlerRegistry registry,
            JobSerializer serializer, RetryPolicy retryPolicy, Clock clock,
            WorkerSettings settings) {
        this(store, registry, serializer, retryPolicy, clock, settings, List.of());
    }

    public JobWorker(JobStore store, JobHandlerRegistry registry,
            JobSerializer serializer, RetryPolicy retryPolicy, Clock clock,
            WorkerSettings settings, List<MaintenanceTask> maintenanceTasks) {
        this.store = Objects.requireNonNull(store, "store");
        this.registry = Objects.requireNonNull(registry, "registry");
        this.serializer = Objects.requireNonNull(serializer, "serializer");
        this.retryPolicy = Objects.requireNonNull(retryPolicy, "retryPolicy");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.maintenanceTasks = List.copyOf(maintenanceTasks);
        this.slots = new Semaphore(settings.concurrency());
        this.refillThreshold = Math.max(1, settings.concurrency() / 4);
        settings.queueConcurrency().entrySet().stream()
                .filter(e -> settings.queues().isEmpty()
                        || settings.queues().contains(e.getKey()))
                .sorted(Map.Entry.comparingByKey())
                .forEach(e -> queueSlots.put(e.getKey(), new Semaphore(e.getValue())));
    }

    public void start() {
        if (!started.compareAndSet(false, true)) {
            throw new IllegalStateException("Already started");
        }
        registry.seal();
        AtomicInteger threadNumber = new AtomicInteger();
        ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(4, runnable -> {
            Thread thread = new Thread(runnable,
                    "taskdule-scheduler-" + threadNumber.incrementAndGet());
            thread.setDaemon(false);
            return thread;
        });
        this.workers = Executors.newThreadPerTaskExecutor(
                Thread.ofVirtual().name("taskdule-worker-", 0).factory());
        this.scheduler = scheduler;
        this.accepting = true;

        scheduler.scheduleWithFixedDelay(this::pollSafely, 0,
                settings.pollInterval().toMillis(), TimeUnit.MILLISECONDS);
        scheduler.scheduleWithFixedDelay(this::heartbeatSafely,
                settings.heartbeatInterval().toMillis(), settings.heartbeatInterval().toMillis(),
                TimeUnit.MILLISECONDS);
        scheduler.scheduleWithFixedDelay(this::recoverSafely, 0,
                settings.recoveryInterval().toMillis(), TimeUnit.MILLISECONDS);
        for (MaintenanceTask task : maintenanceTasks) {
            scheduler.scheduleWithFixedDelay(() -> runSafely(task), 0,
                    task.interval().toMillis(), TimeUnit.MILLISECONDS);
        }
        log.info("Taskdule worker {} started (concurrency={}, queues={}, queue limits={}, "
                        + "handlers={})", settings.workerId(), settings.concurrency(),
                settings.queues().isEmpty() ? "all" : settings.queues(),
                settings.queueConcurrency(),
                registry.all().stream().map(RegisteredHandler::jobType).sorted().toList());
    }

    /**
     * Stops taking new jobs, waits up to {@code shutdownTimeout} for running jobs, then interrupts
     * the rest. Interrupted jobs keep their lease until it expires and are then recovered.
     */
    public void stop() {
        if (!started.get() || !accepting) {
            return;
        }
        accepting = false;
        ExecutorService workers = Objects.requireNonNull(this.workers);
        ScheduledExecutorService scheduler = Objects.requireNonNull(this.scheduler);
        log.info("Taskdule worker {} stopping, waiting for {} running job(s)",
                settings.workerId(), running.size());
        workers.shutdown();
        try {
            // The scheduler keeps renewing leases while jobs finish.
            if (!workers.awaitTermination(settings.shutdownTimeout().toMillis(),
                    TimeUnit.MILLISECONDS)) {
                log.warn("Taskdule worker {}: {} job(s) still running after {}, interrupting",
                        settings.workerId(), running.size(), settings.shutdownTimeout());
                running.values().forEach(job -> {
                    job.context().requestCancellation();
                    job.interrupt();
                });
                if (!workers.awaitTermination(5, TimeUnit.SECONDS)) {
                    workers.shutdownNow();
                }
            }
        } catch (InterruptedException e) {
            workers.shutdownNow();
            Thread.currentThread().interrupt();
        } finally {
            scheduler.shutdownNow();
        }
        log.info("Taskdule worker {} stopped", settings.workerId());
    }

    @Override
    public void close() {
        stop();
    }

    public boolean isRunning() {
        return started.get() && accepting;
    }

    public WorkerSettings settings() {
        return settings;
    }

    // ---- polling -----------------------------------------------------------------------------

    private void pollSafely() {
        // Never wait for the lock: the scheduler threads also run heartbeats and timeouts, which
        // must not starve behind a slow poll. A poll requested meanwhile runs right after.
        if (!pollLock.tryLock()) {
            pollAgain = true;
            return;
        }
        try {
            do {
                pollAgain = false;
                poll();
            } while (pollAgain && accepting && slots.availablePermits() > 0);
        } catch (RuntimeException e) {
            backlog = false;
            log.warn("Taskdule poll failed, retrying in {}", settings.pollInterval(), e);
        } finally {
            pollLock.unlock();
        }
    }

    /**
     * Called when a job finishes. With a backlog, waiting for the next poll interval would leave
     * slots idle, so a poll starts as soon as a quarter of the slots are free.
     */
    private void refillIfBacklogged() {
        if (!backlog || !accepting || slots.availablePermits() < refillThreshold
                || !pollRequested.compareAndSet(false, true)) {
            return;
        }
        try {
            Objects.requireNonNull(scheduler).execute(() -> {
                pollRequested.set(false);
                pollSafely();
            });
        } catch (RejectedExecutionException e) {
            pollRequested.set(false); // shutting down
        }
    }

    private void poll() {
        while (accepting) {
            boolean claimedAny = false;

            // Queues with their own limit, one claim each.
            for (Map.Entry<String, Semaphore> entry : queueSlots.entrySet()) {
                int free = Math.min(slots.availablePermits(), entry.getValue().availablePermits());
                if (free <= 0) {
                    continue;
                }
                int claimed = claim(Set.of(entry.getKey()), Set.of(), free, entry.getValue());
                claimedAny |= claimed > 0;
            }

            // Everything else shares the remaining slots.
            int free = slots.availablePermits();
            Set<String> include = new HashSet<>(settings.queues());
            include.removeAll(queueSlots.keySet());
            boolean hasOtherQueues = settings.queues().isEmpty() || !include.isEmpty();
            if (free > 0 && hasOtherQueues) {
                Set<String> exclude = settings.queues().isEmpty() ? queueSlots.keySet() : Set.of();
                int claimed = claim(include, exclude, free, null);
                claimedAny |= claimed > 0;
            }
            backlog = claimedAny;
            // Claimed something and slots are left (other workers won some rows): go again.
            if (!claimedAny || slots.availablePermits() == 0) {
                return;
            }
        }
    }

    private int claim(Set<String> queues, Set<String> excluded, int limit,
            @Nullable Semaphore queueSlot) {
        Instant now = clock.instant();
        List<StoredJob> claimed = store.claim(new ClaimRequest(settings.workerId(), queues,
                excluded, limit, now, now.plus(settings.leaseDuration())));
        claimed.forEach(job -> dispatch(job, queueSlot));
        return claimed.size();
    }

    private void dispatch(StoredJob job, @Nullable Semaphore queueSlot) {
        UUID token = job.executionToken();
        if (token == null) {
            // A store must only return jobs it leased to us; never take a slot for one it did not.
            log.warn("Claimed job {} has no execution token; skipping it", job.id());
            return;
        }
        // Only the polling thread acquires permits, so the ones counted as free are still free.
        slots.acquireUninterruptibly();
        if (queueSlot != null) {
            queueSlot.acquireUninterruptibly();
        }
        DefaultJobContext context = new DefaultJobContext(job);
        RunningJob runningJob = new RunningJob(job, context, queueSlot);
        running.put(token, runningJob);
        try {
            Objects.requireNonNull(workers).submit(() -> execute(job, context));
            Duration timeout = job.timeout();
            if (timeout != null) {
                runningJob.timeoutTask = Objects.requireNonNull(scheduler).schedule(
                        () -> timeOut(runningJob), timeout.toMillis(), TimeUnit.MILLISECONDS);
            }
        } catch (RejectedExecutionException e) {
            // Shutting down: leave the job RUNNING; its lease expires and it is recovered.
            running.remove(token);
            runningJob.releaseSlots(slots);
        }
    }

    // ---- execution ---------------------------------------------------------------------------

    private void execute(StoredJob job, DefaultJobContext context) {
        UUID token = Objects.requireNonNull(job.executionToken());
        try {
            var registered = registry.find(job.jobType());
            if (registered.isEmpty()) {
                deferMissingHandler(job, token);
                return;
            }
            RunningJob self = running.get(token);
            Object result;
            if (self != null) {
                self.enterJobCode();
            }
            try {
                result = invoke(registered.get(), job, context);
            } finally {
                if (self != null) {
                    // From here on the thread only does Taskdule's own bookkeeping, which an
                    // interrupt would break (JDBC drivers close the connection).
                    self.leaveJobCode();
                }
            }
            String serializedResult;
            try {
                serializedResult = serializer.serialize(result);
            } catch (RuntimeException e) {
                throw new NonRetryableJobException("Could not serialize the job result", e);
            }
            boolean stored = store.markSucceeded(job.id(), token, serializedResult,
                    clock.instant());
            if (stored) {
                log.debug("Job {} ({}) succeeded", job.id(), job.jobType());
                recordAttempt(job, AttemptOutcome.SUCCEEDED, null);
            } else {
                log.warn("Job {} finished but was cancelled or taken over; result discarded",
                        job.id());
                recordAttempt(job, AttemptOutcome.ABANDONED,
                        "Finished after the job was cancelled or taken over");
            }
        } catch (Throwable thrown) {
            Throwable failure = context.isTimedOut()
                    ? new JobTimeoutException(Objects.requireNonNull(job.timeout()), thrown)
                    : thrown;
            handleFailure(job, context, token, failure);
            if (failure instanceof Error error && !(failure instanceof StackOverflowError)) {
                throw error;
            }
        } finally {
            RunningJob finished = running.remove(token);
            if (finished != null) {
                Future<?> timeoutTask = finished.timeoutTask;
                if (timeoutTask != null) {
                    timeoutTask.cancel(false);
                }
                finished.releaseSlots(slots);
                refillIfBacklogged();
            }
        }
    }

    private void timeOut(RunningJob job) {
        UUID token = Objects.requireNonNull(job.job().executionToken());
        if (!running.containsKey(token)) {
            return;
        }
        log.warn("Job {} ({}) exceeded its timeout of {}; interrupting it", job.job().id(),
                job.job().jobType(), job.job().timeout());
        job.context().markTimedOut();
        job.interrupt();
    }

    @SuppressWarnings("unchecked")
    private @Nullable Object invoke(RegisteredHandler registered, StoredJob job,
            DefaultJobContext context) throws Exception {
        Object payload;
        try {
            Type[] argumentTypes = registered.handler() instanceof MethodJobHandler method
                    ? method.argumentTypes() : null;
            if (argumentTypes != null) {
                Object[] values = serializer.deserializeArguments(job.payload(), argumentTypes);
                payload = values != null ? new JobArguments(Arrays.asList(values)) : null;
            } else {
                payload = serializer.deserialize(job.payload(), registered.payloadType());
            }
        } catch (RuntimeException e) {
            throw new NonRetryableJobException("Could not deserialize the job payload as "
                    + registered.payloadType().getName(), e);
        }
        var handler = (JobHandler<Object, Object>) registered.handler();
        return handler.execute(payload, context);
    }

    private void handleFailure(StoredJob job, DefaultJobContext context, UUID token,
            Throwable failure) {
        RetryDecision decision;
        try {
            decision = retryPolicy.evaluate(context, failure);
        } catch (RuntimeException e) {
            log.error("Retry policy failed for job {}", job.id(), e);
            decision = RetryDecision.fail("Retry policy failed: " + e);
        }
        if (decision.action() == RetryAction.RETRY && context.isLastAttempt()) {
            decision = RetryDecision.fail("Maximum attempts (" + job.maxAttempts() + ") reached");
        }
        String error = describe(decision.reason(), failure);
        Instant now = clock.instant();
        try {
            boolean applied = switch (decision.action()) {
                case RETRY -> store.markForRetry(job.id(), token, now.plus(decision.delay()),
                        error, true, now);
                case DEFER -> store.markForRetry(job.id(), token, now.plus(decision.delay()),
                        error, false, now);
                case FAIL -> store.markFailed(job.id(), token, error, now);
            };
            if (!applied) {
                log.warn("Job {} failed after it was cancelled or taken over; outcome discarded",
                        job.id());
                recordAttempt(job, AttemptOutcome.ABANDONED, error);
                return;
            }
            recordAttempt(job, switch (decision.action()) {
                case RETRY -> AttemptOutcome.RETRY_SCHEDULED;
                case DEFER -> AttemptOutcome.DEFERRED;
                case FAIL -> AttemptOutcome.FAILED;
            }, error);
            if (decision.action() == RetryAction.FAIL) {
                log.warn("Job {} ({}) failed permanently after attempt {}/{}: {}", job.id(),
                        job.jobType(), context.attempt(), context.maxAttempts(),
                        decision.reason(), failure);
            } else {
                log.info("Job {} ({}) attempt {}/{} failed, next run in {}: {}", job.id(),
                        job.jobType(), context.attempt(), context.maxAttempts(),
                        decision.delay(), failure.toString());
            }
        } catch (RuntimeException e) {
            log.error("Could not store the outcome of job {}; it will be recovered when its "
                    + "lease expires", job.id(), e);
        }
    }

    private void deferMissingHandler(StoredJob job, UUID token) {
        // Another instance (for example a newer version during a rolling deploy) may know it.
        String error = "No handler registered for job type '" + job.jobType() + "' on worker "
                + settings.workerId();
        log.warn("{}; job {} deferred", error, job.id());
        Instant now = clock.instant();
        if (store.markForRetry(job.id(), token, now.plus(MISSING_HANDLER_DELAY), error, false,
                now)) {
            recordAttempt(job, AttemptOutcome.DEFERRED, error);
        }
    }

    // History is best effort: a failure to record it never affects the job itself.
    private void recordAttempt(StoredJob job, AttemptOutcome outcome, @Nullable String error) {
        try {
            store.recordAttempt(new JobAttempt(job.id(), job.attemptCount(), settings.workerId(),
                    job.startedAt(), clock.instant(), outcome, error));
        } catch (RuntimeException e) {
            log.warn("Could not record attempt {} of job {}", job.attemptCount(), job.id(), e);
        }
    }

    // ---- heartbeat, recovery, maintenance ----------------------------------------------------

    private void heartbeatSafely() {
        for (RunningJob job : running.values()) {
            UUID token = Objects.requireNonNull(job.job().executionToken());
            if (job.context().isTimedOut()) {
                // Still running after being interrupted: let the lease expire so the job is
                // released instead of being held by a stuck thread forever.
                continue;
            }
            try {
                Instant now = clock.instant();
                if (!store.renewLease(job.job().id(), token, now.plus(settings.leaseDuration()),
                        now) && job.isInJobCode()) {
                    // Not RUNNING any more although its code still runs (a job that just
                    // finished has already stored its outcome and is left alone).
                    log.warn("Job {} was cancelled or taken over; interrupting it",
                            job.job().id());
                    job.context().requestCancellation();
                    job.interrupt();
                }
            } catch (RuntimeException e) {
                log.warn("Could not renew the lease of job {}", job.job().id(), e);
            }
        }
    }

    private void recoverSafely() {
        try {
            int recovered = store.recoverExpiredLeases(clock.instant());
            if (recovered > 0) {
                log.warn("Recovered {} job(s) whose worker stopped responding", recovered);
            }
        } catch (RuntimeException e) {
            log.warn("Taskdule lease recovery failed", e);
        }
    }

    private void runSafely(MaintenanceTask task) {
        if (!accepting) {
            return;
        }
        try {
            task.run(clock.instant());
        } catch (RuntimeException e) {
            log.warn("Taskdule maintenance task '{}' failed", task.name(), e);
        }
    }

    static String describe(String reason, Throwable failure) {
        StringWriter trace = new StringWriter();
        failure.printStackTrace(new PrintWriter(trace));
        String text = reason + "\n" + trace;
        return text.length() <= MAX_ERROR_LENGTH ? text : text.substring(0, MAX_ERROR_LENGTH);
    }

    private static final class RunningJob {

        private final StoredJob job;
        private final DefaultJobContext context;
        private final @Nullable Semaphore queueSlot;
        private volatile @Nullable Future<?> timeoutTask;
        // Guarded by this: interrupts reach the job's code only, never the worker's own work.
        private @Nullable Thread thread;
        private boolean inJobCode;
        private boolean interruptRequested;

        RunningJob(StoredJob job, DefaultJobContext context, @Nullable Semaphore queueSlot) {
            this.job = job;
            this.context = context;
            this.queueSlot = queueSlot;
        }

        StoredJob job() {
            return job;
        }

        DefaultJobContext context() {
            return context;
        }

        synchronized void enterJobCode() {
            thread = Thread.currentThread();
            inJobCode = true;
            if (interruptRequested) {
                thread.interrupt(); // requested before the job's code started
            }
        }

        void leaveJobCode() {
            synchronized (this) {
                inJobCode = false;
            }
            Thread.interrupted(); // clear a late or unhandled interrupt
        }

        synchronized boolean isInJobCode() {
            return inJobCode || thread == null;
        }

        /** Interrupts the job's code if it is running; otherwise does nothing. */
        synchronized void interrupt() {
            if (inJobCode) {
                Objects.requireNonNull(thread).interrupt();
            } else if (thread == null) {
                interruptRequested = true;
            }
        }

        void releaseSlots(Semaphore slots) {
            if (queueSlot != null) {
                queueSlot.release();
            }
            slots.release();
        }
    }
}
