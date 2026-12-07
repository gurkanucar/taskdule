package io.github.gurkanucar.taskdule.autoconfigure;

import io.github.gurkanucar.taskdule.core.storage.StorageException;
import io.github.gurkanucar.taskdule.jdbc.ConnectionCallback;
import io.github.gurkanucar.taskdule.jdbc.ConnectionProvider;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Objects;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.DataSourceUtils;

/**
 * Uses the connection of the current Spring transaction when there is one (JDBC or JPA), so jobs
 * created in a {@code @Transactional} method are committed or rolled back with the business data.
 * Outside a transaction each operation commits on its own.
 */
public final class SpringConnectionProvider implements ConnectionProvider {

    private final DataSource dataSource;

    public SpringConnectionProvider(DataSource dataSource) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
    }

    @Override
    public <T> T execute(ConnectionCallback<T> callback) {
        Connection connection = DataSourceUtils.getConnection(dataSource);
        try {
            boolean transactional = DataSourceUtils.isConnectionTransactional(connection,
                    dataSource);
            boolean commit = !transactional && !connection.getAutoCommit();
            try {
                T result = callback.doInConnection(connection);
                if (commit) {
                    connection.commit();
                }
                return result;
            } catch (SQLException | RuntimeException e) {
                if (commit) {
                    try {
                        connection.rollback();
                    } catch (SQLException rollbackFailure) {
                        e.addSuppressed(rollbackFailure);
                    }
                }
                throw e;
            }
        } catch (SQLException e) {
            throw new StorageException("Taskdule database operation failed", e);
        } finally {
            DataSourceUtils.releaseConnection(connection, dataSource);
        }
    }
}
