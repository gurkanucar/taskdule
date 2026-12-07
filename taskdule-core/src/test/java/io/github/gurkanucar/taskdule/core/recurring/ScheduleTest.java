package io.github.gurkanucar.taskdule.core.recurring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class ScheduleTest {

    private static final ZoneId UTC = ZoneOffset.UTC;
    private static final ZoneId ISTANBUL = ZoneId.of("Europe/Istanbul");
    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

    private static Instant next(String expression, String after, ZoneId zone) {
        return Schedule.parse(expression).next(Instant.parse(after), zone);
    }

    @Test
    void sixFieldCron() {
        assertThat(next("0 0 8 * * *", "2026-03-10T07:59:59Z", UTC))
                .isEqualTo("2026-03-10T08:00:00Z");
        assertThat(next("0 0 8 * * *", "2026-03-10T08:00:00Z", UTC))
                .isEqualTo("2026-03-11T08:00:00Z");
        assertThat(next("*/15 * * * * *", "2026-03-10T08:00:07Z", UTC))
                .isEqualTo("2026-03-10T08:00:15Z");
        assertThat(next("0 30 9-17/4 * * MON-FRI", "2026-03-13T17:31:00Z", UTC))
                .isEqualTo("2026-03-16T09:30:00Z"); // Friday evening -> Monday
    }

    @Test
    void fiveFieldCronAndMacros() {
        assertThat(next("15 3 1 * *", "2026-03-10T00:00:00Z", UTC))
                .isEqualTo("2026-04-01T03:15:00Z");
        assertThat(next("@daily", "2026-03-10T12:00:00Z", UTC))
                .isEqualTo("2026-03-11T00:00:00Z");
        assertThat(next("@hourly", "2026-03-10T12:00:00Z", UTC))
                .isEqualTo("2026-03-10T13:00:00Z");
        assertThat(next("@weekly", "2026-03-10T12:00:00Z", UTC))
                .isEqualTo("2026-03-15T00:00:00Z"); // Sunday
        assertThat(next("0 0 1 1 *", "2026-03-10T00:00:00Z", UTC))
                .isEqualTo("2027-01-01T00:00:00Z");
    }

    @Test
    void namesAndSundayAsSeven() {
        assertThat(next("0 0 0 * FEB 7", "2026-01-01T00:00:00Z", UTC))
                .isEqualTo("2026-02-01T00:00:00Z"); // 1 Feb 2026 is a Sunday
        assertThat(next("0 0 0 29 2 *", "2026-01-01T00:00:00Z", UTC))
                .isEqualTo("2028-02-29T00:00:00Z");
    }

    @Test
    void evaluatesInTheGivenZone() {
        assertThat(next("0 0 8 * * *", "2026-03-10T00:00:00Z", ISTANBUL))
                .isEqualTo("2026-03-10T05:00:00Z");
    }

    @Test
    void handlesDaylightSavingGaps() {
        // 29 March 2026, Berlin clocks jump from 02:00 to 03:00: 02:30 does not exist that day.
        assertThat(next("0 30 2 * * *", "2026-03-28T12:00:00Z", BERLIN))
                .isEqualTo("2026-03-30T00:30:00Z");
    }

    @Test
    void intervals() {
        assertThat(next("@every 5m", "2026-03-10T12:00:00Z", UTC))
                .isEqualTo("2026-03-10T12:05:00Z");
        assertThat(next("@every PT1H", "2026-03-10T12:00:00Z", UTC))
                .isEqualTo("2026-03-10T13:00:00Z");
    }

    @Test
    void rejectsInvalidExpressions() {
        assertThatThrownBy(() -> Schedule.parse("0 0 8 * *  * *"))
                .hasMessageContaining("5 or 6 fields");
        assertThatThrownBy(() -> Schedule.parse("0 60 * * * *"))
                .hasMessageContaining("outside");
        assertThatThrownBy(() -> Schedule.parse("0 0 0 30 2 *"))
                .hasMessageContaining("never matches");
        assertThatThrownBy(() -> Schedule.parse("0 0 0 L * *"))
                .hasMessageContaining("not a valid value");
    }
}
