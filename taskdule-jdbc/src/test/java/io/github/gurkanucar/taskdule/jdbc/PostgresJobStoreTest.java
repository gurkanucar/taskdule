package io.github.gurkanucar.taskdule.jdbc;

import javax.sql.DataSource;
import org.junit.jupiter.api.Tag;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Tag("database")
@Testcontainers(disabledWithoutDocker = true)
class PostgresJobStoreTest extends JobStoreContractTest {

    @Container
    static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:17");

    private static DataSource dataSource;

    @Override
    DataSource dataSource() {
        if (dataSource == null) {
            dataSource = ContainerDatabases.dataSource(DATABASE);
        }
        return dataSource;
    }
}
