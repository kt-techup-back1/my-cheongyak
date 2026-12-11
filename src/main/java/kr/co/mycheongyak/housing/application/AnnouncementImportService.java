package kr.co.mycheongyak.housing.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.housing.persistence.AnnouncementImportBatchRepository;
import kr.co.mycheongyak.housing.persistence.AnnouncementRepository;
import kr.co.mycheongyak.housing.persistence.NoticeComplexRepository;
import kr.co.mycheongyak.housing.persistence.NoticeHousingModelRepository;
import kr.co.mycheongyak.housing.persistence.NoticeQuantityRepository;
import kr.co.mycheongyak.housing.persistence.NoticeScheduleRepository;
import kr.co.mycheongyak.housing.persistence.NoticeSupplyRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 수집기가 정리해 넘긴 공고 묶음(batch)을 DB에 저장하고 공고 상태를 바꾸는 서비스입니다. <b>현재 미구현(501)</b>, 담당: 강영훈.
 *
 * <h2>왜 수집기와 저장을 나눴나요?</h2>
 * <pre>
 *   [integration.cheongyakhome]                          [housing.application]
 *   CheongyakHomeClient(외부 API 호출)                    AnnouncementImportService.apply(batch)
 *     → CheongyakHomeMapper(원천 응답 → 정규화 record)  →   → 공고 단위 트랜잭션으로 저장·상태 전이
 *     → AnnouncementSyncJob(범위·페이지·완전성 증거)          → SyncResult(건수 요약)
 * </pre>
 * 외부 통신은 느리고 실패할 수 있습니다. 통신과 DB 쓰기를 한 트랜잭션에 섞으면 DB 연결을 오래 잡고, 일부 실패 시
 * 무엇이 저장됐는지 알기 어렵습니다. 그래서 수집기는 "검증된 입력 + 증거"만 만들고, 공고 도메인이 저장과 상태 전이를 책임집니다.
 *
 * <h2>공고 상태 전이 규칙(ERD 상태도)</h2>
 * <pre>
 *   (최초 수집 성공)            → ACTIVE
 *   ACTIVE → MISSING_UNCONFIRMED : 같은 조회 범위의 전체 페이지를 정상 수집했는데 이 공고만 빠짐
 *   MISSING_UNCONFIRMED → ACTIVE : 같은 원천 키로 다시 정상 수신(재등장)
 *   ACTIVE·MISSING → CANCELED_CONFIRMED : 공고 전체에 대한 공식 취소 근거를 확인
 *   부분 실패·수집 장애·범위 변경 → 상태를 바꾸지 않고 기존 데이터 유지
 * </pre>
 * <ul>
 *   <li><b>왜 "빠졌다"고 바로 지우지 않나요?</b> API 장애나 페이지 누락 때문에 안 보였을 수도 있습니다. 공고를 지우거나
 *       취소로 바꾸면 사용자가 신청 가능한 공고를 놓칩니다. 그래서 완전 수집 증거가 있을 때만 "미확인"으로 둡니다.</li>
 *   <li><b>왜 취소는 공식 근거가 있어야 하나요?</b> 근거 없는 취소 표시는 실제 접수 중인 공고를 숨기는 결과가 됩니다.
 *       DB도 V2 마이그레이션의 CHECK 제약으로 근거 없는 CANCELED_CONFIRMED 저장을 거부합니다.</li>
 *   <li><b>취소 후 단순 재등장</b>, <b>특정 공급만 취소</b>(entireNotice=false)는 공고 전체 상태를 바꾸지 않습니다.</li>
 * </ul>
 *
 * <h2>중복 수집과 버전</h2>
 * 같은 응답을 두 번 적용해도 ID와 revision이 그대로여야 합니다(멱등성). 이때는 last_seen_at만 갱신합니다.
 * 날짜 정정이나 상태 전이처럼 의미 있는 변경은 revision을 올리되 일정 ID는 유지합니다. 화면과 자격 분석은 revision 차이로 갱신 여부를 압니다.
 */
@Service
public class AnnouncementImportService {
    private final AnnouncementRepository announcements;
    private final AnnouncementImportBatchRepository batches;
    private final NoticeComplexRepository complexes;
    private final NoticeHousingModelRepository models;
    private final NoticeSupplyRepository supplies;
    private final NoticeQuantityRepository quantities;
    private final NoticeScheduleRepository schedules;
    /** 공고 단위 트랜잭션용. 같은 클래스 안에서 부르는 메서드의 {@code @Transactional}은 적용되지 않아 직접 감쌉니다. */
    private final TransactionTemplate transaction;

    public AnnouncementImportService(AnnouncementRepository announcements, AnnouncementImportBatchRepository batches,
                                     NoticeComplexRepository complexes, NoticeHousingModelRepository models,
                                     NoticeSupplyRepository supplies, NoticeQuantityRepository quantities,
                                     NoticeScheduleRepository schedules, TransactionTemplate transaction) {
        this.announcements = announcements;
        this.batches = batches;
        this.complexes = complexes;
        this.models = models;
        this.supplies = supplies;
        this.quantities = quantities;
        this.schedules = schedules;
        this.transaction = transaction;
    }

