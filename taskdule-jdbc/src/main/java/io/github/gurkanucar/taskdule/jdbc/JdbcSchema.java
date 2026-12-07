package io.github.gurkanucar.taskdule.jdbc;

import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The Taskdule tables: jobs, job attempts and recurring jobs.
 *
 * <p>Only standard SQL is used. The single difference between databases is the name of two column
 * types, a large text type and a timestamp type, chosen by {@link Database}. Timestamps are
 * stored in UTC without a time zone.
 */
public final class JdbcSchema {

    private static final Logger log = LoggerFactory.getLogger(JdbcSchema.class);
    private static final Pattern PREFIX = Pattern.compile("[A-Za-z][A-Za-z0-9_]{0,11}");

    /** Databases with known type names; everything else uses the SQL standard names. */
    public enum Database {
        POSTGRESQL("TEXT", "TIMESTAMP"),
        MYSQL("LONGTEXT", "DATETIME(6)"),
        ORACLE("CLOB", "TIMESTAMP"),
        H2("CLOB", "TIMESTAMP"),
        OTHER("CLOB", "TIMESTAMP");

        private final String textType;
        private final String timestampType;

        Database(String textType, String timestampType) {
            this.textType = textType;
            this.timestampType = timestampType;
        }

        public String textType() {
            return textType;
        }

        public String timestampType() {
            return timestampType;
        }

        /** File name of the ready-made script; MariaDB uses the MySQL one. */
        public String scriptName() {
            return name().toLowerCase(Locale.ROOT);
        }

        public static Database from(DatabaseMetaData metaData) throws SQLException {
            String product = metaData.getDatabaseProductName().toLowerCase(Locale.ROOT);
            if (product.contains("postgres")) {
                return POSTGRESQL;
            }
            if (product.contains("mysql") || product.contains("mariadb")) {
                return MYSQL;
            }
            if (product.contains("oracle")) {
                return ORACLE;
            }
            if (product.contains("h2")) {
                return H2;
            }
            return OTHER;
        }
    }

    static final String JOB_COLUMNS = "id, job_type, job_name, payload, result, status, "
            + "queue_name, priority, attempt_count, max_attempts, timeout_seconds, "
            + "idempotency_key, correlation_id, available_at, lease_owner, lease_until, "
            + "execution_token, lock_version, last_error, created_at, updated_at, started_at, "
            + "completed_at";
    static final String ATTEMPT_COLUMNS = "id, job_id, attempt, worker_id, outcome, error, "
            + "started_at, finished_at";
    static final String RECURRING_COLUMNS = "id, job_type, payload, schedule_expression, "
            + "zone_id, misfire_policy, overlap_policy, paused, next_run_at, last_run_at, "
            + "last_job_id, lock_version, created_at, updated_at";

    /** Location of the ready-made scripts in this jar, for {@code initialize-schema: false}. */
    public static final String SCRIPTS = "META-INF/taskdule/schema/";

    private JdbcSchema() {
    }

    /** Jobs table name for a prefix, for example {@code taskdule_} gives {@code taskdule_jobs}. */
    public static String jobsTable(String tablePrefix) {
        return checkPrefix(tablePrefix) + "jobs";
    }

    public static String attemptsTable(String tablePrefix) {
        return checkPrefix(tablePrefix) + "job_attempts";
    }

    public static String recurringTable(String tablePrefix) {
        return checkPrefix(tablePrefix) + "recurring_jobs";
    }

    private static String checkPrefix(String tablePrefix) {
        if (!PREFIX.matcher(tablePrefix).matches()) {
            throw new IllegalArgumentException("Table prefix must be 1-12 letters, digits or "
                    + "underscores, starting with a letter: " + tablePrefix);
        }
        return tablePrefix;
    }

