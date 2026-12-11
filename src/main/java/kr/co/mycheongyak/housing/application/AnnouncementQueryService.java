package kr.co.mycheongyak.housing.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.housing.persistence.AnnouncementRepository;
import kr.co.mycheongyak.housing.persistence.NoticeHousingModel;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.data.domain.PageRequest;

import java.time.ZoneId;
import java.util.List;
import java.util.Objects;

/**
 * 공고 데이터를 읽어 다른 계층·도메인이 쓸 수 있는 형태로 만들어 주는 조회 서비스입니다.
 *
 * <h2>이 클래스가 하는 일</h2>
 * <ul>
 *   <li>{@link #getAnnouncement(long)}: 공고 상세 API의 실제 처리(완성된 대표 예제).</li>
 *   <li>{@link #requireEligibilitySource(long, long, Long)}: 자격 분석 도메인에 공고 정보를 넘겨 주는 공개 계약(김동윤 담당, 미구현).</li>
 *   <li>{@link #listAnnouncements(String, int, int)}: 공고 목록 API의 처리(김동윤 담당, 미구현).</li>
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
        var missingFields = notice.missingFields().stream()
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
     * 지역별 공고를 최신순 한 페이지로 돌려줍니다. <b>현재 미구현(501)</b>, 담당: 김동윤(공고 목록).
     *
     * <h2>입력과 기대 결과</h2>
     * 근거: OpenAPI listAnnouncements, docs/TEAM_PREPARATION.md 작업 표 "공고 목록".
     * <ul>
     *   <li>region=SEOUL → 서울 공고만. 날짜가 같으면 ID가 큰 공고가 먼저이고 공식 취소 공고는 없습니다.</li>
     *   <li>범위를 넘은 page는 400이 아니라 빈 items와 실제 총건수입니다.</li>
     *   <li>supplyTypes는 공급 행에서 파생합니다. 공급 행이 없으면 빈 배열입니다.</li>
     * </ul>
     *
     * <h2>작성할 테스트와 완료 기준</h2>
     * {@code AnnouncementListTest}의 [공고 1] 시나리오를 채우고 해당 메서드의 {@code @Disabled}를 제거합니다.
     * {@code ./gradlew check}가 통과하고 501 대신 계약 예시 형태의 200을 돌려주면 완료입니다.
     *
     * @param region SEOUL 또는 GYEONGGI. null이면 전체 지역(Controller에서 검증됨)
     * @param page 0부터 시작하는 페이지 번호
     * @param size 페이지 크기(1~50)
     * @return 목록 한 페이지와 전체 건수
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public AnnouncementPage listAnnouncements(String region, int page, int size) {
        @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
        public AnnouncementPage listAnnouncements(String region, int page, int size) {

            var result = repository.findAnnouncements(
                    region, PageRequest.of(page, size));

            var items = result.getContent().stream()
                    .map(notice -> new AnnouncementPage.Summary(
                            notice.id().toString(),
                            notice.title(),
                            notice.region(),
                            notice.noticeDate(),
                            NoticeLinks.publicLink(notice.officialUrl()),
                            notice.sourceStatus(),
                            notice.supplies().stream()
                                    .map(supply -> supply.type())
                                    .toList()
                    ))
                    .toList();

            return new AnnouncementPage(
                    items, page, size, result.getTotalElements()
            );
        }
                )
        //   1) AnnouncementRepository에 목록 쿼리를 추가한다.
        //   2) 공고일 내림차순(null은 맨 뒤), 같은 날짜는 ID 내림차순, page·size로 자른다.
        //   3) AnnouncementPage.Summary로 옮긴다. id는 문자열, officialUrl은 NoticeLinks.publicLink를 거친다.
        //   4) 공고마다 공급을 따로 읽으면 N+1이 되므로 실행 쿼리 수를 확인한다.
        //   5) 큰 page에서도 오프셋을 int로 곱하거나 변환해 500이 나지 않는지 테스트한다.
        throw ApiException.notImplemented();
    }

    /**
     * 자격 분석 도메인에 "분석에 필요한 공고 정보"를 같은 공고 버전으로 묶어 제공합니다. <b>현재 미구현(501)</b>입니다.
     *
     * <h2>담당과 목적</h2>
     * 담당: 김동윤(리뷰 강영훈). 박상민님의 자격 분석은 이 메서드의 반환값만 보고 판정하므로, 여기서 잘못된 공급·주택형을
     * 섞어 돌려주면 사용자는 엉뚱한 공고 기준으로 "신청 가능" 안내를 받게 됩니다. 소속 확인이 이 메서드의 핵심입니다.
     *
     * <h2>입력과 기대 결과</h2>
     * <pre>
     *   (1024, 2050, 3101)  → 문래 공고 · 일반공급 · 84A 주택형 정보, revision 포함
     *   (1024, 2050, null)  → 주택형을 고르지 않은 요청. 06 청약규칙은 분석에 필요한 주택형 생략을 MORE_INPUT_REQUIRED로
     *                         보므로, null일 때 무엇을 반환할지 자격 담당(박상민)과 먼저 합의합니다.
     *   (1024, 9999, ...)   → 다른 공고의 공급이거나 없는 공급 → 404 RESOURCE_NOT_FOUND
     *   (1024, 2050, 다른 공고의 주택형 ID) → 404, 해당 공급과 수량 연결이 확인되지 않은 주택형 → 404
     * </pre>
     *
     * <h2>구현 순서 가이드(정답 코드가 아니라 생각할 순서)</h2>
     * <ol>
     *   <li>{@link #getAnnouncement(long)}처럼 읽기 전용 + REPEATABLE_READ 트랜잭션을 사용해, 공고·공급·주택형·수량·일정을
     *       같은 스냅샷에서 읽습니다. 반환하는 revision도 그 스냅샷의 값이어야 합니다.</li>
     *   <li>공급이 이 공고 소속인지, 주택형이 이 공고 소속이고 해당 공급과 수량 행(housing_model_supply)으로 연결됐는지 확인합니다.</li>
     *   <li>필요한 값을 {@link EligibilitySource}로 옮깁니다. 접수 일정은 해당 공급에 연결된 일정만 넣습니다.
     *       값이 원천에 없으면 추정해서 채우지 말고 null(미확인)로 둡니다.</li>
     * </ol>
     *
     * <h2>작성할 테스트와 완료 기준</h2>
     * {@code AnnouncementListTest}에서 정상 반환, 다른 공고 소속 공급·주택형 404,
     * 반환 revision이 상세 응답의 announcementRevision과 같은지 확인합니다. 자격 담당과 반환 예시를 먼저 합의하세요.
     * 참고: {@code docs/TEAM_PREPARATION.md} "합의할 경계", {@code docs/SKELETON_HANDOFF.md} 계약 표.
     *
     * @param announcementId 공고 ID
     * @param supplyId 공급 ID(같은 공고 소속이어야 함)
     * @param housingModelId 선택한 주택형 ID. 선택하지 않았으면 {@code null}
     * @return 같은 revision으로 묶인 공고·공급·주택형·일정 정보
     * @throws ApiException 현재는 항상 501. 구현 후에는 없거나 다른 공고 소속이면 404
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public EligibilitySource requireEligibilitySource(long announcementId, long supplyId, Long housingModelId) {
        @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
        public EligibilitySource requireEligibilitySource(
        long announcementId, long supplyId, Long housingModelId) {

            // 공고 조회
            var notice = repository.findById(announcementId)
                    .orElseThrow(ApiException::resourceNotFound);

            // 해당 공고에 소속된 공급 조회
            var supply = notice.supplies().stream()
                    .filter(s -> Objects.equals(s.id(), supplyId))
                    .findFirst()
                    .orElseThrow(ApiException::resourceNotFound);

            // 선택한 주택형 및 공급 연결 확인
            NoticeHousingModel housingModel = null;

            if (housingModelId != null) {
                housingModel = notice.models().stream()
                        .filter(model -> Objects.equals(
                                model.id(), housingModelId))
                        .filter(model -> model.quantities().stream()
                                .anyMatch(quantity -> Objects.equals(
                                        quantity.supplyId(), supplyId)))
                        .findFirst()
                        .orElseThrow(ApiException::resourceNotFound);
            }

            // 해당 공급의 접수 일정 조회
            var schedules = notice.schedules().stream()
                    .filter(schedule -> Objects.equals(
                            schedule.supplyId(), supplyId))
                    .toList();

            // EligibilitySource 반환 코드 작성 필요
        }
        //   다른 공고 소속 또는 확인된 공급 연결이 없는 주택형은 RESOURCE_NOT_FOUND(ApiException.resourceNotFound).
        //   지문·주택 분류·주택건설지역 코드는 Announcement의 noticeFingerprint·housingClassification·housingAreaCodes를 쓴다.
        //   AnnouncementListTest의 소속·버전 시나리오로 검증한다.
        throw ApiException.notImplemented();
    }
}
