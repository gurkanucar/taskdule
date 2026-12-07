package io.github.gurkanucar.taskdule.core.storage;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Persistence for recurring job definitions. Updates are optimistic: they apply only if the
 * stored {@code lockVersion} still equals the expected one.
 */
public interface RecurringJobStore {

    Optional<RecurringJobRecord> find(String name);

    List<RecurringJobRecord> findAll();

    /** Recurring jobs that are not paused and whose next run is at or before {@code now}. */
    List<RecurringJobRecord> findDue(Instant now, int limit);

    /** @return {@code false} if a recurring job with this id already exists */
    boolean insert(RecurringJobRecord record);

    /**
     * Replaces the stored record (its {@code lockVersion} should be the new version).
     *
     * @return {@code false} if the stored version is not {@code expectedLockVersion}
     */
    boolean update(RecurringJobRecord record, int expectedLockVersion);

    boolean delete(String name);
}