    /** The statements that create all tables and indexes, by table name. */
    public static Map<String, List<String>> createStatements(String tablePrefix,
            Database database) {
        String p = checkPrefix(tablePrefix);
        String text = database.textType();
        String ts = database.timestampType();
        String jobs = jobsTable(p);
        String attempts = attemptsTable(p);
        String recurring = recurringTable(p);
        Map<String, List<String>> statements = new LinkedHashMap<>();
        statements.put(jobs, List.of("""
                CREATE TABLE %1$s (
                    id VARCHAR(36) NOT NULL,
                    job_type VARCHAR(255) NOT NULL,
                    job_name VARCHAR(255),
                    payload %2$s,
                    result %2$s,
                    status VARCHAR(32) NOT NULL,
                    queue_name VARCHAR(100) NOT NULL,
                    priority INTEGER NOT NULL,
                    attempt_count INTEGER NOT NULL,
                    max_attempts INTEGER NOT NULL,
                    timeout_seconds INTEGER,
                    idempotency_key VARCHAR(512),
                    correlation_id VARCHAR(255),
                    available_at %3$s NOT NULL,
                    lease_owner VARCHAR(255),
                    lease_until %3$s,
                    execution_token VARCHAR(36),
                    lock_version INTEGER NOT NULL,
                    last_error %2$s,
                    created_at %3$s NOT NULL,
                    updated_at %3$s NOT NULL,
                    started_at %3$s,
                    completed_at %3$s,
                    CONSTRAINT %4$sjobs_pk PRIMARY KEY (id)
                )""".formatted(jobs, text, ts, p),
                // Claiming: PENDING jobs in priority order, all queues or one queue.
                "CREATE INDEX " + p + "jobs_claim_idx ON " + jobs
                        + " (status, priority DESC, available_at, id, queue_name)",
                "CREATE INDEX " + p + "jobs_claimq_idx ON " + jobs
                        + " (status, queue_name, priority DESC, available_at, id)",
                // Promoting due SCHEDULED and RETRYING jobs, counting per status.
                "CREATE INDEX " + p + "jobs_due_idx ON " + jobs + " (status, available_at)",
                "CREATE INDEX " + p + "jobs_lease_idx ON " + jobs + " (status, lease_until)",
                "CREATE UNIQUE INDEX " + p + "jobs_idem_uk ON " + jobs + " (idempotency_key)",
                "CREATE INDEX " + p + "jobs_corr_idx ON " + jobs + " (correlation_id)",
                "CREATE INDEX " + p + "jobs_created_idx ON " + jobs + " (created_at, id)",
                "CREATE INDEX " + p + "jobs_done_idx ON " + jobs + " (status, completed_at)"));
        statements.put(attempts, List.of("""
                CREATE TABLE %1$s (
                    id VARCHAR(36) NOT NULL,
                    job_id VARCHAR(36) NOT NULL,
                    attempt INTEGER NOT NULL,
                    worker_id VARCHAR(255),
                    outcome VARCHAR(32) NOT NULL,
                    error %2$s,
                    started_at %3$s,
                    finished_at %3$s NOT NULL,
                    CONSTRAINT %4$satt_pk PRIMARY KEY (id)
                )""".formatted(attempts, text, ts, p),
                "CREATE INDEX " + p + "att_job_idx ON " + attempts + " (job_id)"));
        statements.put(recurring, List.of("""
                CREATE TABLE %1$s (
                    id VARCHAR(255) NOT NULL,
                    job_type VARCHAR(255) NOT NULL,
                    payload %2$s,
                    schedule_expression VARCHAR(255) NOT NULL,
                    zone_id VARCHAR(64) NOT NULL,
                    misfire_policy VARCHAR(32) NOT NULL,
                    overlap_policy VARCHAR(32) NOT NULL,
                    paused INTEGER NOT NULL,
                    next_run_at %3$s NOT NULL,
                    last_run_at %3$s,
                    last_job_id VARCHAR(36),
                    lock_version INTEGER NOT NULL,
                    created_at %3$s NOT NULL,
                    updated_at %3$s NOT NULL,
                    CONSTRAINT %4$srec_pk PRIMARY KEY (id)
                )""".formatted(recurring, text, ts, p),
                "CREATE INDEX " + p + "rec_due_idx ON " + recurring + " (paused, next_run_at)"));
        return statements;
    }