    /**
     * 정규화된 공고 묶음을 저장하고 상태를 갱신합니다. <b>현재는 항상 501</b>을 던집니다.
     *
     * <h2>구현 순서 가이드</h2>
     * <ol>
     *   <li>[수집 2] 공고마다 별도 트랜잭션으로 저장합니다. 원천 키(source, houseManageNo, noticeNo)로 기존 공고를 찾고,
     *       없으면 새로 만들고, 있으면 내용 지문(fingerprint)과 상태를 비교해 조회·분석에 의미 있는 변경이 있을 때만
     *       revision을 올립니다. S06 기대값처럼 누락·재등장·정정·공식 취소는 revision이 오르고, 같은 내용 반복·부분 실패는 그대로입니다.
     *       주택형은 model_key, 일정은 event_key로 찾아 기존 ID를 유지합니다(ID가 바뀌면 사용자의 링크·분석 결과가 깨짐).</li>
     *   <li>[수집 3] {@code evidence.outcome}이 COMPLETE이고 조회 범위가 같을 때만, 범위 안 기존 공고 중 이번에 오지 않은 것을
     *       MISSING_UNCONFIRMED로 바꿉니다. PARTIAL·FAILED면 누락 처리를 하지 않습니다.</li>
     *   <li>[수집 3] {@code cancellations} 중 {@code entireNotice=true}이고 근거(URL·공고일·확인 시각)가 있는 것만
     *       CANCELED_CONFIRMED로 바꾸고 cancellation_evidence에 저장합니다.</li>
     *   <li>처리 건수를 {@link SyncResult}로 돌려줍니다.</li>
     * </ol>
     *
     * <h2>작성할 테스트와 완료 기준</h2>
     * {@code AnnouncementSyncTest}(Testcontainers 통합 테스트)에서 {@code fixtures/s06.json}의 단계(최초 수집 → 반복 수집 → 부분 실패 →
     * 중복 → 범위 밖 → 완전 누락 → 재등장 → 날짜 정정 → 부분 취소 → 공식 취소 → 취소 후 재등장)를 순서대로 적용하고,
     * 단계마다 공고 ID·revision·상태·last_seen_at·일정 ID를 DB에서 확인합니다. 현재 기대값은 {@code GuidedFixtureContractTest}가 검사합니다.
     * 참고 문서: ERD 2~4절, {@code docs/TEAM_PREPARATION.md} 공고 수집 행과 S06.
     *
     * @param batch 수집기가 만든 정규화 공고 묶음과 수집 범위·완전성 증거
     * @return 신규·갱신·변경 없음·누락·취소 건수
     * @throws ApiException 현재는 항상 501
     */
    public SyncResult apply(AnnouncementBatch batch) {
        // TODO(강영훈, #64): [수집 2] 실행 증거를 저장하고 공고마다 transaction 안에서 upsert를 호출해 SyncResult를 만든다.
        //   [수집 3] 전에는 missing·canceled가 0이며, cancellations가 있으면 무시하지 말고 501을 유지한다.
        //   AnnouncementSyncTest의 [수집 2] 시나리오로 ID·revision·lastSeenAt을 비교한다.
        // TODO(강영훈, #65): [수집 3] markMissing·applyCancellation 호출을 연결하고 SyncResult의 missing·canceled를 채운다.
        throw ApiException.notImplemented();
    }

    /** 공고 1건과 하위 행을 저장합니다. 호출자가 연 트랜잭션 안에서 실행합니다. */
    Change upsert(String source, Notice notice, Instant observedAt) {
        // TODO(강영훈, #64): [수집 2] 원천 키로 기존 공고를 찾아 없으면 만들고, 지문과 상태가 의미 있게 바뀐 경우만 revision을 올린다.
        //   내용이 같으면 markSeen만 한다. 주택형은 modelKey, 일정은 eventKey, 공급은 type으로 찾아 ID를 유지한다.
        //   단지 연결·공급 등록·수량 상태·신생아 검산은 ERD 2절 규칙을 따른다.
        throw ApiException.notImplemented();
    }

    /** 완전 수집 범위에서 빠진 기존 공고를 미확인으로 바꾸고 그 건수를 돌려줍니다. */
    int markMissing(AnnouncementBatch batch) {
        // TODO(강영훈, #65): [수집 3] evidence.outcome이 COMPLETE이고 조회 범위가 확인된 공고만 MISSING_UNCONFIRMED로 바꾼다.
        //   PARTIAL·FAILED, 날짜 창 밖, 범위 포함을 입증할 수 없는 공고는 상태를 유지한다(ERD 4절).
        throw ApiException.notImplemented();
    }

