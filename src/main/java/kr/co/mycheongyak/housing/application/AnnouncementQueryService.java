package kr.co.mycheongyak.housing.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.housing.persistence.Announcement;
import kr.co.mycheongyak.housing.persistence.AnnouncementRepository;
import kr.co.mycheongyak.housing.persistence.NoticeHousingModel;
import kr.co.mycheongyak.housing.persistence.NoticeComplex;
import kr.co.mycheongyak.housing.persistence.NoticeSchedule;
import kr.co.mycheongyak.housing.persistence.NoticeQuantity;
import kr.co.mycheongyak.housing.persistence.NoticeSupply;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Collection;
import java.util.Optional;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * 공고 데이터를 읽어 다른 계층·도메인이 쓸 수 있는 형태로 만들어 주는 조회 서비스입니다.
 *
 * <h2>이 클래스가 하는 일</h2>
 * <ul>
 *   <li>{@link #getAnnouncement(long)}: 공고 상세 API의 실제 처리(완성된 대표 예제).</li>
 *   <li>{@link #requireEligibilitySource(long, long, Long)}: 자격 분석에 필요한 공고와 공급 정보 조회.</li>
 *   <li>{@link #listAnnouncements(String, int, int)}: 지역별 공고 목록 조회.</li>
 * </ul>
 *
 * <h2>왜 Entity를 그대로 응답하지 않고 {@code AnnouncementDetail}로 바꾸나요? (Entity와 DTO)</h2>
 * Entity({@code Announcement})는 DB 테이블과 1:1로 연결된 객체입니다. 그대로 JSON으로 내보내면
 * (1) DB 열을 바꿀 때마다 API 계약이 함께 바뀌고, (2) 공개하면 안 되는 내부 열이 새고, (3) 지연 로딩된 연관 데이터를
 * 트랜잭션 밖에서 읽다가 오류가 날 수 있습니다. 그래서 응답 전용 객체(DTO, 여기서는 record)로 옮겨 담습니다.
 *
 * <h2>{@code @Service}와 다른 도메인과의 관계</h2>
 * {@code @Service}는 비즈니스 로직을 담은 Bean이라는 표시입니다. 자격 분석({@code eligibility})이나 수집
 * ({@code integration}) 도메인은 공고의 Repository·Entity에 직접 접근하지 않고 반드시 이 서비스의 공개 메서드만
 * 호출합니다. 그래야 공고 저장 구조가 바뀌어도 다른 팀원의 코드가 깨지지 않습니다({@code ArchitectureTest}가 강제).
 */
@Service
public class AnnouncementQueryService {
    /** 응답의 시각은 한국 시간대(+09:00)로 표시합니다. DB에는 시간대가 있는 timestamptz로 저장돼 있습니다. */
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private final AnnouncementRepository repository;

    /**
     * Service가 Repository 객체를 직접 생성하지 않고 Spring으로부터 전달받습니다(의존성 주입).
     * 그래서 단위 테스트({@code AnnouncementQueryServiceTest})에서는 실제 DB 대신 Mockito로 만든 가짜 Repository를
     * 넣어, DB 없이 "공고가 없으면 404" 같은 서비스 로직만 빠르게 검증할 수 있습니다.
     */
    public AnnouncementQueryService(AnnouncementRepository repository) {
        this.repository = repository;
    }

    public boolean exists(long announcementId) {
        return repository.existsById(announcementId);
    }

    public List<OfficialSchedule> findOfficialSchedules(LocalDate from, LocalDate to) {
        return repository.findOfficialSchedules(from, to).stream()
                .map(row -> new OfficialSchedule(row.getAnnouncementId(), row.getTitle(), row.getScheduleId(), row.getSupplyId(),
                        row.getEventType(), row.getStartsOn(), row.getEndsOn(), row.getArea(), row.getRegion()))
                .toList();
    }

    public List<ComplexLocation> findVerifiedComplexLocations(BigDecimal west, BigDecimal south,
                                                              BigDecimal east, BigDecimal north) {
        return repository.findVerifiedComplexesInBounds(west, south, east, north).stream()
                .map(row -> new ComplexLocation(row.announcementId(), row.id(), row.latitude(), row.longitude()))
                .toList();
    }

    /** 검증 좌표 단지 가운데 지정 지역의 공고만 남깁니다. 지역이 없으면 전체를 돌려줍니다. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<ComplexLocation> findVerifiedComplexLocations(BigDecimal west, BigDecimal south,
                                                              BigDecimal east, BigDecimal north, String region) {
        var locations = findVerifiedComplexLocations(west, south, east, north);
        if (region == null || locations.isEmpty()) {
            return locations;
        }
        var ids = locations.stream().map(ComplexLocation::announcementId).distinct().toList();
        var matchedIds = repository.findByIdInAndSourceStatusAndSupersededByAnnouncementIdIsNullOrderById(ids, "ACTIVE")
                .stream().filter(notice -> region.equals(notice.region())).map(Announcement::id)
                .collect(Collectors.toSet());
        return locations.stream().filter(location -> matchedIds.contains(location.announcementId())).toList();
    }

    /** 최신 활성 공고의 공급과 주택형을 배치로 읽습니다. 마지막 ID를 다음 조회의 커서로 사용합니다. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, propagation = Propagation.REQUIRES_NEW)
    public List<CandidateNotice> findActiveCandidates(long afterId, int limit) {
        if (afterId < 0 || limit < 1 || limit > 200) {
            throw new IllegalArgumentException("공고 조회 커서 또는 배치 크기가 올바르지 않습니다.");
        }
        return candidateDetails(repository.findActiveAfter(afterId, limit));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, propagation = Propagation.REQUIRES_NEW)
    public List<CandidateNotice> findActiveCandidatesByIds(Collection<Long> ids) {
        return ids.isEmpty() ? List.of() : candidateDetails(
                repository.findByIdInAndSourceStatusAndSupersededByAnnouncementIdIsNullOrderById(ids, "ACTIVE"));
    }

    /**
     * 취소가 확정된 공고 ID를 ID 오름차순으로 읽습니다(#187 취소 알림). 정정본으로 대체된 공고도 포함합니다.
     * 낮은 ID가 나중에 취소될 수 있으므로 호출자는 실행마다 0에서 시작하고, 마지막 ID를 다음 커서로 씁니다.
     */
    public List<Long> findCanceledAnnouncementIds(long afterId, int limit) {
        if (afterId < 0 || limit < 1 || limit > 200) {
            throw new IllegalArgumentException("공고 조회 커서 또는 배치 크기가 올바르지 않습니다.");
        }
        return repository.findCanceledIdsAfter(afterId, org.springframework.data.domain.Limit.of(limit));
    }

    public Optional<NoticeIdentity> findNoticeIdentity(String source, AnnouncementImportService.SourceKey key) {
        return repository.findBySourceAndHouseManageNoAndNoticeNo(source, key.houseManageNo(), key.noticeNo())
                .map(AnnouncementQueryService::identityOf);
    }

    public List<NoticeIdentity> findActiveByLhPanIdAndRegion(String panId, String region) {
        return repository.findByLhPanIdAndRegionAndSourceStatusAndSupersededByAnnouncementIdIsNullOrderById(
                panId, region, "ACTIVE").stream().map(AnnouncementQueryService::identityOf).toList();
    }

    /** 같은 지역·공고일은 대조 후보 기준입니다. 동일 공고 판정은 소비자 책임입니다. */
    public List<NoticeIdentity> findMatchCandidates(String region, LocalDate noticeDate, int limit) {
        return repository.findByRegionAndNoticeDateAndSourceStatusAndSupersededByAnnouncementIdIsNullOrderById(
                region, noticeDate, "ACTIVE", org.springframework.data.domain.PageRequest.ofSize(limit))
                .stream().map(AnnouncementQueryService::identityOf).toList();
    }

    private static NoticeIdentity identityOf(Announcement row) {
        return new NoticeIdentity(row.id(), row.revision(), row.source(),
                new AnnouncementImportService.SourceKey(row.houseManageNo(), row.noticeNo()), row.region(),
                row.title(), row.noticeDate(), row.lhPanId(), row.supersededByAnnouncementId(), row.sourceStatus());
    }

    public record NoticeIdentity(long announcementId, long revision, String source, AnnouncementImportService.SourceKey key,
                                 String region, String title, LocalDate noticeDate, String lhPanId, Long supersededById,
                                 String sourceStatus) { }

    private List<CandidateNotice> candidateDetails(List<Announcement> notices) {
        if (notices.isEmpty()) {
            return List.of();
        }
        var ids = notices.stream().map(Announcement::id).toList();
        var supplies = repository.findSuppliesForNotices(ids).stream()
                .collect(java.util.stream.Collectors.groupingBy(NoticeSupply::announcementId));
        var models = repository.findModelsForNotices(ids).stream()
                .collect(java.util.stream.Collectors.groupingBy(NoticeHousingModel::announcementId));
        var quantities = repository.findQuantitiesForNotices(ids).stream()
                .collect(java.util.stream.Collectors.groupingBy(NoticeQuantity::housingModelId));
        var schedules = repository.findSchedulesForNotices(ids).stream().collect(Collectors.groupingBy(NoticeSchedule::announcementId));
        var complexes = repository.findComplexesForNotices(ids).stream().collect(Collectors.groupingBy(NoticeComplex::announcementId));
        return notices.stream().map(notice -> new CandidateNotice(notice.id(), notice.revision(), notice.noticeFingerprint(), notice.region(),
                notice.noticeDate(), notice.title(), NoticeLinks.publicLink(notice.officialUrl()), notice.sourceStatus(),
                notice.housingClassification(), notice.housingAreaCodes(), notice.remainingSupplyKind(), AnnouncementImportService.HousingType.valueOf(notice.housingType()),
                AnnouncementImportService.RecruitmentType.valueOf(notice.recruitmentType()),
                supplies.getOrDefault(notice.id(), List.of()).stream().map(s -> new CandidateSupply(s.id(), s.type())).toList(),
                models.getOrDefault(notice.id(), List.of()).stream()
                        .map(m -> new CandidateModel(m.id(), m.noticeComplexId(), m.exclusiveAreaM2(), m.topPriceWon(),
                                quantities.getOrDefault(m.id(), List.of()).stream()
                                        .map(q -> new CandidateQuantity(q.supplyId(), q.householdCount(), q.status())).toList()))
                        .toList(),
                schedules.getOrDefault(notice.id(), List.of()).stream()
                        .map(s -> new OfficialSchedule(notice.id(), notice.title(), s.id(), s.supplyId(), s.type(),
                                s.startsOn(), s.endsOn(), s.area(), notice.region())).toList(),
                complexes.getOrDefault(notice.id(), List.of()).stream()
                        .map(c -> new CandidateComplex(c.id(), c.name(), c.address(),
                                c.hasPublicCoordinates() ? c.latitude() : null,
                                c.hasPublicCoordinates() ? c.longitude() : null))
                        .toList(), regulatedAreaOf(notice))).toList();
    }

    public record CandidateNotice(long announcementId, long revision, String noticeFingerprint, String region, LocalDate noticeDate,
                                  String title, String officialUrl, String sourceStatus, String housingClassification,
                                  List<String> housingAreaCodes, String remainingSupplyKind,
                                  AnnouncementImportService.HousingType housingType,
                                  AnnouncementImportService.RecruitmentType recruitmentType,
                                  List<CandidateSupply> supplies, List<CandidateModel> models,
                                  List<OfficialSchedule> schedules, List<CandidateComplex> complexes,
                                  EligibilitySource.RegulatedArea regulatedArea) {
        public boolean receiptsClosed(LocalDate today) {
            return receiptState(today) == ReceiptState.CLOSED;
        }

        public ReceiptState receiptState(LocalDate today) {
            return ReceiptState.of(schedules.stream().filter(s -> ReceiptState.isReceipt(s.eventType()))
                    .map(s -> new ReceiptState.Period(s.startsOn(), s.endsOn())).toList(), today);
        }

        /** 같은 배치에서 읽은 공급·주택형·수량을 상세 분석과 동일한 공고 버전으로 조합한다. */
        public List<EligibilitySource> eligibilitySources() {
            var result = new ArrayList<EligibilitySource>();
            var recruitment = new EligibilitySource.Recruitment(EligibilitySource.RecruitmentType.valueOf(recruitmentType.name()),
                    remainingSupplyKind == null ? null : EligibilitySource.RemainingSupplyKind.valueOf(remainingSupplyKind));
            var bySupply = new HashMap<Long, List<EligibilitySource.Model>>();
            for (var model : models) {
                for (var quantity : model.quantities()) {
                    var linked = bySupply.computeIfAbsent(quantity.supplyId(), ignored -> new ArrayList<>());
                    if (EligibilitySource.SupplyQuantity.of(quantity.status(), quantity.householdCount())
                            == EligibilitySource.SupplyQuantity.ZERO) {
                        continue;
                    }
                    linked.add(new EligibilitySource.Model(model.modelId(), model.exclusiveAreaM2(),
                            quantity.householdCount(), quantity.status()));
                }
            }
            for (var supply : supplies) {
                var routes = schedules.stream()
                        .filter(s -> Objects.equals(s.supplyId(), supply.supplyId()) && ReceiptState.isReceipt(s.eventType()))
                        .map(s -> new EligibilitySource.Schedule(s.scheduleId(), s.eventType(), s.startsOn(), s.endsOn(), s.area()))
                        .toList();
                var linked = bySupply.get(supply.supplyId());
                // 연결 누락은 확인 보류로 남기고 수량이 모두 0으로 확인된 공급은 제외한다.
                if (linked == null) {
                    result.add(source(supply, null, routes, recruitment));
                    continue;
                }
                for (var model : linked) {
                    var verified = "UNVERIFIED_MAPPING".equals(model.quantityStatus()) ? null : model;
                    result.add(source(supply, verified, routes, recruitment));
                }
            }
            return List.copyOf(result);
        }

        private EligibilitySource source(CandidateSupply supply, EligibilitySource.Model model,
                                         List<EligibilitySource.Schedule> routes, EligibilitySource.Recruitment recruitment) {
            return new EligibilitySource(announcementId, revision, noticeFingerprint, noticeDate, officialUrl, region,
                    sourceStatus, housingClassification, housingAreaCodes, supply.supplyId(), supply.type(), model,
                    routes, recruitment, housingType, regulatedArea);
        }
    }

    public record CandidateComplex(long complexId, String name, String address,
                                   BigDecimal latitude, BigDecimal longitude) { }

    public record CandidateSupply(long supplyId, String type) { }

    public record CandidateModel(long modelId, Long complexId, BigDecimal exclusiveAreaM2, Long topPriceWon,
                                 List<CandidateQuantity> quantities) { }

    public record CandidateQuantity(long supplyId, Integer householdCount, String status) { }

    public record OfficialSchedule(long announcementId, String title, long scheduleId, Long supplyId, String eventType,
                                   LocalDate startsOn, LocalDate endsOn, String area, String region) {
    }

    /**
     * 공고 하나와 그에 딸린 단지·주택형·공급·일정·누락 필드를 읽어 상세 응답을 만듭니다.
     *
     * <h2>트랜잭션 설정을 이렇게 한 이유</h2>
     * <ul>
     *   <li>{@code @Transactional}: 메서드 시작부터 끝까지 DB 작업을 하나의 묶음(트랜잭션)으로 처리합니다.
     *       {@code application.yml}에서 {@code open-in-view: false}로 두었기 때문에, 트랜잭션이 없으면 아래에서
     *       {@code notice.supplies()} 같은 지연 로딩 목록을 읽는 순간 DB 연결이 없어 실패합니다
     *       (Mutation 실험 M7: 이 어노테이션을 지우자 200 대신 500이 나와 통합 테스트가 잡아냄).</li>
     *   <li>{@code readOnly = true}: 조회 작업임을 Spring과 JPA에 알려 주는 힌트입니다.</li>
     *   <li>{@code isolation = REPEATABLE_READ}: 상세를 만들 때 공고, 공급, 일정, 수량을 여러 번의 SELECT로 나눠 읽습니다.
     *       그 사이 수집 작업이 공고를 갱신하면, 앞쪽은 옛 버전·뒤쪽은 새 버전을 읽어 "공고 정보와 공급 수량이 서로
     *       맞지 않는" 응답이 만들어질 수 있습니다. PostgreSQL의 REPEATABLE READ는 트랜잭션이 처음 읽은 시점의
     *       스냅샷을 끝까지 보여 주므로, 한 응답 안의 모든 데이터가 같은 시점(같은 revision)을 가리킵니다.</li>
     * </ul>
     *
     * <h2>처리 단계</h2>
     * <ol>
     *   <li>공고를 ID로 찾고, 없으면 {@code 404 RESOURCE_NOT_FOUND}.</li>
     *   <li>공급·단지(+단지별 주택형)·일정·누락 필드를 응답 record로 옮깁니다(Stream의 map → toList).</li>
     *   <li>공식 취소가 확정된 공고에만 취소 공고 링크를 붙입니다.</li>
     *   <li>링크는 안전한 http/https 주소일 때만 공개합니다({@code NoticeLinks}).</li>
     * </ol>
     *
     * @param id 검증된 공고 ID
     * @return 공고 상세 응답
     * @throws ApiException 공고가 없으면 404
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public AnnouncementDetail getAnnouncement(long id) {
        var notice = repository.findById(id).orElseThrow(ApiException::resourceNotFound);
        // bigint ID는 JavaScript에서 정밀도를 잃을 수 있어 계약의 문자열 형태로 반환합니다.
        var supplies = notice.supplies().stream()
                .map(supply -> new AnnouncementDetail.Supply(supply.id().toString(), supply.type())).toList();
        var housingModels = notice.models();
        var complexes = notice.complexes().stream()
                .map(complex -> new AnnouncementDetail.Complex(complex.id().toString(), complex.name(), complex.address(),
                        complex.associationStatus(), modelsForComplex(housingModels, complex.id()))).toList();
        var schedules = notice.schedules().stream()
                .map(schedule -> new AnnouncementDetail.Schedule(schedule.id().toString(),
                        Objects.toString(schedule.supplyId(), null), schedule.type(),
                        schedule.startsOn(), schedule.endsOn(), schedule.area())).toList();
        // 상세 응답에는 좌표가 없어, 좌표 변환 실패 기록은 원천 데이터 누락으로 안내하지 않습니다(#256).
        var missingFields = notice.missingFields().stream()
                .filter(missing -> !Announcement.isCoordinateGap(missing))
                .map(missing -> new AnnouncementDetail.MissingField(missing.field(), missing.cause())).toList();
        // 전체 취소가 확정된 공고에만 공식 취소 링크를 공개합니다.
        var evidence = notice.cancellationEvidence();
        String cancellationUrl = null;
        if ("CANCELED_CONFIRMED".equals(notice.sourceStatus()) && evidence != null) {
            cancellationUrl = NoticeLinks.publicLink(evidence.get("officialUrl"));
        }
        var unassignedHousingModels = modelsForComplex(housingModels, null);
        return new AnnouncementDetail(notice.id().toString(), notice.title(), notice.region(), notice.noticeDate(),
                NoticeLinks.publicLink(notice.officialUrl()), notice.sourceStatus(),
                supplies.stream().map(AnnouncementDetail.Supply::type).toList(),
                notice.updatedAt().atZoneSameInstant(SEOUL).toOffsetDateTime(), notice.revision(),
                notice.lastSeenAt().atZoneSameInstant(SEOUL).toOffsetDateTime(), notice.sourceAddress(), cancellationUrl,
                complexes, unassignedHousingModels, supplies, schedules, missingFields);
    }

    /**
     * 공고의 주택형 중 특정 단지에 속한 것만 골라 응답 형태로 바꿉니다.
     *
     * @param models 공고의 전체 주택형
     * @param complexId 단지 ID. {@code null}이면 "단지에 연결되지 않은 주택형"을 고릅니다
     *                  ({@code Objects.equals}는 양쪽이 모두 null이어도 안전하게 비교합니다)
     * @return 해당 단지의 주택형과 공급별 세대 수
     */
    private static List<AnnouncementDetail.HousingModel> modelsForComplex(List<NoticeHousingModel> models,
                                                                         Long complexId) {
        return models.stream().filter(model -> Objects.equals(model.noticeComplexId(), complexId))
                .map(model -> new AnnouncementDetail.HousingModel(model.id().toString(), model.name(),
                        model.exclusiveAreaM2(), model.topPriceWon(), model.specialHouseholdTotal(),
                        model.quantities().stream().map(quantity -> new AnnouncementDetail.Quantity(
                                quantity.supplyId().toString(), quantity.householdCount(), quantity.status()))
                                .toList())).toList();
    }

    /**
     * 취소 확정 공고를 제외한 목록과 총건수를 같은 DB 스냅샷에서 조회합니다.
     *
     * @param region SEOUL 또는 GYEONGGI. null이면 전체 지역(Controller에서 검증됨)
     * @param page 0부터 시작하는 페이지 번호
     * @param size 페이지 크기(1~50)
     * @return 목록 한 페이지와 전체 건수
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public AnnouncementPage listAnnouncements(String region, int page, int size) {
        long totalElements = repository.countVisible(region);
        long offset = (long) page * size;
        if (offset >= totalElements) {
            return new AnnouncementPage(List.of(), page, size, totalElements);
        }

        var notices = repository.findVisiblePage(region, size, offset);
        var noticeIds = notices.stream().map(Announcement::id).toList();
        var supplyTypes = repository.findSuppliesForNotices(noticeIds).stream()
                .collect(Collectors.groupingBy(NoticeSupply::announcementId,
                        Collectors.mapping(NoticeSupply::type, Collectors.toList())));
        var items = notices.stream()
                .map(notice -> new AnnouncementPage.Summary(notice.id().toString(), notice.title(), notice.region(),
                        notice.noticeDate(), NoticeLinks.publicLink(notice.officialUrl()), notice.sourceStatus(),
                        supplyTypes.getOrDefault(notice.id(), List.of())))
                .toList();
        return new AnnouncementPage(items, page, size, totalElements);
    }

    /**
     * 자격 분석에 필요한 공고·공급·주택형·접수 일정을 같은 DB 스냅샷에서 읽습니다.
     * 주택형을 생략한 요청은 {@code model}이 null이며 공고와 공급 정보는 그대로 제공합니다.
     *
     * @param announcementId 공고 ID
     * @param supplyId 공급 ID(같은 공고 소속이어야 함)
     * @param housingModelId 선택한 주택형 ID. 선택하지 않았으면 {@code null}
     * @return 같은 revision으로 묶인 공고·공급·주택형·일정 정보
     * @throws ApiException 공고·공급·주택형이 없거나 같은 공고와 공급에 속하는지 확인되지 않으면 404
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public EligibilitySource requireEligibilitySource(long announcementId, long supplyId, Long housingModelId) {
        var notice = repository.findById(announcementId).orElseThrow(ApiException::resourceNotFound);
        var supply = notice.supplies().stream()
                .filter(candidate -> candidate.id() == supplyId)
                .findFirst()
                .orElseThrow(ApiException::resourceNotFound);
        var model = housingModelId == null ? null : requireEligibilityModel(notice, supply.id(), housingModelId);
        var schedules = notice.schedules().stream()
                .filter(schedule -> Objects.equals(schedule.supplyId(), supply.id()))
                .filter(schedule -> ReceiptState.isReceipt(schedule.type()))
                .map(schedule -> new EligibilitySource.Schedule(schedule.id(), schedule.type(),
                        schedule.startsOn(), schedule.endsOn(), schedule.area()))
                .toList();
        return new EligibilitySource(notice.id(), notice.revision(), notice.noticeFingerprint(), notice.noticeDate(),
                NoticeLinks.publicLink(notice.officialUrl()), notice.region(), notice.sourceStatus(),
                notice.housingClassification(), notice.housingAreaCodes(), supply.id(), supply.type(), model, schedules,
                new EligibilitySource.Recruitment(EligibilitySource.RecruitmentType.valueOf(notice.recruitmentType()),
                        notice.remainingSupplyKind() == null ? null
                                : EligibilitySource.RemainingSupplyKind.valueOf(notice.remainingSupplyKind())),
                AnnouncementImportService.HousingType.valueOf(notice.housingType()), regulatedAreaOf(notice),
                model == null && !"GENERAL".equals(supply.type()) ? linkedQuantity(notice, supply.id())
                        : EligibilitySource.SupplyQuantity.UNKNOWN);
    }

    private static EligibilitySource.SupplyQuantity linkedQuantity(Announcement notice, Long supplyId) {
        // 양수 한 건이면 공급이 존재한다. 연결 누락이나 미확인이 섞인 경우 0세대로 단정하지 않는다.
        boolean linked = false;
        boolean unknown = false;
        for (var model : notice.models()) {
            for (var quantity : model.quantities()) {
                if (!supplyId.equals(quantity.supplyId())) {
                    continue;
                }
                linked = true;
                var state = EligibilitySource.SupplyQuantity.of(quantity.status(), quantity.householdCount());
                if (state == EligibilitySource.SupplyQuantity.POSITIVE) {
                    return state;
                }
                unknown |= state == EligibilitySource.SupplyQuantity.UNKNOWN;
            }
        }
        return linked && !unknown ? EligibilitySource.SupplyQuantity.ZERO : EligibilitySource.SupplyQuantity.UNKNOWN;
    }

    private static EligibilitySource.RegulatedArea regulatedAreaOf(Announcement notice) {
        return new EligibilitySource.RegulatedArea(
                EligibilitySource.RegulationStatus.fromSource(notice.speculativeOverheated()),
                EligibilitySource.RegulationStatus.fromSource(notice.adjustmentArea()));
    }

    /** 지정한 공고에 속한 단지의 확인된 좌표만 공개합니다. 공고 또는 단지 소속 불일치는 404입니다. */
    @Transactional(readOnly = true)
    public ComplexLocation requireComplexLocation(long announcementId, long complexId) {
        var notice = repository.findById(announcementId).orElseThrow(ApiException::resourceNotFound);
        var complex = notice.complexes().stream()
                .filter(candidate -> candidate.id() == complexId).findFirst().orElseThrow(ApiException::resourceNotFound);
        return complex.hasPublicCoordinates()
                ? new ComplexLocation(announcementId, complexId, complex.latitude(), complex.longitude())
                : new ComplexLocation(announcementId, complexId, null, null);
    }

    /** 외부 위치 조회 계약입니다. 좌표가 확인되지 않으면 두 값 모두 null입니다. */
    public record ComplexLocation(long announcementId, long complexId, BigDecimal latitude, BigDecimal longitude) {
    }

    /** 해당 공고의 주택형 원천 금액·revision을 제공합니다. 다른 공고 소속은 404입니다. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ModelPrice requireModelPrice(long announcementId, long modelId) {
        var notice = repository.findById(announcementId).orElseThrow(ApiException::resourceNotFound);
        var model = notice.models().stream().filter(candidate -> candidate.id() == modelId)
                .findFirst().orElseThrow(ApiException::resourceNotFound);
        return new ModelPrice(announcementId, modelId, notice.revision(), model.topPriceWon(),
                AnnouncementImportService.HousingType.valueOf(notice.housingType()),
                notice.supersededByAnnouncementId() != null);
    }

    /**
     * 공고에서 가격을 확인하지 못했으면 가격은 null입니다. 주택 유형은 분양과 임대를 구분할 때 씁니다.
     * {@code superseded}가 true이면 정정공고로 대체된 이전 공고의 가격입니다.
     */
    public record ModelPrice(long announcementId, long modelId, long revision, Long priceWon,
                             AnnouncementImportService.HousingType housingType, boolean superseded) {
    }

    private static EligibilitySource.Model requireEligibilityModel(Announcement notice, Long supplyId, Long modelId) {
        var model = notice.models().stream()
                .filter(candidate -> candidate.id().equals(modelId))
                .findFirst()
                .orElseThrow(ApiException::resourceNotFound);
        var quantity = model.quantities().stream()
                .filter(candidate -> candidate.supplyId().equals(supplyId))
                // SOURCE_EMPTY는 공급 연결이 확인됐고 수량만 비어 있는 경우입니다.
                .filter(candidate -> !"UNVERIFIED_MAPPING".equals(candidate.status()))
                .findFirst()
                .orElseThrow(ApiException::resourceNotFound);
        return new EligibilitySource.Model(model.id(), model.exclusiveAreaM2(), quantity.householdCount(),
                quantity.status());
    }
}
