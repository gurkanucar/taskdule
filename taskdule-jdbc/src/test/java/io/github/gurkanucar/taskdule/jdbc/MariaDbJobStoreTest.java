package io.github.gurkanucar.taskdule.jdbc;

import javax.sql.DataSource;
import org.junit.jupiter.api.Tag;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mariadb.MariaDBContainer;

@Tag("database")
@Testcontainers(disabledWithoutDocker = true)
class MariaDbJobStoreTest extends JobStoreContractTest {

    @Container
    static final MariaDBContainer DATABASE = new MariaDBContainer("mariadb:11.4");

    private static DataSource dataSource;

    @Override
    DataSource dataSource() {
        if (dataSource == null) {
            dataSource = ContainerDatabases.dataSource(DATABASE);
        }
        return dataSource;
    }
}
