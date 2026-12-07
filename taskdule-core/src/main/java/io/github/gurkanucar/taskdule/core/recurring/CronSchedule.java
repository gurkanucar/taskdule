package io.github.gurkanucar.taskdule.core.recurring;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.BitSet;
import java.util.List;
import java.util.Locale;

/**
 * A cron schedule: {@code second minute hour day-of-month month day-of-week}, or 5 fields
 * without the seconds.
 *
 * <p>Each field accepts {@code *}, {@code ?}, values, ranges {@code 1-5}, lists {@code 1,3,5}
 * and steps {@code *&#47;15} or {@code 10-40/10}. Months accept {@code JAN-DEC}, days of week
 * {@code SUN-SAT} or {@code 0-7} (0 and 7 are Sunday). When both day-of-month and day-of-week
 * are restricted, both must match. {@code L}, {@code W} and {@code #} are not supported.
 */
final class CronSchedule implements Schedule {

    private static final List<String> MONTHS = List.of("JAN", "FEB", "MAR", "APR", "MAY", "JUN",
            "JUL", "AUG", "SEP", "OCT", "NOV", "DEC");
    private static final List<String> DAYS = List.of("SUN", "MON", "TUE", "WED", "THU", "FRI",
            "SAT");
    private static final int MAX_STEPS = 100_000;

    private final String expression;
    private final BitSet seconds;
    private final BitSet minutes;
    private final BitSet hours;
    private final BitSet daysOfMonth;
    private final BitSet months;
    private final BitSet daysOfWeek;

    CronSchedule(String expression, String cron) {
        this.expression = expression;
        String[] fields = cron.trim().split("\\s+");
        if (fields.length == 5) {
            String[] withSeconds = new String[6];
            withSeconds[0] = "0";
            System.arraycopy(fields, 0, withSeconds, 1, 5);
            fields = withSeconds;
        }
        if (fields.length != 6) {
            throw invalid("expected 5 or 6 fields");
        }
        this.seconds = parseField(fields[0], 0, 59, null);
        this.minutes = parseField(fields[1], 0, 59, null);
        this.hours = parseField(fields[2], 0, 23, null);
        this.daysOfMonth = parseField(fields[3], 1, 31, null);
        this.months = parseField(fields[4], 1, 12, MONTHS);
        BitSet days = parseField(fields[5], 0, 7, DAYS);
        if (days.get(7)) {
            days.set(0);
            days.clear(7);
        }
        this.daysOfWeek = days;
        // Rejects expressions that can never fire, such as 30 February.
        next(Instant.EPOCH, ZoneId.of("UTC"));
    }

    @Override
    public String expression() {
        return expression;
    }

    @Override
    public Instant next(Instant after, ZoneId zone) {
        ZonedDateTime time = after.atZone(zone).truncatedTo(ChronoUnit.SECONDS).plusSeconds(1);
        for (int step = 0; step < MAX_STEPS; step++) {
            if (!months.get(time.getMonthValue())) {
                time = time.withDayOfMonth(1).truncatedTo(ChronoUnit.DAYS).plusMonths(1);
            } else if (!daysOfMonth.get(time.getDayOfMonth())
                    || !daysOfWeek.get(time.getDayOfWeek().getValue() % 7)) {
                time = time.truncatedTo(ChronoUnit.DAYS).plusDays(1);
            } else if (!hours.get(time.getHour())) {
                time = time.truncatedTo(ChronoUnit.HOURS).plusHours(1);
            } else if (!minutes.get(time.getMinute())) {
                time = time.truncatedTo(ChronoUnit.MINUTES).plusMinutes(1);
            } else if (!seconds.get(time.getSecond())) {
                time = time.plusSeconds(1);
            } else {
                return time.toInstant();
            }
        }
        throw invalid("it never matches a date");
    }

    private BitSet parseField(String field, int min, int max, List<String> names) {
        BitSet bits = new BitSet(max + 1);
        for (String part : field.split(",")) {
            String range = part;
            int step = 1;
            int slash = part.indexOf('/');
            if (slash >= 0) {
                range = part.substring(0, slash);
                step = parseNumber(part.substring(slash + 1), 1, max, null);
            }
            int from;
            int to;
            if (range.equals("*") || range.equals("?")) {
                from = min;
                to = max;
            } else if (range.contains("-")) {
                String[] bounds = range.split("-", 2);
                from = parseNumber(bounds[0], min, max, names);
                to = parseNumber(bounds[1], min, max, names);
            } else {
                from = parseNumber(range, min, max, names);
                to = slash >= 0 ? max : from;
            }
            if (from > to) {
                throw invalid("range " + part + " is reversed");
            }
            for (int value = from; value <= to; value += step) {
                bits.set(value);
            }
        }
        return bits;
    }

    private int parseNumber(String text, int min, int max, List<String> names) {
        String value = text.trim().toUpperCase(Locale.ROOT);
        if (names != null) {
            int index = names.indexOf(value);
            if (index >= 0) {
                return index + min;
            }
        }
        try {
            int number = Integer.parseInt(value);
            if (number < min || number > max) {
                throw invalid(text + " is outside " + min + "-" + max);
            }
            return number;
        } catch (NumberFormatException e) {
            throw invalid("'" + text + "' is not a valid value");
        }
    }

    private IllegalArgumentException invalid(String problem) {
        return new IllegalArgumentException(
                "Invalid cron expression '" + expression + "': " + problem);
    }

    @Override
    public String toString() {
        return expression;
    }
}