    /**
     * Creates the tables that do not exist yet. Safe when several instances start at the same
     * time.
     *
     * @return {@code true} if any table was created
     */
    public static boolean initialize(ConnectionProvider connections, String tablePrefix) {
        Database database = connections.execute(
                connection -> Database.from(connection.getMetaData()));
        boolean created = false;
        for (Map.Entry<String, List<String>> table
                : createStatements(tablePrefix, database).entrySet()) {
            if (tableExists(connections, table.getKey())) {
                continue;
            }
            try {
                connections.execute(connection -> {
                    try (Statement statement = connection.createStatement()) {
                        for (String sql : table.getValue()) {
                            statement.execute(sql);
                        }
                    }
                    return null;
                });
            } catch (RuntimeException e) {
                // Several instances starting at once: another one may have just created it.
                if (tableExists(connections, table.getKey())) {
                    log.debug("Table {} was created by another instance", table.getKey());
                    continue;
                }
                throw e;
            }
            log.info("Created Taskdule table {} ({})", table.getKey(), database);
            created = true;
        }
        return created;
    }

    /**
     * The complete DDL as one script, statements ending with {@code ;}. The same as the
     * ready-made scripts under {@link #SCRIPTS} for the default prefix.
     */
    public static String script(String tablePrefix, Database database) {
        StringBuilder script = new StringBuilder()
                .append("-- Taskdule schema for ").append(database.scriptName())
                .append(", table prefix '").append(tablePrefix).append("'.\n")
                .append("-- Use it with taskdule.jdbc.initialize-schema=false, for example as a "
                        + "Flyway or Liquibase migration.\n")
                .append("-- For another prefix, replace every '").append(tablePrefix)
                .append("' (at most 12 characters).\n");
        createStatements(tablePrefix, database).forEach((table, statements) -> {
            script.append("\n-- ").append(table).append('\n');
            statements.forEach(sql -> script.append(sql).append(";\n"));
        });
        return script.toString();
    }

    /**
     * Checks that all tables exist with all columns, for when the schema is managed outside
     * Taskdule.
     *
     * @throws IllegalStateException naming what is missing and the script to run
     */
    public static void validate(ConnectionProvider connections, String tablePrefix) {
        Map<String, String> tables = new LinkedHashMap<>();
        tables.put(jobsTable(tablePrefix), JOB_COLUMNS);
        tables.put(attemptsTable(tablePrefix), ATTEMPT_COLUMNS);
        tables.put(recurringTable(tablePrefix), RECURRING_COLUMNS);
        List<String> problems = new ArrayList<>();
        tables.forEach((table, columns) -> {
            try {
                connections.execute(connection -> {
                    try (Statement statement = connection.createStatement()) {
                        statement.executeQuery("SELECT " + columns + " FROM " + table
                                + " WHERE 1 = 0").close();
                    }
                    return null;
                });
            } catch (RuntimeException e) {
                Throwable cause = e.getCause() != null ? e.getCause() : e;
                problems.add(table + " (" + cause.getMessage() + ")");
            }
        });
        if (!problems.isEmpty()) {
            Database database = connections.execute(
                    connection -> Database.from(connection.getMetaData()));
            throw new IllegalStateException("Taskdule tables are missing or outdated: "
                    + String.join("; ", problems) + ". Create them with the script "
                    + SCRIPTS + database.scriptName() + ".sql from the taskdule-jdbc jar "
                    + "(or JdbcSchema.script(prefix, database)), or set "
                    + "taskdule.jdbc.initialize-schema=true to let Taskdule create them.");
        }
    }

    /** Drops all tables. Meant for tests. */
    public static void drop(ConnectionProvider connections, String tablePrefix) {
        for (String table : List.of(jobsTable(tablePrefix), attemptsTable(tablePrefix),
                recurringTable(tablePrefix))) {
            if (tableExists(connections, table)) {
                connections.execute(connection -> {
                    try (Statement statement = connection.createStatement()) {
                        statement.execute("DROP TABLE " + table);
                    }
                    return null;
                });
            }
        }
    }

    // Asks the database itself, on a separate connection so that a failed probe cannot abort a
    // transaction; name case and schema search rules match the real queries.
    private static boolean tableExists(ConnectionProvider connections, String table) {
        try {
            return connections.execute(connection -> {
                try (Statement statement = connection.createStatement()) {
                    statement.executeQuery("SELECT COUNT(*) FROM " + table + " WHERE 1 = 0")
                            .close();
                    return true;
                }
            });
        } catch (RuntimeException e) {
            return false;
        }
    }
}
