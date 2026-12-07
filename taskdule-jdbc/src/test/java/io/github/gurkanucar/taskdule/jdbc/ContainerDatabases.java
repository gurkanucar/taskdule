package io.github.gurkanucar.taskdule.jdbc;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import javax.sql.DataSource;
import org.testcontainers.containers.JdbcDatabaseContainer;

final class ContainerDatabases {

    private ContainerDatabases() {
    }

    static DataSource dataSource(JdbcDatabaseContainer<?> container) {
        return pooled(container.getJdbcUrl(), container.getUsername(), container.getPassword());
    }

    /** Pooled like a real application; Oracle refuses rapid unpooled connects (ORA-12516). */
    static DataSource pooled(String url, String user, String password) {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(url);
        config.setUsername(user);
        config.setPassword(password);
        config.setMaximumPoolSize(10);
        return new HikariDataSource(config);
    }
}
