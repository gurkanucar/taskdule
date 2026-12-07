package io.github.gurkanucar.taskdule.jdbc;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.gurkanucar.taskdule.jdbc.JdbcSchema.Database;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * The ready-made scripts in the jar must match the schema Taskdule creates itself. After a
 * schema change, regenerate them with {@code TASKDULE_UPDATE_SCRIPTS=1 ./gradlew
 * :taskdule-jdbc:test --tests '*SchemaScriptsTest'}.
 */
class SchemaScriptsTest {

    @ParameterizedTest
    @EnumSource(value = Database.class, names = {"POSTGRESQL", "MYSQL", "ORACLE", "H2"})
    void scriptsMatchTheSchema(Database database) throws IOException {
        String expected = JdbcSchema.script("taskdule_", database);
        String name = JdbcSchema.SCRIPTS + database.scriptName() + ".sql";
        if (System.getenv("TASKDULE_UPDATE_SCRIPTS") != null) {
            Path file = Path.of("src/main/resources", name);
            Files.createDirectories(file.getParent());
            Files.writeString(file, expected);
        }
        try (InputStream in = getClass().getClassLoader().getResourceAsStream(name)) {
            assertThat(in).as(name + " exists").isNotNull();
            assertThat(new String(in.readAllBytes(), StandardCharsets.UTF_8))
                    .as(name + " is up to date").isEqualTo(expected);
        }
    }
}
