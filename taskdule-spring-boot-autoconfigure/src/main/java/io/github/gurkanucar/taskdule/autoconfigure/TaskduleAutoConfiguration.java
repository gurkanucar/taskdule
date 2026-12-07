package io.github.gurkanucar.taskdule.autoconfigure;

import io.github.gurkanucar.taskdule.core.client.DefaultJobs;
import io.github.gurkanucar.taskdule.core.client.Jobs;
import io.github.gurkanucar.taskdule.core.client.JobDefaults;
import io.github.gurkanucar.taskdule.core.job.JobStatus;
import io.github.gurkanucar.taskdule.core.recurring.DefaultRecurringJobs;
import io.github.gurkanucar.taskdule.core.recurring.RecurringJobs;
import io.github.gurkanucar.taskdule.core.recurring.RecurringJobProcessor;
import io.github.gurkanucar.taskdule.core.retry.ExponentialBackoffRetryPolicy;
import io.github.gurkanucar.taskdule.core.retry.RetryPolicy;
import io.github.gurkanucar.taskdule.core.serialization.JobSerializer;
import io.github.gurkanucar.taskdule.core.storage.JobStore;
import io.github.gurkanucar.taskdule.core.storage.RecurringJobStore;
import io.github.gurkanucar.taskdule.core.worker.JobWorker;
import io.github.gurkanucar.taskdule.core.worker.JobHandlerRegistry;
import io.github.gurkanucar.taskdule.core.worker.MaintenanceTask;
import io.github.gurkanucar.taskdule.core.worker.RetentionTask;
import io.github.gurkanucar.taskdule.core.worker.WorkerSettings;
import io.github.gurkanucar.taskdule.jackson.JacksonJobSerializer;
import io.github.gurkanucar.taskdule.jackson.TaskduleJacksonModule;
import io.github.gurkanucar.taskdule.jdbc.ConnectionProvider;
import io.github.gurkanucar.taskdule.jdbc.JdbcJobStore;
import io.github.gurkanucar.taskdule.jdbc.JdbcRecurringJobStore;
import io.github.gurkanucar.taskdule.jdbc.JdbcSchema;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnSingleCandidate;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Sets up Taskdule on the application's {@link DataSource}. Every bean backs off when the
 * application defines its own of the same type.
 */
@AutoConfiguration(afterName = "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration")
@ConditionalOnBooleanProperty(name = "taskdule.enabled", matchIfMissing = true)
@ConditionalOnSingleCandidate(DataSource.class)
@EnableConfigurationProperties(TaskduleProperties.class)
public class TaskduleAutoConfiguration {

    private static final Clock CLOCK = Clock.systemUTC();

    @Bean
    @ConditionalOnMissingBean
    JobSerializer taskduleJobSerializer() {
        // A dedicated mapper: changes to the application's JSON settings must not break jobs
        // already stored. Define a JobSerializer bean to use another one.
        return new JacksonJobSerializer();
    }

    /** Picked up by Spring Boot's JSON mapper: job ids are written as plain strings. */
    @Bean
    @ConditionalOnMissingBean
    TaskduleJacksonModule taskduleJacksonModule() {
        return new TaskduleJacksonModule();
    }

    @Bean
    @ConditionalOnMissingBean
    ConnectionProvider taskduleConnectionProvider(DataSource dataSource) {
        return new SpringConnectionProvider(dataSource);
    }

    @Bean
    @ConditionalOnMissingBean
    JobStore taskduleJobStore(ConnectionProvider connections, TaskduleProperties properties) {
        String prefix = properties.jdbc().tablePrefix();
        if (properties.jdbc().initializeSchema()) {
            JdbcSchema.initialize(connections, prefix);
        } else {
            JdbcSchema.validate(connections, prefix); // fail at startup, not at the first poll
        }
        return new JdbcJobStore(connections, prefix);
    }

