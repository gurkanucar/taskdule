package io.github.gurkanucar.taskdule.core.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class JobOptionsTest {

    @Test
    void parsesDurations() {
        assertThat(JobOptions.parseDuration("500ms")).isEqualTo(Duration.ofMillis(500));
        assertThat(JobOptions.parseDuration("30s")).isEqualTo(Duration.ofSeconds(30));
        assertThat(JobOptions.parseDuration(" 5m ")).isEqualTo(Duration.ofMinutes(5));
        assertThat(JobOptions.parseDuration("2h")).isEqualTo(Duration.ofHours(2));
        assertThat(JobOptions.parseDuration("1d")).isEqualTo(Duration.ofDays(1));
        assertThat(JobOptions.parseDuration("PT1M30S")).isEqualTo(Duration.ofSeconds(90));
        assertThatThrownBy(() -> JobOptions.parseDuration("soon"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> JobOptions.parseDuration("0s"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
