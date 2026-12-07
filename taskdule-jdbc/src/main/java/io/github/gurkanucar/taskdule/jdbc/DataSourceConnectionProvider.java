package io.github.gurkanucar.taskdule.jdbc;

import io.github.gurkanucar.taskdule.core.storage.StorageException;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Objects;
import javax.sql.DataSource;

/**
 * Takes a fresh connection from a {@link DataSource} for each operation. Not transactional with
 * application code; use the Spring provider for transactional enqueue.
 */
public final class DataSourceConnectionProvider implements ConnectionProvider {

    private final DataSource dataSource;

    public DataSourceConnectionProvider(DataSource dataSource) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
    }

    @Override
    public <T> T execute(ConnectionCallback<T> callback) {
        try (Connection connection = dataSource.getConnection()) {
            boolean commit = !connection.getAutoCommit();
            try {
                T result = callback.doInConnection(connection);
                if (commit) {
                    connection.commit();
                }
                return result;
            } catch (SQLException | RuntimeException e) {
                if (commit) {
                    rollbackQuietly(connection, e);
                }
                throw e;
            }
        } catch (SQLException e) {
            throw new StorageException("Taskdule database operation failed", e);
        }
    }

    private static void rollbackQuietly(Connection connection, Exception original) {
        try {
            connection.rollback();
        } catch (SQLException rollbackFailure) {
            original.addSuppressed(rollbackFailure);
        }
    }
}
