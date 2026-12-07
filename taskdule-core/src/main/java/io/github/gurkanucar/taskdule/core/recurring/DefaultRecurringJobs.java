package io.github.gurkanucar.taskdule.core.recurring;

import io.github.gurkanucar.taskdule.core.TaskduleException;
import io.github.gurkanucar.taskdule.core.client.Jobs;
import io.github.gurkanucar.taskdule.core.job.JobAction;
import io.github.gurkanucar.taskdule.core.job.JobArguments;
import io.github.gurkanucar.taskdule.core.job.JobContext;
import io.github.gurkanucar.taskdule.core.job.JobHandler;
import io.github.gurkanucar.taskdule.core.job.JobId;
import io.github.gurkanucar.taskdule.core.job.JobOptions;
import io.github.gurkanucar.taskdule.core.job.JobRequest;
import io.github.gurkanucar.taskdule.core.serialization.JobSerializer;
import io.github.gurkanucar.taskdule.core.storage.RecurringJobRecord;
import io.github.gurkanucar.taskdule.core.storage.RecurringJobStore;
import io.github.gurkanucar.taskdule.core.worker.JobHandlerRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class DefaultRecurringJobs implements RecurringJobs {

    private static final Logger log = LoggerFactory.getLogger(DefaultRecurringJobs.class);
    private static final int MAX_RETRIES = 5;

    private final RecurringJobStore store;
    private final Jobs jobs;
    private final JobSerializer serializer;
    private final Clock clock;
    private final @Nullable JobHandlerRegistry registry;

    public DefaultRecurringJobs(RecurringJobStore store, Jobs jobs,
            JobSerializer serializer, Clock clock) {
        this(store, jobs, serializer, clock, null);
    }

    /** @param registry where jobs defined in code register their handler; may be null */
    public DefaultRecurringJobs(RecurringJobStore store, Jobs jobs,
            JobSerializer serializer, Clock clock, @Nullable JobHandlerRegistry registry) {
        this.store = Objects.requireNonNull(store, "store");
        this.jobs = Objects.requireNonNull(jobs, "jobs");
        this.serializer = Objects.requireNonNull(serializer, "serializer");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.registry = registry;
    }

    @Override
    public void register(RecurringJobDefinition definition, JobOptions options,
            JobAction action) {
        Objects.requireNonNull(action, "action");
        if (registry == null) {
            throw new IllegalStateException("Jobs defined in code need a JobHandlerRegistry");
        }
        registry.register(definition.jobType(), Void.class, Void.class,
                new ActionHandler(action), options);
        register(definition);
    }

    /** Equal for the same action, so registering the same job twice is harmless. */
    private record ActionHandler(JobAction action) implements JobHandler<Object, Object> {

        @Override
        public @Nullable Object execute(@Nullable Object payload, JobContext context)
                throws Exception {
            action.run(context);
            return null;
        }
    }

    @Override
    public void register(RecurringJobDefinition definition) {
        Schedule schedule = Schedule.parse(definition.schedule());
        String payload = JobArguments.serialize(serializer, definition.payload());
        String zone = definition.zone().getId();
        for (int i = 0; i < MAX_RETRIES; i++) {
            Instant now = clock.instant();
            Optional<RecurringJobRecord> existing = store.find(definition.name());
            if (existing.isEmpty()) {
                RecurringJobRecord created = new RecurringJobRecord(definition.name(),
                        definition.jobType(), payload, definition.schedule(), zone,
                        definition.misfirePolicy(), definition.overlapPolicy(), false,
                        schedule.next(now, definition.zone()), null, null, 0, now, now);
                if (store.insert(created)) {
                    log.info("Registered recurring job '{}' ({}, {})", definition.name(),
                            definition.schedule(), zone);
                    return;
                }
                continue;
            }
            RecurringJobRecord current = existing.get();
            boolean scheduleChanged = !current.schedule().equals(definition.schedule())
                    || !current.zoneId().equals(zone);
            if (!scheduleChanged && current.jobType().equals(definition.jobType())
                    && Objects.equals(current.payload(), payload)
                    && current.misfirePolicy() == definition.misfirePolicy()
                    && current.overlapPolicy() == definition.overlapPolicy()) {
                return;
            }
            RecurringJobRecord updated = new RecurringJobRecord(current.name(),
                    definition.jobType(), payload, definition.schedule(), zone,
                    definition.misfirePolicy(), definition.overlapPolicy(), current.paused(),
                    scheduleChanged ? schedule.next(now, definition.zone()) : current.nextRunAt(),
                    current.lastRunAt(), current.lastJobId(), current.lockVersion() + 1,
                    current.createdAt(), now);
            if (store.update(updated, current.lockVersion())) {
                log.info("Updated recurring job '{}' ({}, {})", definition.name(),
                        definition.schedule(), zone);
                return;
            }
        }
        throw new TaskduleException("Could not register recurring job '" + definition.name()
                + "': it kept changing concurrently");
    }

    @Override
    public Optional<RecurringJobRecord> find(String name) {
        return store.find(name);
    }

    @Override
    public List<RecurringJobRecord> list() {
        return store.findAll();
    }

    @Override
    public boolean pause(String name) {
        return setPaused(name, true);
    }

    @Override
    public boolean resume(String name) {
        return setPaused(name, false);
    }

    private boolean setPaused(String name, boolean paused) {
        for (int i = 0; i < MAX_RETRIES; i++) {
            Optional<RecurringJobRecord> existing = store.find(name);
            if (existing.isEmpty()) {
                return false;
            }
            RecurringJobRecord current = existing.get();
            if (current.paused() == paused) {
                return true;
            }
            if (store.update(current.withPaused(paused, current.nextRunAt(), clock.instant()),
                    current.lockVersion())) {
                return true;
            }
        }
        return false;
    }

    @Override
    public Optional<JobId> trigger(String name) {
        return store.find(name).map(record -> jobs.submit(
                JobRequest.builderWithSerializedPayload(record.jobType(), record.payload())
                        .name(record.name())
                        .correlationId(RecurringJobProcessor.correlationId(record.name()))
                        .build()));
    }

    @Override
    public boolean delete(String name) {
        return store.delete(name);
    }
}
