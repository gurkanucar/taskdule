package io.github.gurkanucar.taskdule.jdbc;

import javax.sql.DataSource;

class H2JobStoreTest extends JobStoreContractTest {

    private static final DataSource DATA_SOURCE =
            ContainerDatabases.pooled(
                    "jdbc:h2:mem:taskdule;DB_CLOSE_DELAY=-1", "sa", "");

    @Override
    DataSource dataSource() {
        return DATA_SOURCE;
    }
}
