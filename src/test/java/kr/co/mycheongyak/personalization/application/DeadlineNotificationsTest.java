package kr.co.mycheongyak.personalization.application;

import kr.co.mycheongyak.personalization.application.DeadlineNotifications.Deadline;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;

class DeadlineNotificationsTest {
    @Test
    void atNineInSeoulOnlyTheCurrentDeadlineStageIsDue() {
        var end = LocalDate.of(2026, 12, 25);
        var deadline = new Deadline(1, end);
        var start = end.minusDays(3).atTime(9, 0).atZone(ZoneId.of("Asia/Seoul"));
        assertThat(deadline.due(start.minusNanos(1))).isFalse();
        assertThat(deadline.due(start)).isTrue();
        assertThat(deadline.key(start)).isEqualTo("deadline:2026-12-25:D3");
        assertThat(deadline.key(start.plusDays(1))).isEqualTo(deadline.key(start));
        assertThat(deadline.key(start.plusDays(2).minusNanos(1))).isEqualTo(deadline.key(start));
        assertThat(deadline.key(start.plusDays(2))).isEqualTo("deadline:2026-12-25:D1");
        var nine = start.plusDays(2);
        assertThat(deadline.matches(deadline.key(start), nine)).isTrue();
        assertThat(deadline.matches(deadline.key(nine), nine.minusNanos(1))).isFalse();
        assertThat(deadline.matches(deadline.key(nine), nine)).isTrue();
        assertThat(deadline.matches("deadline:2026-12-26:D3", nine)).isFalse();
        var midnight = end.atStartOfDay(start.getZone());
        assertThat(deadline.due(midnight.minusNanos(1))).isTrue();
        assertThat(deadline.due(midnight)).isFalse();
    }
}
