package io.github.gurkanucar.taskdule.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import io.github.gurkanucar.taskdule.core.client.Jobs;
import io.github.gurkanucar.taskdule.core.job.AttemptOutcome;
import io.github.gurkanucar.taskdule.core.job.Job;
import io.github.gurkanucar.taskdule.core.job.JobAttempt;
import io.github.gurkanucar.taskdule.core.job.JobContext;
import io.github.gurkanucar.taskdule.core.job.JobFilter;
import io.github.gurkanucar.taskdule.core.job.JobHandler;
import io.github.gurkanucar.taskdule.core.job.JobId;
import io.github.gurkanucar.taskdule.core.job.JobInfo;
import io.github.gurkanucar.taskdule.core.job.JobRequest;
import io.github.gurkanucar.taskdule.core.job.JobStatus;
import io.github.gurkanucar.taskdule.core.recurring.RecurringJob;
import io.github.gurkanucar.taskdule.core.recurring.RecurringJobDefinition;
import io.github.gurkanucar.taskdule.core.recurring.RecurringJobs;
import io.github.gurkanucar.taskdule.core.storage.RecurringJobRecord;
import io.github.gurkanucar.taskdule.core.retry.NonRetryableJobException;
import io.github.gurkanucar.taskdule.core.retry.RetryableJobException;
import io.github.gurkanucar.taskdule.core.storage.JobStore;
import io.github.gurkanucar.taskdule.core.storage.StorageException;
import io.github.gurkanucar.taskdule.jdbc.ConnectionCallback;
import io.github.gurkanucar.taskdule.jdbc.ConnectionProvider;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@ExtendWith(OutputCaptureExtension.class)
class TaskduleAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(DataSourceAutoConfiguration.class,
                    DataSourceTransactionManagerAutoConfiguration.class,
                    TaskduleAutoConfiguration.class))
            .withPropertyValues(
                    "spring.datasource.url=jdbc:h2:mem:" + UUID.randomUUID()
                            + ";DB_CLOSE_DELAY=-1",
                    "taskdule.worker.poll-interval=50ms",
                    "taskdule.retry.initial-delay=0s",
                    "taskdule.retry.jitter=false",
                    "taskdule.lease.duration=2s",
                    "taskdule.lease.heartbeat-interval=200ms",
                    "taskdule.lease.recovery-interval=200ms");

    record Greeting(String name) {
    }

    record Reply(String text) {
    }

    @Job(name = "greet")
    static class GreetJob implements JobHandler<Greeting, Reply> {
        @Override
        public Reply execute(Greeting payload, JobContext context) {
            return new Reply("Hello " + payload.name() + " (attempt " + context.attempt() + ")");
        }
    }

    @Job(name = "flaky")
    static class FlakyJob implements JobHandler<Greeting, Reply> {
        final AtomicInteger calls = new AtomicInteger();

        @Override
        public Reply execute(Greeting payload, JobContext context) {
            if (calls.incrementAndGet() < 3) {
                throw new RetryableJobException("temporary", Duration.ZERO);
            }
            return new Reply("ok");
        }
    }

    @Job(name = "broken", maxAttempts = 5)
    static class BrokenJob implements JobHandler<Greeting, Void> {
        @Override
        public Void execute(Greeting payload, JobContext context) {
            throw new NonRetryableJobException("invalid recipient");
        }
    }

    record Numbers(int a, int b) {
    }

    /** Plain bean whose methods are jobs. */
    static class Calculator {
        final CountDownLatch started = new CountDownLatch(1);
        final AtomicBoolean interrupted = new AtomicBoolean();

        @Job(name = "add", queue = "math")
        public int add(Numbers numbers) {
            return numbers.a() + numbers.b();
        }

        @Job(name = "sum-all")
        public String sumAll(String label, List<Numbers> numbers, JobContext context) {
            return label + "=" + numbers.stream().mapToInt(n -> n.a() + n.b()).sum();
        }

        @Job(name = "who-am-i")
        public String whoAmI(JobContext context) {
            return context.jobType() + "#" + context.attempt();
        }

        @Job(name = "slow", timeout = "1s", maxAttempts = 1)
        public void slow() throws InterruptedException {
            Thread.sleep(30_000);
        }

        @Job(name = "endless")
        public void endless() {
            started.countDown();
            try {
                Thread.sleep(60_000);
            } catch (InterruptedException e) {
                interrupted.set(true);
            }
        }
    }

    static class Scheduled {
        final AtomicInteger runs = new AtomicInteger();

        @RecurringJob(name = "tick", every = "1s", queue = "ticks", timeout = "5s",
                maxAttempts = 2, priority = 3)
        public void tick(JobContext context) {
            runs.incrementAndGet();
        }
    }

    static class RecurringWithJobAnnotation {
        @RecurringJob(name = "both", every = "1m")
        @Job(name = "both", queue = "q")
        public void both() {
        }
    }

    static class FirstRunner {
        @RecurringJob(name = "first-run", every = "1m")
        public void run() {
        }

        @RecurringJob(name = "first-run-with-context", every = "1m")
        public void run(JobContext context) {
        }
    }

    static class SecondRunner {
        @RecurringJob(name = "second-run", every = "1m")
        public void run() {
        }
    }

    static class SameNameTwice {
        @RecurringJob(name = "twice", every = "1m")
        public void first() {
        }

        @RecurringJob(name = "twice", every = "5m")
        public void second() {
        }
    }

    static class CodeDefined {
        final AtomicInteger runs = new AtomicInteger();

        CodeDefined(RecurringJobs recurring) {
            recurring.register("code-tick", "@every 1s", context -> runs.incrementAndGet());
        }
    }

    static class Reports {
        final AtomicInteger running = new AtomicInteger();
        final AtomicInteger maxRunning = new AtomicInteger();

        @Job(name = "report", queue = "reports")
        public void report() throws InterruptedException {
            maxRunning.accumulateAndGet(running.incrementAndGet(), Math::max);
            Thread.sleep(300);
            running.decrementAndGet();
        }
    }

    /** Jobs that leave their thread interrupted, the way real code often does. */
    static class Interrupting {
        @Job(name = "keeps-interrupt", timeout = "300ms", maxAttempts = 1)
        public void keepsInterrupt() {
            try {
                Thread.sleep(30_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt(); // restore the flag, as recommended
                throw new IllegalStateException("stopped");
            }
        }

        @Job(name = "returns-interrupted")
        public String returnsInterrupted() {
            Thread.currentThread().interrupt();
            return "done";
        }
    }

    /** Fails on an interrupted thread like the PostgreSQL driver, which closes its socket. */
    @Configuration(proxyBeanMethods = false)
    static class InterruptSensitiveDatabase {
        @Bean
        ConnectionProvider connectionProvider(DataSource dataSource) {
            ConnectionProvider delegate = new SpringConnectionProvider(dataSource);
            return new ConnectionProvider() {
                @Override
                public <T> T execute(ConnectionCallback<T> callback) {
                    if (Thread.currentThread().isInterrupted()) {
                        throw new StorageException("Closed by interrupt",
                                new java.net.SocketException("Closed by interrupt"));
                    }
                    return delegate.execute(callback);
                }
            };
        }

        @Bean
        Interrupting interrupting() {
            return new Interrupting();
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class Methods {
        @Bean
        Calculator calculator() {
            return new Calculator();
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class Handlers {
        @Bean
        GreetJob greetJob() {
            return new GreetJob();
        }

        @Bean
        FlakyJob flakyJob() {
            return new FlakyJob();
        }

        @Bean
        BrokenJob brokenJob() {
            return new BrokenJob();
        }
    }

    @Test
    void createsBeansByDefault() {
        runner.run(context -> {
            assertThat(context).hasSingleBean(Jobs.class);
            assertThat(context).hasSingleBean(JobStore.class);
            assertThat(context).hasSingleBean(TaskduleWorkerLifecycle.class);
            assertThat(context.getBean(TaskduleWorkerLifecycle.class).isRunning()).isTrue();
        });
    }

    @Test
    void canBeDisabled() {
        runner.withPropertyValues("taskdule.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(Jobs.class));
    }

    @Test
    void refusesToStartWithoutTablesWhenSchemaIsManagedElsewhere() {
        runner.withPropertyValues("spring.datasource.url=jdbc:h2:mem:" + UUID.randomUUID(),
                        "taskdule.jdbc.initialize-schema=false")
                .run(context -> assertThat(context).hasFailed().getFailure()
                        .rootCause().hasMessageContaining("Taskdule tables are missing")
                        .hasMessageContaining("META-INF/taskdule/schema/h2.sql"));
    }

    @Test
    void producerOnlyInstanceHasNoWorker() {
        runner.withPropertyValues("taskdule.worker.enabled=false").run(context -> {
            assertThat(context).hasSingleBean(Jobs.class);
            assertThat(context).doesNotHaveBean(TaskduleWorkerLifecycle.class);
        });
    }

    @Test
    void runsJobsAndStoresResults() {
        runner.withUserConfiguration(Handlers.class).run(context -> {
            Jobs client = context.getBean(Jobs.class);
            JobId id = client.enqueue(GreetJob.class, new Greeting("Ada"));

            awaitStatus(client, id, JobStatus.SUCCEEDED);
            assertThat(client.getResult(id, Reply.class))
                    .contains(new Reply("Hello Ada (attempt 1)"));
        });
    }

    @Test
    void retriesTemporaryFailures() {
        runner.withUserConfiguration(Handlers.class).run(context -> {
            Jobs client = context.getBean(Jobs.class);
            JobId id = client.enqueue(FlakyJob.class, new Greeting("x"));

            JobInfo job = awaitStatus(client, id, JobStatus.SUCCEEDED);
            assertThat(job.attemptCount()).isEqualTo(3);
            assertThat(job.lastError()).isNull(); // cleared on success
            List<JobAttempt> attempts = client.getAttempts(id);
            assertThat(attempts).extracting(JobAttempt::outcome).containsExactly(
                    AttemptOutcome.RETRY_SCHEDULED, AttemptOutcome.RETRY_SCHEDULED,
                    AttemptOutcome.SUCCEEDED);
            assertThat(attempts.getFirst().error()).contains("temporary");
        });
    }

    @Test
    void failsPermanentlyWithoutRetrying() {
        runner.withUserConfiguration(Handlers.class).run(context -> {
            Jobs client = context.getBean(Jobs.class);
            JobId id = client.enqueue(BrokenJob.class, new Greeting("x"));

            JobInfo job = awaitStatus(client, id, JobStatus.FAILED);
            assertThat(job.attemptCount()).isEqualTo(1);
            assertThat(job.maxAttempts()).isEqualTo(5);
            assertThat(job.lastError()).contains("invalid recipient");

            assertThat(context.getBean(Jobs.class).retry(id)).isTrue();
            assertThat(client.get(id).orElseThrow().status()).isIn(JobStatus.PENDING,
                    JobStatus.RUNNING, JobStatus.FAILED);
        });
    }

    @Test
    void jobsCreatedInARolledBackTransactionDoNotExist() {
        runner.withPropertyValues("taskdule.worker.enabled=false").run(context -> {
            Jobs client = context.getBean(Jobs.class);
            TransactionTemplate tx = new TransactionTemplate(
                    context.getBean(PlatformTransactionManager.class));

            JobId rolledBack = tx.execute(status -> {
                JobId id = client.enqueue(GreetJob.class, new Greeting("a"));
                assertThat(client.get(id)).isPresent();
                status.setRollbackOnly();
                return id;
            });
            JobId committed = tx.execute(status -> client.enqueue(GreetJob.class,
                    new Greeting("b")));

            assertThat(client.get(rolledBack)).isEmpty();
            assertThat(client.get(committed)).isPresent();
        });
    }

    @Test
    void idempotencyKeyCreatesOneJob() {
        runner.withPropertyValues("taskdule.worker.enabled=false").run(context -> {
            Jobs client = context.getBean(Jobs.class);
            JobRequest<Greeting> request = JobRequest.builder(GreetJob.class, new Greeting("a"))
                    .idempotencyKey("welcome:42")
                    .correlationId("user-42")
                    .build();

            JobId first = client.submit(request);
            assertThat(client.submit(request)).isEqualTo(first);
            JobInfo job = client.get(first).orElseThrow();
            assertThat(job.idempotencyKey()).isEqualTo("welcome:42");
            assertThat(job.jobType()).isEqualTo("greet");
            assertThat(job.status()).isEqualTo(JobStatus.PENDING);
        });
    }

    @Test
    void runsAnnotatedMethodsAsJobs() {
        runner.withUserConfiguration(Methods.class).run(context -> {
            Jobs client = context.getBean(Jobs.class);
            JobId add = client.enqueue("add", new Numbers(2, 3));
            JobId who = client.enqueue("who-am-i", null);

            awaitStatus(client, add, JobStatus.SUCCEEDED);
            assertThat(client.get(add).orElseThrow().queue()).isEqualTo("math");
            assertThat(client.getResult(add, Integer.class)).contains(5);
            awaitStatus(client, who, JobStatus.SUCCEEDED);
            assertThat(client.getResult(who, String.class)).contains("who-am-i#1");
        });
    }

    @Test
    void runsMethodsWithSeveralArguments() {
        runner.withUserConfiguration(Methods.class).run(context -> {
            Jobs jobs = context.getBean(Jobs.class);
            JobId id = jobs.enqueue(Calculator::sumAll, "total",
                    List.of(new Numbers(1, 2), new Numbers(3, 4)));

            awaitStatus(jobs, id, JobStatus.SUCCEEDED);
            assertThat(jobs.get(id).orElseThrow().serializedPayload())
                    .isEqualTo("[\"total\",[{\"a\":1,\"b\":2},{\"a\":3,\"b\":4}]]");
            assertThat(jobs.getResult(id, String.class)).contains("total=10");
        });
    }

    @Test
    void runsRecurringJobsDefinedInCode() {
        runner.withPropertyValues("taskdule.recurring.poll-interval=100ms")
                .withBean(CodeDefined.class).run(context -> {
                    CodeDefined defined = context.getBean(CodeDefined.class);
                    await().atMost(Duration.ofSeconds(10))
                            .until(() -> defined.runs.get() >= 2);
                    assertThat(context.getBean(RecurringJobs.class).find("code-tick")
                            .orElseThrow().schedule()).isEqualTo("@every 1s");
                });
    }

    @Test
    void rejectsCodeDefinedJobsAfterStartup() {
        for (String worker : new String[] {"true", "false"}) {
            runner.withPropertyValues("taskdule.worker.enabled=" + worker).run(context -> {
                RecurringJobs recurring = context.getBean(RecurringJobs.class);
                assertThatThrownBy(() -> recurring.register("late", "@every 1m", job -> { }))
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessageContaining("after startup");
                assertThat(recurring.find("late")).isEmpty();

                // Scheduling an existing job type at runtime is the supported way.
                recurring.register(RecurringJobDefinition.builder("runtime", "add")
                        .cron("0 0 8 * * *").payload(new Numbers(1, 2)).build());
                assertThat(recurring.find("runtime")).isPresent();
            });
        }
    }

    @Test
    void warnsOnceAboutRecurringJobsWithoutHandler(CapturedOutput output) {
        runner.withPropertyValues("taskdule.recurring.poll-interval=100ms").run(context -> {
            context.getBean(RecurringJobs.class).register(
                    RecurringJobDefinition.builder("ghost", "removed-job").every(
                            Duration.ofSeconds(1)).build());
            await().atMost(Duration.ofSeconds(10)).until(() ->
                    output.getOut().contains("Recurring job 'ghost' runs job type "
                            + "'removed-job', which has no handler"));
            Thread.sleep(1500);
            assertThat(output.getOut().split("which has no handler", -1)).hasSize(2);
        });
    }

    @Test
    void createsJobsFromMethodReferences() {
        runner.withUserConfiguration(Methods.class).run(context -> {
            Jobs jobs = context.getBean(Jobs.class);
            JobId add = jobs.enqueue(Calculator::add, new Numbers(4, 5));
            JobId who = jobs.schedule(Calculator::whoAmI, Instant.now().plusMillis(300));

            assertThat(jobs.get(who).orElseThrow().status()).isEqualTo(JobStatus.SCHEDULED);
            awaitStatus(jobs, add, JobStatus.SUCCEEDED);
            assertThat(jobs.get(add).orElseThrow().jobType()).isEqualTo("add");
            assertThat(jobs.get(add).orElseThrow().queue()).isEqualTo("math");
            assertThat(jobs.getResult(add, Integer.class)).contains(9);
            awaitStatus(jobs, who, JobStatus.SUCCEEDED);
            assertThat(jobs.getResult(who, String.class)).contains("who-am-i#1");
        });
    }

    @Test
    void interruptsJobsThatExceedTheirTimeout() {
        runner.withUserConfiguration(Methods.class).run(context -> {
            Jobs client = context.getBean(Jobs.class);
            JobId id = client.enqueue("slow", null);

            JobInfo job = awaitStatus(client, id, JobStatus.FAILED);
            assertThat(job.timeout()).isEqualTo(Duration.ofSeconds(1));
            assertThat(job.lastError()).contains("exceeded its timeout");
        });
    }

    @Test
    void storesOutcomesOfJobsThatLeaveTheirThreadInterrupted() {
        runner.withUserConfiguration(InterruptSensitiveDatabase.class).run(context -> {
            Jobs client = context.getBean(Jobs.class);
            JobId timedOut = client.enqueue("keeps-interrupt", null);
            JobId finished = client.enqueue("returns-interrupted", null);

            assertThat(awaitStatus(client, timedOut, JobStatus.FAILED).lastError())
                    .contains("exceeded its timeout");
            awaitStatus(client, finished, JobStatus.SUCCEEDED);
            assertThat(client.getResult(finished, String.class)).contains("done");
        });
    }

    @Test
    void cancelsRunningJobs() {
        runner.withUserConfiguration(Methods.class).run(context -> {
            Jobs client = context.getBean(Jobs.class);
            Calculator calculator = context.getBean(Calculator.class);
            JobId id = client.enqueue("endless", null);
            assertThat(calculator.started.await(10, TimeUnit.SECONDS)).isTrue();

            assertThat(context.getBean(Jobs.class).cancel(id)).isTrue();

            await().atMost(Duration.ofSeconds(5)).untilTrue(calculator.interrupted);
            assertThat(client.get(id).orElseThrow().status()).isEqualTo(JobStatus.CANCELLED);
        });
    }

    @Test
    void runsRecurringJobs() {
        runner.withPropertyValues("taskdule.recurring.poll-interval=100ms")
                .withBean(Scheduled.class, Scheduled::new).run(context -> {
                    Scheduled scheduled = context.getBean(Scheduled.class);
                    await().atMost(Duration.ofSeconds(10))
                            .until(() -> scheduled.runs.get() >= 2);

                    RecurringJobs recurring = context.getBean(RecurringJobs.class);
                    assertThat(recurring.list()).singleElement()
                            .satisfies(job -> assertThat(job.schedule()).isEqualTo("@every PT1S"));
                    assertThat(recurring.pause("tick")).isTrue();
                    assertThat(recurring.find("tick").orElseThrow().paused()).isTrue();
                    JobId triggered = recurring.trigger("tick").orElseThrow();
                    JobInfo job = context.getBean(Jobs.class).get(triggered).orElseThrow();
                    assertThat(job.jobType()).isEqualTo("tick");
                    assertThat(job.queue()).isEqualTo("ticks");
                    assertThat(job.timeout()).isEqualTo(Duration.ofSeconds(5));
                    assertThat(job.maxAttempts()).isEqualTo(2);
                    assertThat(job.priority()).isEqualTo(3);
                });
    }

    @Test
    void refusesRecurringMethodsThatAlsoHaveJob() {
        runner.withBean(RecurringWithJobAnnotation.class).run(context ->
                assertThat(context).hasFailed().getFailure()
                        .hasMessageContaining("put queue, timeout, maxAttempts and priority on "
                                + "@RecurringJob and remove @Job"));
    }

    @Test
    void allowsTheSameMethodNameUnderDifferentJobNames() {
        runner.withBean(FirstRunner.class).withBean(SecondRunner.class).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(RecurringJobs.class).list())
                    .extracting(RecurringJobRecord::name)
                    .containsExactlyInAnyOrder("first-run", "first-run-with-context", "second-run");
        });
    }

    @Test
    void refusesTwoRecurringJobsWithTheSameName() {
        runner.withBean(SameNameTwice.class).run(context ->
                assertThat(context).hasFailed().getFailure()
                        .hasMessageContaining("Job type 'twice' is registered twice"));
    }

    @Test
    void limitsConcurrencyPerQueue() {
        runner.withPropertyValues("taskdule.worker.concurrency=4",
                        "taskdule.worker.queue-concurrency.reports=1")
                .withBean(Reports.class, Reports::new).run(context -> {
                    Jobs client = context.getBean(Jobs.class);
                    for (int i = 0; i < 4; i++) {
                        client.enqueue("report", null);
                    }
                    await().atMost(Duration.ofSeconds(10)).until(() -> client.countByStatus()
                            .get(JobStatus.SUCCEEDED) == 4);
                    assertThat(context.getBean(Reports.class).maxRunning.get()).isEqualTo(1);
                    assertThat(client.search(JobFilter.withStatus(JobStatus.SUCCEEDED), null, 10)
                            .jobs()).hasSize(4);
                });
    }

    @Test
    void rejectsDuplicateJobNames() {
        runner.withUserConfiguration(Methods.class)
                .withBean("second", Calculator.class, Calculator::new)
                .run(context -> assertThat(context).hasFailed());
    }

    private static JobInfo awaitStatus(Jobs client, JobId id, JobStatus status) {
        return await().atMost(Duration.ofSeconds(10)).until(
                () -> client.get(id).orElseThrow(), job -> job.status() == status);
    }
}
