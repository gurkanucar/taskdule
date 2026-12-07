package io.github.gurkanucar.taskdule.jdbc;

import javax.sql.DataSource;
import org.junit.jupiter.api.Tag;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

@Tag("database")
@Testcontainers(disabledWithoutDocker = true)
class MySqlJobStoreTest extends JobStoreContractTest {

    @Container
    static final MySQLContainer DATABASE = new MySQLContainer("mysql:8.4");

    private static DataSource dataSource;

    @Override
    DataSource dataSource() {
        if (dataSource == null) {
            dataSource = ContainerDatabases.dataSource(DATABASE);
        }
        return dataSource;
    }
}
