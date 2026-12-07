package io.github.gurkanucar.taskdule.core.job;

import java.time.Duration;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Per-job-type defaults declared with {@link Job} or
 * {@link io.github.gurkanucar.taskdule.core.recurring.RecurringJob}; {@code null} means not set.
 */
public record JobOptions(
        @Nullable String queue,
        @Nullable Integer maxAttempts,
        @Nullable Integer priority,
        @Nullable Duration timeout) {

    public static final JobOptions NONE = new JobOptions(null, null, null, null);

    private static final Pattern SIMPLE_DURATION =
            Pattern.compile("(\\d+)\\s*(ms|s|m|h|d)");

    public static JobOptions of(@Nullable Job definition) {
        if (definition == null) {
            return NONE;
        }
        return new JobOptions(
                definition.queue().isBlank() ? null : definition.queue(),
                definition.maxAttempts() > 0 ? definition.maxAttempts() : null,
                definition.priority() != 0 ? definition.priority() : null,
                definition.timeout().isBlank() ? null : parseDuration(definition.timeout()));
    }

    public static JobOptions of(io.github.gurkanucar.taskdule.core.recurring.RecurringJob recurring) {
        return new JobOptions(
                recurring.queue().isBlank() ? null : recurring.queue(),
                recurring.maxAttempts() > 0 ? recurring.maxAttempts() : null,
                recurring.priority() != 0 ? recurring.priority() : null,
                recurring.timeout().isBlank() ? null : parseDuration(recurring.timeout()));
    }

    /** Parses {@code 500ms}, {@code 30s}, {@code 5m}, {@code 2h}, {@code 1d} or ISO-8601. */
    public static Duration parseDuration(String text) {
        String value = text.trim().toLowerCase(Locale.ROOT);
        Duration duration;
        if (value.startsWith("p")) {
            duration = Duration.parse(value.toUpperCase(Locale.ROOT));
        } else {
            Matcher matcher = SIMPLE_DURATION.matcher(value);
            if (!matcher.matches()) {
                throw new IllegalArgumentException("Invalid duration '" + text
                        + "'; use for example 500ms, 30s, 5m, 2h, 1d or PT30S");
            }
            long amount = Long.parseLong(matcher.group(1));
            duration = switch (matcher.group(2)) {
                case "ms" -> Duration.ofMillis(amount);
                case "s" -> Duration.ofSeconds(amount);
                case "m" -> Duration.ofMinutes(amount);
                case "h" -> Duration.ofHours(amount);
                default -> Duration.ofDays(amount);
            };
        }
        if (duration.isZero() || duration.isNegative()) {
            throw new IllegalArgumentException("Duration must be positive: " + text);
        }
        return duration;
    }
}