    /** 검토된 취소 근거 1건을 반영합니다. 공고 전체 상태를 바꿨으면 true입니다. */
    boolean applyCancellation(String source, Cancellation cancellation) {
        // TODO(강영훈, #65): [수집 3] entireNotice=true이고 원천 키가 일치하는 공식 근거만 CANCELED_CONFIRMED로 바꾼다.
        //   근거의 구조는 V2 CHECK 제약(key·officialUrl·publishedOn·verifiedAt·entireNotice)과 맞춘다.
        //   취소 후 단순 재등장과 부분 취소는 공고 전체 상태를 바꾸지 않는다.
        throw ApiException.notImplemented();
    }

    /** upsert 한 건의 결과. */
    enum Change { INSERTED, REVISED, UNCHANGED }

    /**
     * 한 번의 수집 실행 결과. {@code source}는 원천 이름(예: 청약홈), {@code observedAt}은 수집 시각입니다.
     * compact 생성자에서 목록을 방어 복사해, 넘겨준 뒤 원본 목록이 바뀌어도 영향이 없게 합니다.
     */
    public record AnnouncementBatch(String source, Scope scope, Instant observedAt, Evidence evidence,
                                    List<Notice> announcements, List<Cancellation> cancellations) {
        public AnnouncementBatch {
            announcements = List.copyOf(announcements);
            cancellations = List.copyOf(cancellations);
        }
    }

    /** 조회 범위(기간·지역). 범위가 다른 두 수집 결과를 비교해 누락으로 판단하면 안 됩니다. */
    public record Scope(String key, LocalDate from, LocalDate to, Set<String> regions) {
        public Scope {
            regions = Set.copyOf(regions);
        }
    }

    /** 완전 수집 증거. 받은 행 수·고유 키 수·기대 행 수·페이지별 성공 여부로 "전부 받았음"을 입증합니다. */
    public record Evidence(Outcome outcome, int receivedRows, int distinctKeys, Integer expectedRows,
                           String countBasis, List<PageEvidence> pages) {
        public Evidence {
            pages = List.copyOf(pages);
        }
    }

    /** COMPLETE만 누락 처리 근거가 됩니다. PARTIAL·FAILED는 기존 상태를 유지합니다. */
    public enum Outcome { COMPLETE, PARTIAL, FAILED }

    public record PageEvidence(int page, int receivedRows, boolean succeeded) { }

    /** 원천 공고 식별 키. DB의 UNIQUE(source, house_manage_no, notice_no)와 대응합니다. */
    public record SourceKey(String houseManageNo, String noticeNo) { }

    /**
     * 정규화된 공고 1건. sourceAddress는 원천 공급주소 원문으로, 단지 연결과 별개로 보존합니다.
     * housingAreaCodes는 검증된 주택건설지역 코드이며, 원천에 없으면 빈 목록이 아니라 null입니다.
     */
    public record Notice(SourceKey key, String title, String region, LocalDate noticeDate, String officialUrl,
                         String sourceAddress, String housingClassification, List<String> housingAreaCodes,
                         List<Model> models, List<ScheduleSlot> schedules, List<MissingField> missingFields) {
        public Notice {
            housingAreaCodes = housingAreaCodes == null ? null : List.copyOf(housingAreaCodes);
            models = List.copyOf(models);
            schedules = List.copyOf(schedules);
            missingFields = List.copyOf(missingFields);
        }
    }

    /**
     * 원천 주택형. sourceSupplyCounts는 원천의 공급 유형별 세대 수 원문이며 값이 null인 항목도 보존합니다.
     * 면적·가격·특별공급 총계는 확인하지 못하면 null입니다(ERD 2절).
     */
    public record Model(String modelNo, String name, BigDecimal exclusiveAreaM2, Long topPriceWon,
                        Integer specialHouseholdTotal, Map<String, Integer> sourceSupplyCounts) {
        public Model {
            // Map.copyOf는 원천의 명시적 null 수량을 거부합니다.
            sourceSupplyCounts = Collections.unmodifiableMap(new LinkedHashMap<>(sourceSupplyCounts));
        }
    }

    /** 원천에서 확인하지 못한 상세 응답 경로와 사유. */
    public record MissingField(String field, String cause) { }

    /** 일정 슬롯. key가 같으면 같은 일정으로 보고 ID를 유지합니다(날짜 정정 시 ID 유지). */
    public record ScheduleSlot(String key, String supplyType, String type, String area,
                               LocalDate startsOn, LocalDate endsOn) { }

    /** 공식 취소 근거. entireNotice=true일 때만 공고 전체 취소로 처리합니다. */
    public record Cancellation(SourceKey key, String officialUrl, LocalDate publishedOn, Instant verifiedAt,
                               boolean entireNotice) { }

    public record SyncResult(int inserted, int revised, int unchanged, int missing, int canceled) { }
}
