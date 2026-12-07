package io.github.gurkanucar.taskdule.loadtest;

import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Checks and measurements, printed as a table at the end. */
final class Report {

    private static final Logger log = LoggerFactory.getLogger(Report.class);

    private record Line(String status, String name, String detail) {
    }

    private final List<Line> lines = new ArrayList<>();

    void check(String name, boolean ok, String detail) {
        add(ok ? "PASS" : "FAIL", name, detail);
    }

    void warn(String name, String detail) {
        add("WARN", name, detail);
    }

    void metric(String name, String detail) {
        add("INFO", name, detail);
    }

    boolean failed() {
        return lines.stream().anyMatch(line -> line.status().equals("FAIL"));
    }

    private void add(String status, String name, String detail) {
        lines.add(new Line(status, name, detail));
        log.info("LT_RESULT {} {} - {}", status, name, detail);
    }

    String render() {
        StringBuilder out = new StringBuilder("\n===== TASKDULE LOAD TEST REPORT =====\n");
        for (Line line : lines) {
            out.append(String.format("%-4s  %-42s %s%n", line.status(), line.name(), line.detail()));
        }
        long failures = lines.stream().filter(line -> line.status().equals("FAIL")).count();
        out.append(failures == 0 ? "RESULT: ALL CHECKS PASSED\n" : "RESULT: " + failures
                + " CHECK(S) FAILED\n");
        return out.toString();
    }
}
