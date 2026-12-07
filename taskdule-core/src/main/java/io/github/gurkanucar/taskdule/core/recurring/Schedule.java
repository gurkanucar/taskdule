package io.github.gurkanucar.taskdule.core.recurring;

import io.github.gurkanucar.taskdule.core.job.JobOptions;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Locale;
import java.util.Map;

/**
 * When a recurring job runs.
 *
 * <p>Supported expressions:
 * <ul>
 *   <li>Cron with 6 fields {@code second minute hour day-of-month month day-of-week}, or the
 *   usual 5 fields without seconds. See {@link CronSchedule}.</li>
 *   <li>Macros: {@code @yearly}, {@code @monthly}, {@code @weekly}, {@code @daily},
 *   {@code @hourly}.</li>
 *   <li>Fixed intervals: {@code @every 30s}, {@code @every 5m}, {@code @every PT1H}.</li>
 * </ul>
 */
public interface Schedule {

    /** The first run strictly after {@code after}. */
    Instant next(Instant after, ZoneId zone);

    /** The expression this schedule was parsed from. */
    String expression();

    Map<String, String> MACROS = Map.of(
            "@yearly", "0 0 0 1 1 *",
            "@annually", "0 0 0 1 1 *",
            "@monthly", "0 0 0 1 * *",
            "@weekly", "0 0 0 * * 0",
            "@daily", "0 0 0 * * *",
            "@midnight", "0 0 0 * * *",
            "@hourly", "0 0 * * * *");

    static Schedule parse(String expression) {
        String text = expression.trim();
        String lower = text.toLowerCase(Locale.ROOT);
        if (lower.startsWith("@every ")) {
            return new IntervalSchedule(text,
                    JobOptions.parseDuration(text.substring("@every ".length())));
        }
        String macro = MACROS.get(lower);
        return new CronSchedule(text, macro != null ? macro : text);
    }
}
