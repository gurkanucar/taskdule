package io.github.gurkanucar.taskdule.jdbc;

import io.github.gurkanucar.taskdule.core.job.AttemptOutcome;
import io.github.gurkanucar.taskdule.core.job.JobAttempt;
import io.github.gurkanucar.taskdule.core.job.JobFilter;
import io.github.gurkanucar.taskdule.core.job.JobId;
import io.github.gurkanucar.taskdule.core.job.JobStatus;
import io.github.gurkanucar.taskdule.core.storage.ClaimRequest;
import io.github.gurkanucar.taskdule.core.storage.DuplicateJobException;
import io.github.gurkanucar.taskdule.core.storage.JobStore;
import io.github.gurkanucar.taskdule.core.storage.NewJob;
import io.github.gurkanucar.taskdule.core.storage.StoredJob;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.sql.Types;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * {@link JobStore} on plain JDBC, using SQL that every mainstream database understands: no
 * {@code SKIP LOCKED}, no {@code RETURNING}, no upserts, no database functions; all timestamps
 * come from the application clock. The one exception is the row limit, written as
 * {@code LIMIT n} or, on Oracle (12c and later), {@code FETCH FIRST n ROWS ONLY}: a limit set
 * only through {@link java.sql.Statement#setMaxRows(int)} is invisible to the planner, and
 * PostgreSQL and Oracle then read and sort every matching row to return the first few.
 *
 * <p><b>Claiming</b> reads a window of candidate ids, then for each runs
 * {@code UPDATE ... SET status = 'RUNNING' ... WHERE id = ? AND status = 'PENDING'}. Only one
 * worker's update can match, so a job is never claimed twice.
 *
 * <p>The store never opens, commits or rolls back transactions; see {@link ConnectionProvider}.
 */
public final class JdbcJobStore implements JobStore {

    private static final Logger log = LoggerFactory.getLogger(JdbcJobStore.class);
    private static final String WAITING = "('SCHEDULED', 'PENDING', 'RETRYING')";
    private static final String NOT_FINISHED =
            "('SCHEDULED', 'PENDING', 'RETRYING', 'RUNNING')";
    private static final String COLUMNS = JdbcSchema.JOB_COLUMNS;
    private static final int MAX_RECOVERY_BATCH = 100;
    private static final int MAX_IN_LIST = 100;
    private static final int PROMOTE_BATCH = 100;
    private static final int CANDIDATE_WINDOW = 100;

    private final ConnectionProvider connections;
    private final String table;
    private final String attemptsTable;
    private volatile JdbcSchema.@Nullable Database database;

    public JdbcJobStore(ConnectionProvider connections, String tablePrefix) {
        this.connections = Objects.requireNonNull(connections, "connections");
        this.table = JdbcSchema.jobsTable(tablePrefix);
        this.attemptsTable = JdbcSchema.attemptsTable(tablePrefix);
    }

    @Override
    public void insert(NewJob job) {
        String sql = "INSERT INTO " + table + " (id, job_type, job_name, payload, status, "
                + "queue_name, priority, attempt_count, max_attempts, timeout_seconds, "
                + "idempotency_key, correlation_id, available_at, lock_version, created_at, "
                + "updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, 0, ?, ?, ?, ?, ?, 0, ?, ?)";
        connections.execute(connection -> {
            try (PreparedStatement ps = connection.prepareStatement(sql)) {
                ps.setString(1, job.id().toString());
                ps.setString(2, job.jobType());
                ps.setString(3, job.name());
                ps.setString(4, job.payload());
                ps.setString(5, job.status().name());
                ps.setString(6, job.queue());
                ps.setInt(7, job.priority());
                ps.setInt(8, job.maxAttempts());
                if (job.timeout() == null) {
                    ps.setNull(9, Types.INTEGER);
                } else {
                    ps.setInt(9, toSeconds(job.timeout()));
                }
                ps.setString(10, job.idempotencyKey());
                ps.setString(11, job.correlationId());
                setTimestamp(ps, 12, job.availableAt());
                setTimestamp(ps, 13, job.createdAt());
                setTimestamp(ps, 14, job.createdAt());
                ps.executeUpdate();
            } catch (SQLException e) {
                if (job.idempotencyKey() != null && isConstraintViolation(e)) {
                    throw new DuplicateJobException(
                            "A job with idempotency key '" + job.idempotencyKey()
                                    + "' already exists", e);
                }
                throw e;
            }
            return null;
        });
    }

    @Override
    public Optional<JobId> findIdByIdempotencyKey(String idempotencyKey) {
        String sql = "SELECT id FROM " + table + " WHERE idempotency_key = ?";
        return connections.execute(connection -> {
            try (PreparedStatement ps = connection.prepareStatement(sql)) {
                ps.setString(1, idempotencyKey);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? Optional.of(JobId.parse(rs.getString(1)))
                            : Optional.<JobId>empty();
                }
            }
        });
    }

    @Override
    public Optional<StoredJob> find(JobId id) {
        return connections.execute(connection -> {
            List<StoredJob> jobs = findAll(connection, List.of(id.toString()));
            return jobs.isEmpty() ? Optional.<StoredJob>empty() : Optional.of(jobs.getFirst());
        });
    }

    @Override
    public List<StoredJob> claim(ClaimRequest request) {
        // Only PENDING rows: due SCHEDULED and RETRYING rows are promoted first. A single status
        // lets the claim index deliver rows in order, so the query stops after a few rows
        // instead of sorting every waiting job.
        StringBuilder select = new StringBuilder("SELECT id, priority FROM ")
                .append(table)
                .append(" WHERE status = 'PENDING'")
                .append(" AND available_at <= ? AND attempt_count < max_attempts");
        List<String> queues = List.copyOf(request.queues());
        List<String> excluded = queues.isEmpty() ? List.copyOf(request.excludedQueues())
                : List.of();
        if (!queues.isEmpty()) {
            select.append(" AND queue_name IN (").append(placeholders(queues.size()))
                    .append(')');
        }
        if (!excluded.isEmpty()) {
            select.append(" AND queue_name NOT IN (").append(placeholders(excluded.size()))
                    .append(')');
        }
        int window = Math.max(request.limit() * 10, CANDIDATE_WINDOW);
        select.append(" ORDER BY priority DESC, available_at, id").append(limit(window));

        promoteDueJobs(request.now());
        return connections.execute(connection -> {
            // Read a window much larger than needed and pick at random within each priority:
            // workers polling at the same time then mostly try different rows instead of
            // waiting for each other's row locks on the same few.
            List<Candidate> candidates = new ArrayList<>();
            try (PreparedStatement ps = connection.prepareStatement(select.toString())) {
                ps.setMaxRows(window);
                setTimestamp(ps, 1, request.now());
                int index = 2;
                for (String queue : queues) {
                    ps.setString(index++, queue);
                }
                for (String queue : excluded) {
                    ps.setString(index++, queue);
                }
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        candidates.add(new Candidate(rs.getString(1), rs.getInt(2)));
                    }
                }
            }
            shuffleWithinPriority(candidates);
            // One single-row UPDATE per job. A multi-row UPDATE would lock its rows in the
            // order of the database's plan, so two workers could deadlock; one row per statement
            // (auto-commit) cannot. A row another worker took is no longer PENDING: 0 rows.
            String update = "UPDATE " + table + " SET status = 'RUNNING', lease_owner = ?, "
                    + "lease_until = ?, execution_token = ?, attempt_count = attempt_count + 1, "
                    + "lock_version = lock_version + 1, started_at = ?, updated_at = ? "
                    + "WHERE id = ? AND status = 'PENDING'";
            Map<String, String> tokens = new HashMap<>();
            try (PreparedStatement ps = connection.prepareStatement(update)) {
                for (Candidate candidate : candidates) {
                    if (tokens.size() >= request.limit()) {
                        break;
                    }
                    ps.setString(1, request.workerId());
                    setTimestamp(ps, 2, request.leaseUntil());
                    String token = UUID.randomUUID().toString();
                    ps.setString(3, token);
                    setTimestamp(ps, 4, request.now());
                    setTimestamp(ps, 5, request.now());
                    ps.setString(6, candidate.id());
                    if (ps.executeUpdate() == 1) {
                        tokens.put(candidate.id(), token);
                    }
                }
            }
            // Each UPDATE has committed, so a job can be cancelled before it is read back here.
            // Only rows that are still ours are returned; the others must not run.
            List<StoredJob> claimed = new ArrayList<>();
            if (!tokens.isEmpty()) {
                for (StoredJob job : findAll(connection, List.copyOf(tokens.keySet()))) {
                    UUID token = job.executionToken();
                    if (job.status() == JobStatus.RUNNING && token != null
                            && token.toString().equals(tokens.get(job.id().toString()))) {
                        claimed.add(job);
                    }
                }
            }
            claimed.sort(Comparator.comparingInt(StoredJob::priority).reversed()
                    .thenComparing(StoredJob::availableAt)
                    .thenComparing(job -> job.id().toString()));
            return claimed;
        });
    }

    @Override
    public boolean renewLease(JobId id, UUID executionToken, Instant leaseUntil, Instant now) {
        String sql = "UPDATE " + table + " SET lease_until = ?, updated_at = ? "
                + "WHERE id = ? AND execution_token = ? AND status = 'RUNNING'";
        return update(sql, ps -> {
            setTimestamp(ps, 1, leaseUntil);
            setTimestamp(ps, 2, now);
            ps.setString(3, id.toString());
            ps.setString(4, executionToken.toString());
        }) == 1;
    }

    @Override
    public boolean markSucceeded(JobId id, UUID executionToken, @Nullable String result,
            Instant now) {
        // Errors of earlier attempts stay in the attempt history, not on a succeeded job.
        String sql = "UPDATE " + table + " SET status = 'SUCCEEDED', result = ?, "
                + "last_error = NULL, completed_at = ?, updated_at = ?, " + RELEASE_LEASE
                + " WHERE id = ? AND execution_token = ? AND status = 'RUNNING'";
        return update(sql, ps -> {
            ps.setString(1, result);
            setTimestamp(ps, 2, now);
            setTimestamp(ps, 3, now);
            ps.setString(4, id.toString());
            ps.setString(5, executionToken.toString());
        }) == 1;
    }

    @Override
    public boolean markForRetry(JobId id, UUID executionToken, Instant availableAt, String error,
            boolean countAttempt, Instant now) {
        String sql = "UPDATE " + table + " SET status = 'RETRYING', available_at = ?, "
                + "last_error = ?, attempt_count = attempt_count - ?, updated_at = ?, "
                + RELEASE_LEASE + " WHERE id = ? AND execution_token = ? AND status = 'RUNNING'";
        return update(sql, ps -> {
            setTimestamp(ps, 1, availableAt);
            ps.setString(2, error);
            ps.setInt(3, countAttempt ? 0 : 1);
            setTimestamp(ps, 4, now);
            ps.setString(5, id.toString());
            ps.setString(6, executionToken.toString());
        }) == 1;
    }

    @Override
    public boolean markFailed(JobId id, UUID executionToken, String error, Instant now) {
        String sql = "UPDATE " + table + " SET status = 'FAILED', last_error = ?, "
                + "completed_at = ?, updated_at = ?, " + RELEASE_LEASE
                + " WHERE id = ? AND execution_token = ? AND status = 'RUNNING'";
        return update(sql, ps -> {
            ps.setString(1, error);
            setTimestamp(ps, 2, now);
            setTimestamp(ps, 3, now);
            ps.setString(4, id.toString());
            ps.setString(5, executionToken.toString());
        }) == 1;
    }

    @Override
    public int recoverExpiredLeases(Instant now) {
        String select = "SELECT id, lock_version, attempt_count, max_attempts, lease_owner FROM "
                + table + " WHERE status = 'RUNNING' AND lease_until < ?"
                + limit(MAX_RECOVERY_BATCH);
        String update = "UPDATE " + table + " SET status = ?, available_at = ?, last_error = ?, "
                + "completed_at = ?, updated_at = ?, " + RELEASE_LEASE
                + " WHERE id = ? AND lock_version = ? AND status = 'RUNNING'";
        return connections.execute(connection -> {
            List<ExpiredLease> expired = new ArrayList<>();
            try (PreparedStatement ps = connection.prepareStatement(select)) {
                ps.setMaxRows(MAX_RECOVERY_BATCH);
                setTimestamp(ps, 1, now);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        expired.add(new ExpiredLease(rs.getString(1), rs.getInt(2), rs.getInt(3),
                                rs.getInt(4), rs.getString(5)));
                    }
                }
            }
            int recovered = 0;
            List<JobAttempt> attempts = new ArrayList<>();
            try (PreparedStatement ps = connection.prepareStatement(update)) {
                for (ExpiredLease lease : expired) {
                    boolean exhausted = lease.attemptCount() >= lease.maxAttempts();
                    ps.setString(1, (exhausted ? JobStatus.FAILED : JobStatus.RETRYING).name());
                    setTimestamp(ps, 2, now);
                    ps.setString(3, "Lease expired: worker '" + lease.owner()
                            + "' stopped responding during attempt " + lease.attemptCount());
                    setTimestamp(ps, 4, exhausted ? now : null);
                    setTimestamp(ps, 5, now);
                    ps.setString(6, lease.id());
                    ps.setInt(7, lease.lockVersion());
                    if (ps.executeUpdate() == 1) {
                        recovered++;
                        attempts.add(new JobAttempt(JobId.parse(lease.id()),
                                lease.attemptCount(), lease.owner(), null, now,
                                AttemptOutcome.LEASE_EXPIRED,
                                "Worker stopped responding; lease expired"));
                    }
                }
            }
            for (JobAttempt attempt : attempts) {
                insertAttempt(connection, attempt);
            }
            return recovered;
        });
    }

    @Override
    public boolean requeue(JobId id, Instant now) {
        String sql = "UPDATE " + table + " SET status = 'PENDING', available_at = ?, "
                + "attempt_count = 0, completed_at = NULL, updated_at = ?, "
                + "lock_version = lock_version + 1 "
                + "WHERE id = ? AND status IN ('FAILED', 'CANCELLED')";
        return update(sql, ps -> {
            setTimestamp(ps, 1, now);
            setTimestamp(ps, 2, now);
            ps.setString(3, id.toString());
        }) == 1;
    }

    @Override
    public boolean cancel(JobId id, Instant now) {
        // Also for RUNNING jobs: the worker's next lease renewal fails and it interrupts the job.
        String sql = "UPDATE " + table + " SET status = 'CANCELLED', completed_at = ?, "
                + "updated_at = ?, " + RELEASE_LEASE
                + " WHERE id = ? AND status IN " + NOT_FINISHED;
        return update(sql, ps -> {
            setTimestamp(ps, 1, now);
            setTimestamp(ps, 2, now);
            ps.setString(3, id.toString());
        }) == 1;
    }

    @Override
    public boolean delete(JobId id) {
        String sql = "DELETE FROM " + table + " WHERE id = ? AND status <> 'RUNNING'";
        return connections.execute(connection -> {
            int deleted;
            try (PreparedStatement ps = connection.prepareStatement(sql)) {
                ps.setString(1, id.toString());
                deleted = ps.executeUpdate();
            }
            if (deleted == 1) {
                deleteAttempts(connection, List.of(id.toString()));
            }
            return deleted == 1;
        });
    }

    @Override
    public void recordAttempt(JobAttempt attempt) {
        connections.execute(connection -> {
            insertAttempt(connection, attempt);
            return null;
        });
    }

    @Override
    public List<JobAttempt> findAttempts(JobId id) {
        String sql = "SELECT job_id, attempt, worker_id, started_at, finished_at, outcome, "
                + "error FROM " + attemptsTable + " WHERE job_id = ? ORDER BY finished_at, attempt";
        return connections.execute(connection -> {
            List<JobAttempt> attempts = new ArrayList<>();
            try (PreparedStatement ps = connection.prepareStatement(sql)) {
                ps.setString(1, id.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        attempts.add(new JobAttempt(JobId.parse(rs.getString("job_id")),
                                rs.getInt("attempt"), rs.getString("worker_id"),
                                getTimestamp(rs, "started_at"),
                                Objects.requireNonNull(getTimestamp(rs, "finished_at")),
                                AttemptOutcome.valueOf(rs.getString("outcome")),
                                rs.getString("error")));
                    }
                }
            }
            return attempts;
        });
    }

    @Override
    public List<StoredJob> search(JobFilter filter, @Nullable Instant createdBefore,
            @Nullable JobId idBefore, int limit) {
        StringBuilder sql = new StringBuilder("SELECT ").append(COLUMNS).append(" FROM ")
                .append(table).append(" WHERE 1 = 1");
        List<Object> parameters = new ArrayList<>();
        if (!filter.statuses().isEmpty()) {
            sql.append(" AND status IN (").append(placeholders(filter.statuses().size()))
                    .append(')');
            filter.statuses().stream().map(Enum::name).sorted().forEach(parameters::add);
        }
        if (filter.queue() != null) {
            sql.append(" AND queue_name = ?");
            parameters.add(filter.queue());
        }
        if (filter.jobType() != null) {
            sql.append(" AND job_type = ?");
            parameters.add(filter.jobType());
        }
        if (filter.correlationId() != null) {
            sql.append(" AND correlation_id = ?");
            parameters.add(filter.correlationId());
        }
        if (createdBefore != null && idBefore != null) {
            // Same as (created_at, id) < (?, ?), written so the leading condition is a plain
            // range on the created index: the database then reads the index backwards and stops
            // after one page. With "a < ? OR (a = ? AND ...)" Oracle reads and sorts every older
            // row on each page.
            sql.append(" AND created_at <= ? AND (created_at < ? OR id < ?)");
            parameters.add(createdBefore);
            parameters.add(createdBefore);
            parameters.add(idBefore.toString());
        }
        sql.append(" ORDER BY created_at DESC, id DESC").append(limit(limit));
        return connections.execute(connection -> {
            List<StoredJob> jobs = new ArrayList<>();
            try (PreparedStatement ps = connection.prepareStatement(sql.toString())) {
                ps.setMaxRows(limit);
                for (int i = 0; i < parameters.size(); i++) {
                    Object value = parameters.get(i);
                    if (value instanceof Instant instant) {
                        setTimestamp(ps, i + 1, instant);
                    } else {
                        ps.setString(i + 1, (String) value);
                    }
                }
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        jobs.add(map(rs));
                    }
                }
            }
            return jobs;
        });
    }

    @Override
    public Map<JobStatus, Long> countByStatus() {
        String sql = "SELECT status, COUNT(*) FROM " + table + " GROUP BY status";
        return connections.execute(connection -> {
            Map<JobStatus, Long> counts = new EnumMap<>(JobStatus.class);
            try (PreparedStatement ps = connection.prepareStatement(sql);
                    ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    counts.put(JobStatus.valueOf(rs.getString(1)), rs.getLong(2));
                }
            }
            return counts;
        });
    }

    @Override
    public int deleteFinished(JobStatus status, Instant completedBefore, int limit) {
        if (!status.isTerminal()) {
            throw new IllegalArgumentException("Only finished jobs can be deleted: " + status);
        }
        String select = "SELECT id FROM " + table
                + " WHERE status = ? AND completed_at < ?" + limit(limit);
        return connections.execute(connection -> {
            List<String> ids = new ArrayList<>();
            try (PreparedStatement ps = connection.prepareStatement(select)) {
                ps.setMaxRows(limit);
                ps.setString(1, status.name());
                setTimestamp(ps, 2, completedBefore);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        ids.add(rs.getString(1));
                    }
                }
            }
            int deleted = 0;
            for (int from = 0; from < ids.size(); from += MAX_IN_LIST) {
                List<String> chunk = ids.subList(from, Math.min(ids.size(), from + MAX_IN_LIST));
                // The status condition is repeated: a job requeued meanwhile is kept.
                String delete = "DELETE FROM " + table + " WHERE status = ? AND id IN ("
                        + placeholders(chunk.size()) + ")";
                try (PreparedStatement ps = connection.prepareStatement(delete)) {
                    ps.setString(1, status.name());
                    for (int i = 0; i < chunk.size(); i++) {
                        ps.setString(i + 2, chunk.get(i));
                    }
                    deleted += ps.executeUpdate();
                }
                deleteAttempts(connection, chunk);
            }
            return deleted;
        });
    }

    // ---- helpers -----------------------------------------------------------------------------

    private static final String RELEASE_LEASE = "lease_owner = NULL, lease_until = NULL, "
            + "execution_token = NULL, lock_version = lock_version + 1";

    /**
     * Row limit clause for this database. {@code setMaxRows} stays as well, so a database not
     * recognised still returns at most that many rows.
     */
    private String limit(int rows) {
        JdbcSchema.Database current = database;
        if (current == null) {
            current = connections.execute(connection ->
                    JdbcSchema.Database.from(connection.getMetaData()));
            database = current;
        }
        return switch (current) {
            case ORACLE -> " FETCH FIRST " + rows + " ROWS ONLY";
            case OTHER -> "";
            default -> " LIMIT " + rows;
        };
    }

    private record Candidate(String id, int priority) {
    }

    /**
     * Turns SCHEDULED and RETRYING jobs whose time has come into PENDING, at most
     * {@value #PROMOTE_BATCH} per status and call, oldest first. Several workers may do this at
     * the same time: the status condition makes it idempotent.
     */
    private void promoteDueJobs(Instant now) {
        try {
            String select = "SELECT id FROM " + table + " WHERE status IN ('SCHEDULED', "
                    + "'RETRYING') AND available_at <= ?" + limit(PROMOTE_BATCH);
            connections.execute(connection -> {
                List<String> ids = new ArrayList<>();
                // Usually finds nothing: one short range scan on (status, available_at).
                try (PreparedStatement ps = connection.prepareStatement(select)) {
                    ps.setMaxRows(PROMOTE_BATCH);
                    setTimestamp(ps, 1, now);
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            ids.add(rs.getString(1));
                        }
                    }
                }
                // One row per statement, like claiming: no deadlocks between workers.
                try (PreparedStatement ps = connection.prepareStatement("UPDATE " + table
                        + " SET status = 'PENDING', lock_version = lock_version + 1, "
                        + "updated_at = ? WHERE id = ? AND status IN ('SCHEDULED', 'RETRYING') "
                        + "AND available_at <= ?")) {
                    for (String id : ids) {
                        setTimestamp(ps, 1, now);
                        ps.setString(2, id);
                        setTimestamp(ps, 3, now);
                        ps.executeUpdate();
                    }
                }
                return null;
            });
        } catch (RuntimeException e) {
            // Leave it to the next poll; claiming still works with what is PENDING.
            log.warn("Could not promote due SCHEDULED/RETRYING jobs", e);
        }
    }

    // Workers polling at the same moment read the same first rows. Trying them in a different
    // order avoids most lost races; higher priorities still come first.
    private static void shuffleWithinPriority(List<Candidate> candidates) {
        int from = 0;
        while (from < candidates.size()) {
            int to = from;
            while (to < candidates.size()
                    && candidates.get(to).priority() == candidates.get(from).priority()) {
                to++;
            }
            Collections.shuffle(candidates.subList(from, to), ThreadLocalRandom.current());
            from = to;
        }
    }

    private void insertAttempt(Connection connection, JobAttempt attempt) throws SQLException {
        String sql = "INSERT INTO " + attemptsTable + " (" + JdbcSchema.ATTEMPT_COLUMNS
                + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?)";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, UUID.randomUUID().toString());
            ps.setString(2, attempt.jobId().toString());
            ps.setInt(3, attempt.attempt());
            ps.setString(4, attempt.workerId());
            ps.setString(5, attempt.outcome().name());
            ps.setString(6, attempt.error());
            setTimestamp(ps, 7, attempt.startedAt());
            setTimestamp(ps, 8, attempt.finishedAt());
            ps.executeUpdate();
        }
    }

    private void deleteAttempts(Connection connection, List<String> jobIds) throws SQLException {
        String sql = "DELETE FROM " + attemptsTable + " WHERE job_id IN ("
                + placeholders(jobIds.size()) + ")";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            for (int i = 0; i < jobIds.size(); i++) {
                ps.setString(i + 1, jobIds.get(i));
            }
            ps.executeUpdate();
        }
    }

    private static String placeholders(int count) {
        return String.join(", ", Collections.nCopies(count, "?"));
    }

    private List<StoredJob> findAll(Connection connection, List<String> ids) throws SQLException {
        Map<String, StoredJob> found = new LinkedHashMap<>();
        for (int from = 0; from < ids.size(); from += MAX_IN_LIST) {
            List<String> chunk = ids.subList(from, Math.min(ids.size(), from + MAX_IN_LIST));
            String sql = "SELECT " + COLUMNS + " FROM " + table + " WHERE id IN ("
                    + placeholders(chunk.size()) + ")";
            try (PreparedStatement ps = connection.prepareStatement(sql)) {
                for (int i = 0; i < chunk.size(); i++) {
                    ps.setString(i + 1, chunk.get(i));
                }
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        StoredJob job = map(rs);
                        found.put(job.id().toString(), job);
                    }
                }
            }
        }
        // Keep the requested order (claim order is priority order).
        List<StoredJob> ordered = new ArrayList<>(found.size());
        for (String id : ids) {
            StoredJob job = found.get(id);
            if (job != null) {
                ordered.add(job);
            }
        }
        return ordered;
    }

    private static StoredJob map(ResultSet rs) throws SQLException {
        String token = rs.getString("execution_token");
        return new StoredJob(
                JobId.parse(rs.getString("id")),
                rs.getString("job_type"),
                rs.getString("job_name"),
                rs.getString("payload"),
                rs.getString("result"),
                JobStatus.valueOf(rs.getString("status")),
                rs.getString("queue_name"),
                rs.getInt("priority"),
                rs.getInt("attempt_count"),
                rs.getInt("max_attempts"),
                rs.getString("idempotency_key"),
                rs.getString("correlation_id"),
                Objects.requireNonNull(getTimestamp(rs, "available_at")),
                rs.getString("lease_owner"),
                getTimestamp(rs, "lease_until"),
                token != null ? UUID.fromString(token) : null,
                rs.getInt("lock_version"),
                rs.getString("last_error"),
                Objects.requireNonNull(getTimestamp(rs, "created_at")),
                Objects.requireNonNull(getTimestamp(rs, "updated_at")),
                getTimestamp(rs, "started_at"),
                getTimestamp(rs, "completed_at"),
                timeout(rs));
    }

    private static @Nullable Duration timeout(ResultSet rs) throws SQLException {
        int seconds = rs.getInt("timeout_seconds");
        return rs.wasNull() ? null : Duration.ofSeconds(seconds);
    }

    // Whole seconds, rounded up, so short timeouts never become "no timeout".
    private static int toSeconds(Duration timeout) {
        long seconds = timeout.toSeconds() + (timeout.toNanosPart() > 0 ? 1 : 0);
        return (int) Math.min(Integer.MAX_VALUE, Math.max(1, seconds));
    }

    private int update(String sql, StatementBinder binder) {
        return connections.execute(connection -> {
            try (PreparedStatement ps = connection.prepareStatement(sql)) {
                binder.bind(ps);
                return ps.executeUpdate();
            }
        });
    }

    private static void setTimestamp(PreparedStatement ps, int index, @Nullable Instant instant)
            throws SQLException {
        JdbcTimestamps.set(ps, index, instant);
    }

    private static @Nullable Instant getTimestamp(ResultSet rs, String column)
            throws SQLException {
        return JdbcTimestamps.get(rs, column);
    }

    static boolean isDuplicate(SQLException e) {
        return isConstraintViolation(e);
    }

    private static boolean isConstraintViolation(SQLException e) {
        for (SQLException current = e; current != null; current = current.getNextException()) {
            String state = current.getSQLState();
            if (current instanceof SQLIntegrityConstraintViolationException
                    || (state != null && state.startsWith("23"))) {
                return true;
            }
        }
        return false;
    }

    @FunctionalInterface
    private interface StatementBinder {
        void bind(PreparedStatement statement) throws SQLException;
    }

    private record ExpiredLease(String id, int lockVersion, int attemptCount, int maxAttempts,
            @Nullable String owner) {
    }
}