    @Bean
    @ConditionalOnMissingBean
    RecurringJobStore taskduleRecurringJobStore(ConnectionProvider connections,
            TaskduleProperties properties, JobStore jobStore) {
        // jobStore: created first, so the tables exist.
        return new JdbcRecurringJobStore(connections, properties.jdbc().tablePrefix());
    }

    @Bean
    @ConditionalOnMissingBean
    RecurringJobs taskduleRecurringJobs(RecurringJobStore store, Jobs jobs,
            JobSerializer serializer, JobHandlerRegistry registry) {
        return new DefaultRecurringJobs(store, jobs, serializer, CLOCK, registry);
    }

    @Bean
    @ConditionalOnMissingBean
    RetryPolicy taskduleRetryPolicy(TaskduleProperties properties) {
        TaskduleProperties.Retry retry = properties.retry();
        return new ExponentialBackoffRetryPolicy(retry.initialDelay(), retry.maxDelay(),
                retry.multiplier(), retry.jitter());
    }

    @Bean
    @ConditionalOnMissingBean
    Jobs taskduleJobs(JobStore store, JobSerializer serializer,
            JobHandlerRegistry registry, TaskduleProperties properties) {
        TaskduleProperties.Jobs jobs = properties.jobs();
        return new DefaultJobs(store, serializer, CLOCK, new JobDefaults(
                jobs.defaultQueue(), jobs.maxAttempts(), jobs.timeout()), registry);
    }


    @Bean
    @ConditionalOnMissingBean
    JobHandlerRegistry taskduleJobHandlerRegistry() {
        return new JobHandlerRegistry();
    }

    @Bean
    TaskduleHandlerRegistrar taskduleHandlerRegistrar(JobHandlerRegistry registry,
            RecurringJobs recurringJobs) {
        return new TaskduleHandlerRegistrar(registry, recurringJobs);
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnBooleanProperty(name = "taskdule.worker.enabled", matchIfMissing = true)
    static class WorkerConfiguration {

        @Bean
        @ConditionalOnMissingBean
        TaskduleWorkerLifecycle taskduleWorkerLifecycle(JobHandlerRegistry registry,
                JobStore store, RecurringJobStore recurringStore, Jobs jobs,
                JobSerializer serializer, RetryPolicy retryPolicy,
                TaskduleProperties properties) {
            return new TaskduleWorkerLifecycle(() ->
                    new JobWorker(store, registry, serializer, retryPolicy, CLOCK,
                            workerSettings(properties),
                            maintenanceTasks(store, recurringStore, jobs, registry,
                                    properties)));
        }

        static List<MaintenanceTask> maintenanceTasks(JobStore store,
                RecurringJobStore recurringStore, Jobs jobs, JobHandlerRegistry registry,
                TaskduleProperties properties) {
            List<MaintenanceTask> tasks = new ArrayList<>();
            if (properties.recurring().enabled()) {
                tasks.add(new RecurringJobProcessor(recurringStore, jobs,
                        properties.recurring().pollInterval(), registry));
            }
            TaskduleProperties.Retention retention = properties.retention();
            tasks.add(new RetentionTask(store, Map.of(
                    JobStatus.SUCCEEDED, retention.succeeded(),
                    JobStatus.FAILED, retention.failed(),
                    JobStatus.CANCELLED, retention.cancelled()),
                    retention.cleanupInterval()));
            return tasks;
        }

        static WorkerSettings workerSettings(TaskduleProperties properties) {
            TaskduleProperties.Worker worker = properties.worker();
            TaskduleProperties.Lease lease = properties.lease();
            String workerId = worker.workerId() != null && !worker.workerId().isBlank()
                    ? worker.workerId() : WorkerSettings.defaultWorkerId();
            return new WorkerSettings(workerId, worker.queues(), worker.concurrency(),
                    worker.queueConcurrency(), worker.pollInterval(), lease.duration(), lease.heartbeatInterval(),
                    lease.recoveryInterval(), worker.shutdownTimeout());
        }
    }
}
