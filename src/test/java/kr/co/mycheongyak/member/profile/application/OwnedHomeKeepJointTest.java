package kr.co.mycheongyak.member.profile.application;

import kr.co.mycheongyak.common.ApiException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 공동 소유 재확인 명령이 확인된 지분의 범위를 저장 전에 거부하는지 확인합니다. */
class OwnedHomeKeepJointTest {
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"0", "-1", "1.001", "100.01"})
    void rejectsShareOutsideTheStorableRange(BigDecimal share) {
        assertThatThrownBy(() -> new OwnedHomeReconfirmationStore.KeepJoint(null, share, false))
                .isInstanceOf(ApiException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.01", "50.50", "100", "100.00"})
    void acceptsShareWithinTheRange(BigDecimal share) {
        assertThat(new OwnedHomeReconfirmationStore.KeepJoint(null, share, false).ownershipSharePercent())
                .isEqualByComparingTo(share);
    }
}
