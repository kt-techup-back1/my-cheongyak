package kr.co.mycheongyak.housing.application;

import kr.co.mycheongyak.housing.application.AnnouncementQueryService.ModelPrice;
import kr.co.mycheongyak.housing.application.HousingMvpContract.PaymentInstallment;
import kr.co.mycheongyak.housing.application.HousingMvpContract.PaymentInstallmentAmountStatus;
import kr.co.mycheongyak.housing.application.HousingMvpContract.PaymentInstallmentDataOrigin;
import kr.co.mycheongyak.housing.application.HousingMvpContract.PaymentInstallmentDueDateStatus;
import kr.co.mycheongyak.housing.application.HousingMvpContract.PaymentInstallmentSource;
import kr.co.mycheongyak.housing.application.HousingMvpContract.PaymentInstallmentStage;
import kr.co.mycheongyak.housing.persistence.HousingModelPaymentScheduleRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/** 자금 계산에 필요한 소속·공고 개정·납부 근거를 하나의 커밋 스냅샷으로 읽습니다. */
@Service
public class FinanceEvidenceReader {
    private final AnnouncementQueryService announcements;
    private final HousingModelPaymentScheduleRepository payments;

    FinanceEvidenceReader(AnnouncementQueryService announcements, HousingModelPaymentScheduleRepository payments) {
        this.announcements = announcements;
        this.payments = payments;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, propagation = Propagation.REQUIRES_NEW)
    public Evidence read(long announcementId, long modelId) {
        var price = announcements.requireModelPrice(announcementId, modelId);
        var installments = payments.findForCurrentRevision(announcementId, modelId).stream().map(row -> {
            var terms = row.terms();
            var installment = new PaymentInstallment((int) row.installmentOrder(),
                    PaymentInstallmentStage.valueOf(terms.stage().name()), terms.label(), terms.ratioPercent(),
                    terms.amountWon(), PaymentInstallmentAmountStatus.valueOf(terms.amountStatus().name()),
                    terms.dueDate(), terms.dueConditionText(), PaymentInstallmentDueDateStatus.valueOf(terms.dueDateStatus().name()),
                    PaymentInstallmentSource.OFFICIAL_NOTICE, PaymentInstallmentDataOrigin.valueOf(terms.dataOrigin().name()));
            return new OfficialPayment(installment, NoticeLinks.publicLink(terms.evidenceUrl()));
        }).toList();
        return new Evidence(price, installments);
    }

    public record Evidence(ModelPrice price, List<OfficialPayment> installments) { }

    public record OfficialPayment(PaymentInstallment installment, String evidenceUrl) { }
}
