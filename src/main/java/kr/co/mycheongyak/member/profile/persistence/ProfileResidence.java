package kr.co.mycheongyak.member.profile.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDate;

/** 본인과 배우자에서 동일하게 쓰는 정형 거주 답변입니다. */
@Embeddable
public record ProfileResidence(
        @JdbcTypeCode(SqlTypes.CHAR) @Column(length = 2) String currentSidoCode,
        @JdbcTypeCode(SqlTypes.CHAR) @Column(length = 5) String currentSigunguCode,
        @Enumerated(EnumType.STRING) OverseasStay overseasStayExceeded,
        Boolean overseasStayBusinessExempt,
        Boolean currentlyInKorea,
        @JdbcTypeCode(SqlTypes.CHAR) @Column(length = 2) String continuousSidoCode,
        LocalDate continuousSidoSince,
        @JdbcTypeCode(SqlTypes.CHAR) @Column(length = 5) String continuousHousingAreaCode,
        LocalDate continuousHousingAreaSince) {
    public enum OverseasStay {
        YES, NO
    }
}
