package io.github.gurkanucar.taskdule.jdbc;

import javax.sql.DataSource;
import org.junit.jupiter.api.Tag;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.oracle.OracleContainer;

@Tag("database")
@Testcontainers(disabledWithoutDocker = true)
class OracleJobStoreTest extends JobStoreContractTest {

    @Container
    static final OracleContainer DATABASE = new OracleContainer("gvenzl/oracle-free:23-slim-faststart");

    private static DataSource dataSource;

    @Override
    DataSource dataSource() {
        if (dataSource == null) {
            dataSource = ContainerDatabases.dataSource(DATABASE);
        }
        return dataSource;
    }
}
