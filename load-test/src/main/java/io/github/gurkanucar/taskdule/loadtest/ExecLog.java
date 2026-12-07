package io.github.gurkanucar.taskdule.loadtest;

import io.github.gurkanucar.taskdule.core.job.JobContext;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Records every job execution that ran to the end in {@code lt_exec}, independent of Taskdule's
 * own tables, so lost and duplicated executions can be counted with SQL. No primary key on
 * purpose: duplicates are what we look for.
 */
@Component
public class ExecLog {

    private final JdbcTemplate jdbc;
    private final String instance;

    public ExecLog(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.instance = System.getenv().getOrDefault("HOSTNAME", "local");
        // Oracle has no BIGINT. Any other error means another instance created the table.
        String bigint = isOracle(jdbc) ? "NUMBER(19)" : "BIGINT";
        try {
            jdbc.execute("CREATE TABLE lt_exec (job_id VARCHAR(36) NOT NULL, "
                    + "scenario VARCHAR(40) NOT NULL, instance VARCHAR(64) NOT NULL, "
                    + "attempt INTEGER NOT NULL, started_ms " + bigint + " NOT NULL, "
                    + "finished_ms " + bigint + " NOT NULL)");
            jdbc.execute("CREATE INDEX lt_exec_job_idx ON lt_exec (job_id)");
            jdbc.execute("CREATE INDEX lt_exec_scn_idx ON lt_exec (scenario)");
        } catch (DataAccessException alreadyThere) {
            // Created by another instance.
        }
    }

    private static boolean isOracle(JdbcTemplate jdbc) {
        return Boolean.TRUE.equals(jdbc.execute((java.sql.Connection connection) -> connection
                .getMetaData().getDatabaseProductName().toLowerCase().contains("oracle")));
    }

    public void record(JobContext context, String scenario, long startedMs) {
        jdbc.update("INSERT INTO lt_exec (job_id, scenario, instance, attempt, started_ms, "
                + "finished_ms) VALUES (?, ?, ?, ?, ?, ?)", context.jobId().toString(), scenario,
                instance, context.attempt(), startedMs, System.currentTimeMillis());
    }

    public String instance() {
        return instance;
    }
}
