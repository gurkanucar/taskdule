package io.github.gurkanucar.taskdule.jdbc;

import io.github.gurkanucar.taskdule.core.job.JobId;
import io.github.gurkanucar.taskdule.core.recurring.MisfirePolicy;
import io.github.gurkanucar.taskdule.core.recurring.OverlapPolicy;
import io.github.gurkanucar.taskdule.core.storage.RecurringJobRecord;
import io.github.gurkanucar.taskdule.core.storage.RecurringJobStore;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** {@link RecurringJobStore} on plain, portable JDBC. */
public final class JdbcRecurringJobStore implements RecurringJobStore {

    private static final String COLUMNS = JdbcSchema.RECURRING_COLUMNS;

    private final ConnectionProvider connections;
    private final String table;

    public JdbcRecurringJobStore(ConnectionProvider connections, String tablePrefix) {
        this.connections = Objects.requireNonNull(connections, "connections");
        this.table = JdbcSchema.recurringTable(tablePrefix);
    }

    @Override
    public Optional<RecurringJobRecord> find(String name) {
        List<RecurringJobRecord> found = query("SELECT " + COLUMNS + " FROM " + table
                + " WHERE id = ?", 1, name);
        return found.isEmpty() ? Optional.empty() : Optional.of(found.getFirst());
    }

    @Override
    public List<RecurringJobRecord> findAll() {
        return query("SELECT " + COLUMNS + " FROM " + table + " ORDER BY id", 0);
    }

    @Override
    public List<RecurringJobRecord> findDue(Instant now, int limit) {
        return query("SELECT " + COLUMNS + " FROM " + table
                + " WHERE paused = 0 AND next_run_at <= ? ORDER BY next_run_at", limit, now);
    }

    @Override
    public boolean insert(RecurringJobRecord record) {
        String sql = "INSERT INTO " + table + " (" + COLUMNS + ") "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        return connections.execute(connection -> {
            try (PreparedStatement ps = connection.prepareStatement(sql)) {
                ps.setString(1, record.name());
                bindDefinition(ps, 2, record);
                ps.setInt(12, record.lockVersion());
                JdbcTimestamps.set(ps, 13, record.createdAt());
                JdbcTimestamps.set(ps, 14, record.updatedAt());
                ps.executeUpdate();
                return true;
            } catch (SQLException e) {
                if (JdbcJobStore.isDuplicate(e)) {
                    return false;
                }
                throw e;
            }
        });
    }

    @Override
    public boolean update(RecurringJobRecord record, int expectedLockVersion) {
        String sql = "UPDATE " + table + " SET job_type = ?, payload = ?, "
                + "schedule_expression = ?, zone_id = ?, misfire_policy = ?, overlap_policy = ?, "
                + "paused = ?, next_run_at = ?, last_run_at = ?, last_job_id = ?, "
                + "lock_version = ?, updated_at = ? WHERE id = ? AND lock_version = ?";
        return connections.execute(connection -> {
            try (PreparedStatement ps = connection.prepareStatement(sql)) {
                bindDefinition(ps, 1, record);
                ps.setInt(11, record.lockVersion());
                JdbcTimestamps.set(ps, 12, record.updatedAt());
                ps.setString(13, record.name());
                ps.setInt(14, expectedLockVersion);
                return ps.executeUpdate() == 1;
            }
        });
    }

    @Override
    public boolean delete(String name) {
        return connections.execute(connection -> {
            try (PreparedStatement ps = connection.prepareStatement(
                    "DELETE FROM " + table + " WHERE id = ?")) {
                ps.setString(1, name);
                return ps.executeUpdate() == 1;
            }
        });
    }

    // Binds job_type .. last_job_id (10 columns) starting at index.
    private static void bindDefinition(PreparedStatement ps, int index, RecurringJobRecord record)
            throws SQLException {
        ps.setString(index, record.jobType());
        ps.setString(index + 1, record.payload());
        ps.setString(index + 2, record.schedule());
        ps.setString(index + 3, record.zoneId());
        ps.setString(index + 4, record.misfirePolicy().name());
        ps.setString(index + 5, record.overlapPolicy().name());
        ps.setInt(index + 6, record.paused() ? 1 : 0);
        JdbcTimestamps.set(ps, index + 7, record.nextRunAt());
        JdbcTimestamps.set(ps, index + 8, record.lastRunAt());
        ps.setString(index + 9, record.lastJobId() != null ? record.lastJobId().toString() : null);
    }

    private List<RecurringJobRecord> query(String sql, int maxRows, Object... parameters) {
        return connections.execute(connection -> {
            List<RecurringJobRecord> records = new ArrayList<>();
            try (PreparedStatement ps = connection.prepareStatement(sql)) {
                ps.setMaxRows(maxRows);
                for (int i = 0; i < parameters.length; i++) {
                    if (parameters[i] instanceof Instant instant) {
                        JdbcTimestamps.set(ps, i + 1, instant);
                    } else {
                        ps.setString(i + 1, (String) parameters[i]);
                    }
                }
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        records.add(map(rs));
                    }
                }
            }
            return records;
        });
    }

    private static RecurringJobRecord map(ResultSet rs) throws SQLException {
        String lastJobId = rs.getString("last_job_id");
        return new RecurringJobRecord(
                rs.getString("id"),
                rs.getString("job_type"),
                rs.getString("payload"),
                rs.getString("schedule_expression"),
                rs.getString("zone_id"),
                MisfirePolicy.valueOf(rs.getString("misfire_policy")),
                OverlapPolicy.valueOf(rs.getString("overlap_policy")),
                rs.getInt("paused") != 0,
                Objects.requireNonNull(JdbcTimestamps.get(rs, "next_run_at")),
                JdbcTimestamps.get(rs, "last_run_at"),
                lastJobId != null ? JobId.parse(lastJobId) : null,
                rs.getInt("lock_version"),
                Objects.requireNonNull(JdbcTimestamps.get(rs, "created_at")),
                Objects.requireNonNull(JdbcTimestamps.get(rs, "updated_at")));
    }
}
