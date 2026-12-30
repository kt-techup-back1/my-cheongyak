# ERD · 스키마 정의서

[첫 통합 요구사항](04_MVP_기능정의서.md) · [첫 통합 OpenAPI](openapi-first-integration.yaml) · [전체 MVP 초안](openapi.yaml) · [자격 규칙](06_청약규칙.md)

**이 문서의 역할** · DB에 무엇을 어떤 제약으로 저장하는지 정하는 기준 문서입니다. 1~4절이 첫 통합(V1·V2) 범위, 5절은 후속 원천 원칙, 6절은 전체 MVP 신규 스키마(V3)입니다. DB·영속성 계층은 김한욱이 전담하며, 다른 팀원은 이 문서와 Repository 계약을 읽고 사용합니다.

**핵심 요약**

- 공고 아래에 단지 → 주택형, 공급 방식, 일정이 연결되며, 하위 데이터는 다른 공고와 섞이지 않게 소속 공고를 함께 가집니다.
- 외부 원천의 번호(주택관리번호·공고번호)로 중복 수집을 막고, 수집이 실패해도 기존 데이터를 지우지 않습니다.
- 비회원 입력(GUEST_DRAFT)의 보호·만료 규칙은 [보안 요구사항](03_보안요구사항.md) 2절을 따릅니다.

| 용어 | 뜻 |
| --- | --- |
| PK / FK | 행을 구분하는 기본 키 / 다른 테이블의 행을 가리키는 키 |
| UQ | 유일 제약. 같은 값 조합이 두 번 저장되지 않게 막습니다. 예: 같은 공고를 다시 수집해도 UQ(source, house_manage_no, notice_no) 때문에 행이 늘지 않습니다. |
| 복합 FK | 두 열을 묶어 참조하는 FK. 일정이 `(announcement_id, supply_id)`로 공급을 참조하면 다른 공고의 공급을 가리킬 수 없습니다. |
| JSONB | PostgreSQL의 JSON 저장 형식. 질문이 바뀌기 쉬운 임시 입력 답변에 씁니다. |
| `revision` | 공고 내용이 의미 있게 바뀔 때마다 1씩 올리는 공고 버전 번호 |
| `notice_fingerprint` | 판정에 영향을 주는 공고 내용으로 만든 지문. 정정공고로 내용이 바뀌었는지 알아내는 데 씁니다. |
| 일정 슬롯 | 청약홈 API가 일정 날짜를 담아 주는 칸. 예: 1순위 해당지역 접수 기간, 2순위 기타지역 접수 기간 |
| `EXPLAIN` | DB가 쿼리를 어떻게 실행할지 보여주는 명령. 인덱스가 실제로 쓰이는지 확인합니다. |

## 1. 첫 통합 관계

공고 한 건에 여러 단지가 있을 수 있습니다. 주택형은 공고에 나온 단지에, 자격과 접수 일정은 공고에 나온 공급 방식에 연결합니다. 같은 이름의 단지를 여러 공고에서 합치는 작업은 첫 통합에 필요하지 않습니다.

```mermaid
erDiagram
    ANNOUNCEMENT ||--o{ NOTICE_COMPLEX : "포함"
    ANNOUNCEMENT ||--o{ HOUSING_MODEL : "주택형"
    NOTICE_COMPLEX o|--o{ HOUSING_MODEL : "확인된 소속"
    ANNOUNCEMENT ||--o{ ANNOUNCEMENT_SUPPLY : "공급"
    HOUSING_MODEL ||--o{ HOUSING_MODEL_SUPPLY : "주택형별 수량"
    ANNOUNCEMENT_SUPPLY ||--o{ HOUSING_MODEL_SUPPLY : "유형별 수량"
    ANNOUNCEMENT ||--o{ ANNOUNCEMENT_SCHEDULE : "일정"
    ANNOUNCEMENT_SUPPLY o|--o{ ANNOUNCEMENT_SCHEDULE : "세부 일정"
    GUEST_DRAFT {
        bigint id PK
        string token_hash UK
        jsonb answers
        timestamptz created_at
        timestamptz expires_at
    }
```

## 2. 테이블과 제약

공개 ID는 양수 `BIGINT IDENTITY`를 사용하고 JSON에는 10진 문자열로 전달합니다. 원천 번호도 문자열로 보존합니다. 날짜만 제공하는 원천 값은 `DATE`, 사건 시각은 `TIMESTAMPTZ`를 사용합니다. 필수 열을 아래에 명시하고 나머지 열은 누락을 허용합니다.

| 테이블 | 필수 열과 키 | 누락 가능 열 |
| --- | --- | --- |
| ANNOUNCEMENT | `id` PK, `source`, `house_manage_no`, `notice_no`, `title`, `region`, `source_status`, `revision`, `notice_fingerprint`, `updated_at`, `last_seen_at`, `missing_fields`, `housing_classification`(`PRIVATE` / `NATIONAL` / `UNKNOWN`, 기본값 `UNKNOWN`). UQ(source, house_manage_no, notice_no). CHECK(`region` IN (SEOUL, GYEONGGI), `title` 빈 문자열 거부) | `notice_date`, `official_url`, `source_address`(공고 원천의 공급주소), `cancellation_evidence` JSONB, `housing_area_codes`, `speculative_overheated`, `adjustment_area`, `large_scale_site`, `metro_private_public_site` |
| NOTICE_COMPLEX | `id` PK, `announcement_id` FK, `complex_key`, `association_status`(NOTICE_GROUP 또는 VERIFIED). UQ(announcement_id, complex_key), UQ(announcement_id, id) | `name`, `address`. 좌표는 후속 시설 설계에서 추가 |
| HOUSING_MODEL | `id` PK, `announcement_id` FK, `model_key`, `model_no`, `source_supply_counts` JSONB. UQ(announcement_id, model_key), UQ(announcement_id, id) | `notice_complex_id`와 복합 FK(announcement_id, notice_complex_id), `name`, `exclusive_area_m2` NUMERIC > 0, `top_price_won` BIGINT ≥ 0, `special_household_total` INTEGER ≥ 0(원천 총계) |
| ANNOUNCEMENT_SUPPLY |  `id` PK, `announcement_id` FK, `type`. UQ(announcement_id, type), UQ(announcement_id, id) | 없음. type은 첫 OpenAPI의 SupplyType |
| HOUSING_MODEL_SUPPLY | `announcement_id`, `housing_model_id`, `supply_id`, `status`. PK(housing_model_id, supply_id), 복합 FK(announcement_id, housing_model_id) 및 FK(announcement_id, supply_id) | `household_count` INTEGER ≥ 0. CONFIRMED는 값 필수, SOURCE_EMPTY·UNVERIFIED_MAPPING은 null |
| ANNOUNCEMENT_SCHEDULE | `id` PK, `announcement_id` FK, `event_key`, `type`, `starts_on` DATE. UQ(announcement_id, event_key) | `supply_id`, `area`, `ends_on` DATE. 종료일은 시작일 이상. 공급 방식이 없는 공고 전체 일정은 supply_id null |
| ANNOUNCEMENT_IMPORT_BATCH | `id` PK, `source`, `scope_key`, `query_scope` JSONB, `observed_at`, `outcome`(COMPLETE/PARTIAL/FAILED), `received_row_count`, `distinct_source_key_count`, `page_evidence` JSONB | `expected_row_count`, `count_basis`. 기대 건수와 페이지 근거가 확인된 COMPLETE만 누락 판정에 사용 |
| GUEST_DRAFT | `id` PK, `token_hash` UQ, `answers` JSONB, `created_at`, `expires_at`. 최초 저장부터 7일(CHECK `expires_at = created_at + 168시간`) | JSON 객체에 `birthDate`, `residence`, 선택적 `subscriptionAccount` 및 조건부 확장용 `firstTimeBuyer`를 허용 계약에 따라 저장합니다. 키 생략은 미입력, JSON null은 미확인입니다. |

- **일정 소속** · 일정은 `(announcement_id, supply_id)`로 같은 공고의 공급 방식만 참조합니다. `supply_id`가 null인 일정은 별도 `announcement_id` FK로 공고를 참조합니다.
- **주택형·단지 연결** · 청약홈 주택형은 `(source, HOUSE_MANAGE_NO, PBLANC_NO)`로 부모 공고에 연결하고 `MODEL_NO` 원문을 `model_key`로 사용합니다. 부모 미연결이나 같은 키의 충돌은 수집 오류로 격리합니다. 청약홈 APT는 공고·주택관리번호·원천 공급주소(`HSSPLY_ADRES`)가 있고 다단지·소속 충돌 징후가 없으면 그 공고 안에서 관리번호를 `complex_key`로 NOTICE_GROUP을 자동 생성합니다. 원천 단지 식별자나 공식 단일 단지 근거가 확인되면 VERIFIED로 표시합니다. 다단지·주소 충돌 등으로 소속이 불명확하면 공고 아래 주택형·수량을 유지하고 `notice_complex_id`는 null로 둡니다. `HSSPLY_ADRES` 원문은 단지 연결과 별개로 `source_address`에 보존하며, 단지 확정·분리 후에도 기존 주택형 ID를 유지합니다. 공고 간 단지 병합 또는 도보 출발점 확정에 이 키를 사용하지 않습니다. 후속 원천의 모델 키는 원천별 고유 범위를 확인해 정의합니다.
- **면적** · 청약홈 `HOUSE_TY`의 전용면적 숫자와 유형 접미사를 해석하되, 공식 공급표와 대조한 형식에만 적용합니다. 예를 들어 문래 `084.9409A`의 전용면적은 84.9409㎡이고 `SUPLY_AR`는 공급면적 109.7007㎡입니다. 미검증 형식은 전용면적을 null로 둡니다. [해링턴 플레이스 문래 모집공고](https://www.xn--hj2b8hr9b52bo7rgihfns6hhx0a.com/assets/pdf/%EC%9E%85%EC%A3%BC%EC%9E%90%EB%AA%A8%EC%A7%91%EA%B3%B5%EA%B3%A0_%EC%B6%95%EC%95%BD.pdf#page=1)
- **일정 키** · 일정 `event_key`는 공급 방식 또는 공고 전체 구분과 원천 일정 슬롯에서 정합니다. 한 슬롯에서 날짜가 정정되면 같은 일정 ID를 유지합니다. 슬롯 구분이 불명확하거나 여러 공급 방식이 원천에서 구분되지 않으면 원문을 대조합니다.
- **버전과 지문** · 조회·분석에 의미 있는 변경으로 `revision`과 `updated_at`을 갱신합니다. `notice_fingerprint`는 규칙 입력에 영향을 주는 원문·원천 데이터의 정규화된 내용 지문이며 수집 시각과 상태 점검 값은 제외합니다. 검증한 지문과 다르면 공고별 규칙을 보류합니다. 지문 밖이라도 공개 조회에 보이는 단지 정보(단지 추가·삭제, 이름·주소·연결 상태, `numeric(9,6)` 기준 좌표 값)가 바뀌면 지문은 유지한 채 `revision`과 `updated_at`을 갱신합니다. 좌표 검증 시각·출처만 바뀐 경우는 버전을 올리지 않습니다. 규제지역 값(`speculative_overheated`, `adjustment_area`)도 지문에 넣지 않습니다. 비어 있던 값이 처음 채워지면 버전을 유지하고, 이미 있던 값이 다른 값으로 바뀔 때만 `revision`과 `updated_at`을 갱신합니다(#330). 동일 데이터 수집은 `last_seen_at`만 갱신합니다.
- **지역·규제·누락** · `housing_area_codes`는 검증된 주택건설지역 코드 집합입니다. 집합이 확인되지 않으면 null입니다. 규제·택지 원천값은 문자열로 보존하고, 원문과 대조된 뒤에만 판정에 사용합니다. 규제지역 값은 청약홈 본청약의 `Y`·`N`을 저장하며 2026-12-24에 공고 원문과 대조했습니다(#330). 응답에서 값이 빠지면 저장된 값을 유지합니다. null이나 모르는 값은 "규제 아님"이 아니라 확인되지 않은 값입니다. 택지 값은 아직 저장하지 않습니다. `missing_fields`는 상세 응답 경로와 사유의 JSONB 배열이며 누락이 확인되지 않으면 빈 배열입니다.
- **공급 등록** · 확인된 유형마다 `(announcement_id, type)`으로 공급 한 건과 안정적인 ID를 유지합니다. 해당 유형의 양수 물량 또는 원문 근거가 있을 때 유형을 등록합니다. 이미 확인된 유형의 주택형별 명시적 0은 0으로 저장합니다. 일부 주택형이 누락되거나 매핑 미확인이면 해당 수량과 이유를 구분합니다. 0만 있거나 총계만 확인된 경우 새 유형의 존재 근거로 삼지 않습니다. 정정은 같은 유형 ID를 유지하며 수량과 공개 내용을 갱신합니다.
- **유형과 분류** · `type`은 GENERAL, FIRST_TIME_BUYER, NEWLYWED 등 공급 세부 유형입니다. 일반/특별 상위 그룹은 유형에서 파생할 수 있고, 민영 여부는 별개의 공고 속성인 `housing_classification`으로 확인합니다. 분류별 분석 적용 범위와 보류 사유는 [청약 규칙](06_청약규칙.md#판정과-입력)을 따릅니다.
- **수량 원천** · `getAPTLttotPblancMdl`의 HOUSE_MANAGE_NO/PBLANC_NO/MODEL_NO를 문자열로 보존합니다. SUPLY_HSHLDCO → GENERAL, LFE_FRST_HSHLDCO → FIRST_TIME_BUYER, NWWDS_HSHLDCO → NEWLYWED, MNYCH_HSHLDCO → MULTI_CHILD, OLD_PARNTS_SUPORT_HSHLDCO → ELDERLY_PARENT_SUPPORT, INSTT_RECOMEND_HSHLDCO → INSTITUTION_RECOMMENDATION, TRANSR_INSTT_ENFSN_HSHLDCO → RELOCATED_INSTITUTION, NWBB_HSHLDCO → NEWBORN, YGMN_HSHLDCO → YOUTH입니다. 원천 수량은 `source_supply_counts`에 필드별로 보존하며 0, 명시적 null, 키 누락을 구분합니다. NEWBORN 자동 등록의 초기 범위는 2026-06-15 이후 모집공고한 민영 청약홈 APT 중 원천 매핑을 공식 공고와 대조해 승인한 형식입니다. 공고일·민영 분류가 확인되고 NWBB가 양수이며 필요한 원천 수량의 합이 SPSPLY_HSHLDCO와 일치하면 조회용 공급에 자동 등록합니다. 검산은 중복 가산 없이 해당 형식의 독립 특별공급 원천 필드로 수행하며, 필요한 필드의 누락·null을 임의로 0으로 맞추지 않습니다. 적용일·분류·수량의 누락이나 불일치 사례는 원천값과 보류 사유를 남깁니다. 국민주택·다른 원천은 별도 배정 근거와 해당 매핑을 검증한 뒤 자동화 범위를 확대합니다. YOUTH는 공식 공고의 별도 배정 및 양수 원천·소속을 대조한 경우 공개합니다. 공개 등록의 판단 근거(출처·적용 기준·검산 결과 또는 보류 사유)는 수집 기록에 남기고, 개인 자격 분석은 별도 규칙 검증 후 지원합니다. 기존 공급 안의 신생아 우선 단계는 상위 공급에 속하며 총계에 다시 더하지 않습니다. ETC_HSHLDCO는 의미를 원문과 대조한 범위에서만 SPECIAL_OTHER로 매핑합니다. SPSPLY_HSHLDCO는 별도 총계이며 차액을 세부 유형에 배정하지 않습니다. 총계 불일치나 총계만 있는 경우 상세에 누락·미확인 사유를 표시합니다. [청약홈 APT 주택형 API](https://www.data.go.kr/data/15098547/openapi.do)
- **선택 주택형과 접수 경로** · 분석 요청의 housingModelId는 공고·공급과 일치하는 HOUSING_MODEL_SUPPLY 관계로 확인합니다. 확인된 물량과 공고 일정은 기존 수량·일정 관계를 재사용합니다. 접수 후보의 제공 조건은 [청약 규칙](06_청약규칙.md#청약통장-요건과-공식-일정-안내)을 따르며, 공식 일정은 상세에서 확인합니다.
- **분석 결과** · 분석 결과를 첫 통합에서 별도 저장할 필요가 없습니다. 공고·공급 방식의 일관된 조회 결과와 유효한 임시 입력을 받아 요청 시 계산합니다. 입력은 [보안 요구사항](03_보안요구사항.md)에 따라 만료·파기합니다.

## 3. OpenAPI 대응

**주택 분류 원천 매핑** · 청약홈 APT 분양정보 `getAPTLttotPblancDetail`의 `HOUSE_DTL_SECD`(주택상세구분코드)를 문자열로 읽어 `01`(민영) → `PRIVATE`, `03`(국민) → `NATIONAL`로 저장합니다. 빈 값·누락·그 밖의 미인식 값은 `UNKNOWN`입니다. `HOUSE_SECD`는 APT 등 주택 구분이며 민영·국민 분류에는 사용하지 않습니다. 응답 필드는 API 명세에서, 두 코드값은 같은 제공기관의 공개 APT 파일 미리보기에서 확인했습니다. [청약홈 APT API 명세](https://www.data.go.kr/data/15098547/openapi.do) · [한국부동산원 APT 분양정보 미리보기](https://www.data.go.kr/data/15101046/fileData.do)

| API 값 | 저장 위치 또는 생성 방법 |
| --- | --- |
| 공고 id / title / region / noticeDate / officialUrl | ANNOUNCEMENT.id / title / region / notice_date / official_url |
| 상세 noticeAddress / complexes[].associationStatus / cancellationNoticeUrl | 공고의 source_address / 공고 기준 묶음과 확인 단지 구분 / 검토된 공고 전체 취소 근거 URL |
| 상세 updatedAt / complexes[].housingModels / unassignedHousingModels | ANNOUNCEMENT.updated_at / 소속 단지의 HOUSING_MODEL / notice_complex_id가 null인 같은 공고의 HOUSING_MODEL. 주택형은 한 위치에만 반환 |
| supplyTypes / supplies[].id·type, schedules[].supplyId | 확인된 유형의 중복 없는 목록 / ANNOUNCEMENT_SUPPLY.id·type, ANNOUNCEMENT_SCHEDULE.supply_id |
| housingModels[].supplyQuantities / specialHouseholdTotal | HOUSING_MODEL_SUPPLY의 공급 ID·수량·상태 / HOUSING_MODEL.special_household_total |
| exclusiveAreaM2 / topPriceWon, startsOn / endsOn | HOUSING_MODEL의 단위 확인 값, ANNOUNCEMENT_SCHEDULE의 원천 날짜 |
| answers / expiresAt | GUEST_DRAFT.answers / expires_at |
| sourceStatus / missingFields / schedules[].area | ANNOUNCEMENT의 출처 상태와 누락 기록 / ANNOUNCEMENT_SCHEDULE.area |
| referenceDate / lawRuleSetKey / noticeRuleSetKey / checks | 확인된 기준일과 적용 집합에서 계산. 사용하지 않은 집합은 null |
| announcementRevision | 상세와 분석이 각각 읽은 ANNOUNCEMENT.revision. 화면에서 버전 차이를 확인하면 상세 재조회 |

### 청약홈 APT 일정 매핑

| 공식 API 슬롯 | type / area | 공급 연결 및 event_key 기준 |
| --- | --- | --- |
| `RCEPT_BGNDE` / `RCEPT_ENDDE` | RECEIPT / null | 공고 전체 접수 요약 |
| `SPSPLY_RCEPT_BGNDE` / `SPSPLY_RCEPT_ENDDE` | SPECIAL_RECEIPT / null | 공고 공통 특별공급 일정(supply_id null). 원문에서 특정 유형 일정이 확인될 때만 유형에 연결 |
| `GNRL_RNK{1,2}_CRSPAREA_RCPTDE` / `GNRL_RNK{1,2}_CRSPAREA_ENDDE` | 순위별 접수 / LOCAL | 확인된 일반공급과 해당지역 슬롯 |
| `GNRL_RNK{1,2}_ETC_GG_RCPTDE` / `GNRL_RNK{1,2}_ETC_GG_ENDDE` | 순위별 접수 / PROVINCE | 확인된 일반공급과 경기지역 슬롯 |
| `GNRL_RNK{1,2}_ETC_AREA_RCPTDE` / `GNRL_RNK{1,2}_ETC_AREA_ENDDE` | 순위별 접수 / OTHER_AREA | 확인된 일반공급과 기타지역 슬롯 |
| `PRZWNER_PRESNATN_DE`, `CNTRCT_CNCLS_BGNDE` / `CNTRCT_CNCLS_ENDDE` | WINNER 또는 CONTRACT / null | 확인된 공고 또는 공급의 발표·계약 슬롯 |

날짜가 같아도 지역·순위가 다른 슬롯은 각각 유지합니다. 지역 공통 슬롯은 공식 원문에서 공통임을 확인한 경우에 등록합니다. 종료일 미확인은 null로 남기고, 당일 일정은 원문으로 시작·종료일이 같음을 확인한 경우에만 그렇게 표시합니다. 시작일이 없거나 날짜가 역전된 일정은 공개 일정에서 제외하고 누락 사유로 남깁니다. 순위별 키는 보관한 서울·경기 청약홈 응답에서 확인한 시작·종료 필드입니다. [청약홈 APT API](https://www.data.go.kr/data/15098547/openapi.do)

`area`의 LOCAL / PROVINCE / OTHER_AREA는 해당지역 / 원천의 별도 경기지역 / 기타지역 접수 칸을 뜻합니다. 같은 1순위라도 지역 우선공급에 따라 접수일이 다를 수 있어 따로 저장합니다.

### 청약홈 잔여세대 일정 매핑

| 원천 접수 슬롯 | ScheduleType / area | supplyId / eventKey |
| --- | --- | --- |
| `SUBSCRPT_RCEPT_BGNDE/ENDDE` | `RECEIPT` / null | null / `RECEIPT` (공고 전체 요약) |
| `GNRL_RCEPT_BGNDE/ENDDE` | `RECEIPT` / null | 확인된 일반공급 ID / `GENERAL_RECEIPT` |
| `SPSPLY_RCEPT_BGNDE/ENDDE` | `SPECIAL_RECEIPT` / null | 공통 슬롯은 null / `SPECIAL_RECEIPT`. 공고에서 특정 공급별 일정이 확인된 슬롯은 해당 공급 ID / `SPECIAL_RECEIPT:{안정 공급 키}` |

전체와 일반 슬롯의 날짜가 같아도 각각 보존합니다. 일반공급을 식별할 수 없으면 공급 연결을 보류하고 개인 경로를 만들지 않습니다. 전체 슬롯만 받은 경우 원문에서 일반공급 접수 기간임을 확인한 때에만 같은 날짜로 일반 슬롯을 등록합니다. 키에는 날짜를 넣지 않으며 같은 공고·슬롯을 재수집하거나 날짜를 정정하면 같은 ID를 갱신합니다. 시작일 누락·역전은 기존 처리와 같고, 종료일 미검증 상태의 공식 일정은 개인 경로에 연결하지 않습니다. 개인 경로는 최신 ACTIVE 공고의 지원 잔여세대 일반공급에서 해당 `supplyId`, 선택 주택형의 확인된 양수 물량, 자격 `MET`, 검증된 일반 접수 기간을 모두 확인한 경우에만 연결합니다. 미래 예상은 항상 빈 경로입니다.

## 4. 조회·수집 경계

- 목록은 공고 단위로 지역 조건 적용 후 `notice_date DESC NULLS LAST, id DESC`로 정렬합니다. 첫 계약은 0부터 시작하는 페이지와 크기 상한 50을 사용합니다. 목록의 정렬 후 상세 자식 데이터를 효율적으로 가져올 방식을 실제 쿼리로 확인합니다.
- 전체 목록에는 (notice_date DESC NULLS LAST, id DESC), 지역별 목록에는 (region, notice_date DESC NULLS LAST, id DESC)를 후보로 두었습니다. 지역별 인덱스 `announcement_latest_region_idx`는 V3, 전체 목록용 부분 인덱스 `announcement_latest_visible_idx`(취소 확정·대체 공고 제외)와 `housing_model_supply_announcement_idx (announcement_id, supply_id)`는 V9에서 추가했습니다. V9는 `EXPLAIN` 비교와 [k6 측정](../03_테스트결과/k6-부하테스트-212.md)이 근거이며, 인덱스 추가에 따른 수집 쓰기 시간은 측정하지 않았습니다. UQ가 FK 선두 인덱스를 이미 제공하는 경우 중복 인덱스를 만들 필요가 없습니다. 만료 정리에는 `guest_draft(expires_at)`를 사용합니다.
- **페이징·인덱스 구현과 확인(2026-12-28 코드 대조)** · 공개 목록은 `AnnouncementQueryService.listAnnouncements`가 위 정렬과 offset 방식으로 조회합니다. `AnnouncementListTest`의 `filtersByRegionAndExcludesCanceledNotices`·`ordersByNoticeDateThenIdWithNullDatesLast`·`returnsEmptyPageWithRealTotalBeyondRange`가 지역 조건·정렬·범위 밖 페이지를 확인합니다. 회원 목록의 페이징은 `MemberInterestIntegrationTest`의 `acceptsMaximumJpaOffsetAndRejectsLargerOffsets`·`viewsFilterBeforePagingAndOrderByUpdateTimeThenId`, `FirstIntegrationTest.notificationFeedScopesVisibleRowsAndBreaksTimeTiesById`, 맞춤 검색은 `RecommendationSearchTest.pagesCoverEveryNoticeOnce`가 확인합니다. 인덱스 사용을 `EXPLAIN`으로 확인하는 자동 테스트는 `MvpFoundationMigrationTest.selectiveFeedInterestAndFacilitySearchesUseIndexes`(알림 목록·관심 공고·시설)뿐이며, 이 테스트는 앱이 실행하는 쿼리가 아니라 테스트에 적은 대표 SQL의 실행 계획을 확인합니다. `announcement_latest_region_idx`와 V9 인덱스의 사용을 확인하는 자동 테스트는 없고, V9의 근거는 [k6 측정](../03_테스트결과/k6-부하테스트-212.md)의 수동 `EXPLAIN` 비교입니다.
- 첫 통합은 스케줄로 수집하며 같은 원천의 실행이 겹치지 않게 합니다. 관리자 수동 수집 API는 #189·#258에서 구현했습니다. 외부 통신·검증을 마친 뒤 공고 단위 트랜잭션으로 저장합니다. UQ로 중복을 막고, 실패·누락 응답만으로 기존 행을 삭제하지 않습니다. [PostgreSQL 제약](https://www.postgresql.org/docs/current/ddl-constraints.html)
- `source_status`는 ACTIVE, MISSING_UNCONFIRMED, CANCELED_CONFIRMED입니다. 같은 조회 범위의 전체 페이지를 성공적으로 확인한 뒤 빠진 기존 항목만 MISSING_UNCONFIRMED로 둡니다. 부분 실패·검색 범위 변경·수집 장애는 상태를 바꾸지 않습니다. 미확인 건은 같은 원천 키로 정상 재수신되면 ACTIVE로 복귀합니다. 상태가 바뀌면 `revision`과 `updated_at`을 갱신하고, 본문이 같으면 `notice_fingerprint`를 유지합니다. 출처 미확인 상태는 마지막 확인 정보·시각과 공식 링크를 상세에 보존하고 분석과 후보 집계를 보류합니다. 배치 기록의 `scope_key`는 동일한 원천·엔드포인트·필터·정렬을 정규화한 값입니다. `query_scope`에는 실행 당시의 절대 날짜 범위와 필터 값을 저장합니다.
- **완전 수집과 누락 판정** · 청약홈 필터 조회는 `matchCount`로 기대 건수를 확인합니다. 필터 없는 `totalCount`와 필터 적용 결과를 직접 비교하지 않습니다. 기대 건수가 확인되고 필요한 페이지 전체가 성공하며 건수·고유 원천 키가 일치하고 페이지 간 중복·범위 이탈·건수 변동이 없을 때 COMPLETE로 기록합니다. 확인이 부족하거나 저장이 끝나지 않은 실행은 누락 판정에 쓰지 않습니다. 기존 공고가 실제 조회 날짜 창과 필터에 속하는지 확인한 뒤에만 누락 상태로 전환합니다. 날짜 창 밖이거나 범위 포함 여부를 입증할 수 없는 공고는 기존 상태를 보존합니다. 기존 `ACTIVE` 공고가 있는 범위나 요청 지역에서 정상 응답으로 0건이 오면 원천의 일시적인 빈 응답일 수 있어, PARTIAL로 기록하고 그 실행의 누락 판정을 보류합니다(#418).
- `last_seen_at`은 해당 공고를 성공적으로 수신한 마지막 시각입니다. 동일 내용과 동일 상태를 재수집하면 이 값만 갱신합니다. 공식 취소는 기본 목록에서 제외하고 상세에 남깁니다. 첫 통합에서는 리뷰된 공식 증거를 수집 내부 입력으로 받습니다. 원천 공고 키, 공식 URL, 게시일, 확인 시각과 취소 범위를 기록합니다. 정확히 일치하는 공고 전체 취소만 `CANCELED_CONFIRMED`로 전환하고 취소 링크를 상세에 노출합니다. 특정 공급만 취소됐거나 대상 식별이 불명확하면 공고 전체 상태를 유지합니다. 누락·부분 실패·수집 장애는 취소 근거가 될 수 없습니다. 취소 확정 건은 단순 재등장만으로 복귀시키지 않으며 공식 상태를 다시 확인합니다. 개발·테스트는 검토한 근거 입력을 격리 DB에 재현합니다. 2026-12-17에 관리자가 같은 근거를 등록하는 `confirmAnnouncementCancellation` 계약을 추가했고 #235에서 구현했습니다.
- **저장 제약** · Flyway V2는 공고의 `source`, `house_manage_no`, `notice_no`가 공백뿐인 값을 거부합니다. `CANCELED_CONFIRMED`의 `cancellation_evidence`에는 행의 원천 번호와 일치하는 `key.houseManageNo`·`key.noticeNo`, `entireNotice: true`, `officialUrl`, `publishedOn`, `verifiedAt`이 필요합니다. DB는 필수 구조와 URL·날짜 문자열 형식을 검사합니다. 공식 게시 여부, 원문과 공고의 일치, 취소 범위 판정은 수집 담당자가 검토합니다.

```mermaid
stateDiagram-v2
    [*] --> ACTIVE: 수집 성공
    ACTIVE --> MISSING_UNCONFIRMED: 같은 조회 범위 전체를 정상 조회했는데 빠짐
    MISSING_UNCONFIRMED --> ACTIVE: 같은 원천 키로 정상 재수신
    ACTIVE --> CANCELED_CONFIRMED: 공식 취소 근거 확인
    MISSING_UNCONFIRMED --> CANCELED_CONFIRMED: 공식 취소 근거 확인
    note right of ACTIVE: 부분 실패·수집 장애는 상태를 바꾸지 않고 기존 데이터를 유지
```

그림은 이 절의 규칙을 옮긴 것입니다. 공식 취소가 확정된 공고는 재등장만으로 상태를 바꾸지 않습니다.

- 첫 통합의 수집 검증은 승인된 원천 응답 표본을 보관해 테스트 프로필에서 수집 서비스로 재현합니다. 정상 뒤 오류·부분 응답·누락을 주입해 재수집과 상태 전이를 확인합니다.

## 5. 후속 원천 데이터 원칙

청약홈 잔여세대는 본청약과 다른 엔드포인트에서 옵니다(`getRemndrLttotPblancDetail/Mdl` — 무순위 사후 `HOUSE_SECD=04`·불법행위 재공급 `06`, `getOPTLttotPblancDetail/Mdl` — 임의공급). 엔드포인트 사이에 `HOUSE_MANAGE_NO`·`PBLANC_NO` 번호 체계가 겹치지 않는다는 공식 근거가 없으므로 원천을 나눠 `source`를 `CHEONGYAKHOME_REMAINING`·`CHEONGYAKHOME_OPTIONAL`로 저장합니다(본청약 `source` 표기는 `#162`에서 확정). 같은 단지의 본청약과는 `house_manage_no`가 같으면 화면에서 연결해 보여 줄 수 있지만 같은 공고 행으로 합치지 않습니다. 원천별 수집 배치(`announcement_import_batch.source`)도 나눠 누락 판정이 섞이지 않게 합니다. 잔여세대 주택형은 같은 규칙으로 부모 공고에 연결하되 임의공급 주택형 응답에는 `SUPLY_AR`가 없어 면적은 `HOUSE_TY` 원문에서 검증된 경우만 채웁니다.

마이홈 등 후속 원천은 공고 식별자와 지역별 공급 행 식별을 구분합니다. 2026-12-15 실호출(249행)에서 전국 수시모집 전세임대 4건(`19631`, `19832`, `19833`, `19834`)이 서울특별시·경기도를 동시에 포함하고, `pblancId+houseSn` 14개 키가 지역별 다중 행이며 `pblancId=21640`처럼 `houseSn=0`·주소 공란 행이 복수로 반환됨을 확인했습니다. 이에 따라 마이홈은 서울·경기 행만 필터링해 공고 키를 `(source='MYHOME', house_manage_no=pblancId, notice_no=region)`으로 분리 저장하고, 주택형·단지 키 및 `rentGtn=0` → `null` 정규화는 [07 §5](07_MVP_구현명세_및_인수기준.md#5-외부-api-실호출-결과-기반-정규화오류-처리인수-기준)를 따릅니다. 마이홈의 `beforePblancId` 정정공고는 원본이 응답에 `일반공고`로 계속 남으므로, V3에서 추가한 `superseded_by_announcement_id`·`before_source_notice_no`로 같은 지역(`region`)끼리만 정정 계보를 연결해 이력을 보존하고, 공개 목록·지도·추천·달력에는 `superseded_by_announcement_id IS NULL`인 최신 공개본만 표시합니다. 링크가 불확실한 행은 임의 병합하지 않습니다. 목록은 공고 단위로, 상세는 확인된 공급 지역 단위로 조립합니다.

후속 지도 핀은 공고·단지 ID를 같이 사용하고, 자금 계산은 해당 공고 소속 주택형 ID를 확인합니다. 다른 공고의 단지·주택형·공급을 요청에 섞으면 없는 조합으로 처리합니다. `InterestStatus`, `NotificationType` 등 코드값의 CHECK는 [OpenAPI](openapi.yaml) enum과 같게 맞춥니다.

## 6. Flyway V3 MVP 스키마 (2026-12-15 결정)

**왜 한 번에 만드나요?** 팀원이 각자 테이블을 추가하면 마이그레이션 번호가 충돌하고, 같은 회원·공고를 가리키는 FK와 제약이 제각각이 됩니다. 그래서 전체 MVP에 필요한 신규 테이블을 V3 하나로 먼저 만들고, 팀원은 만들어진 Entity·Repository를 사용해 비즈니스 로직만 구현합니다.

- **담당** · ERD, Flyway, JPA Entity·연관관계, Repository·쿼리, 인덱스·제약은 김한욱이 전담합니다. 변경이 필요하면 [협업 가이드](../../docs/GUIDE.md#db와-영속성-변경-요청)의 "DB와 영속성 변경 요청" 절차를 따릅니다.
- **버전 번호** · `V3`는 이 작업(#178)에 할당합니다. V1·V2는 이미 적용됐으므로 주석 한 글자도 고치지 않으며, V3 병합 뒤의 변경은 V4부터 새 파일로 추가합니다. `V4__profile_replace_persistence_support.sql`(#246)은 세대원 `owned_home_previously`→`owns_home_previously` 이름 변경과 세대원·보유 주택 `UNIQUE(member_id, sort_order)`의 `DEFERRABLE INITIALLY IMMEDIATE` 전환만 담으며, 후순위 #203의 첨부문서 테이블은 그 다음 번호로 추가합니다. `V7__rename_paid_income_tax_for_five_years.sql`(#242)은 본인·배우자의 `paid_income_tax_five_years`를 API 이름과 같은 `paid_income_tax_for_five_years`로 바꾸며 값은 유지합니다. `V8__manual_sync_lh_sources.sql`(#258)은 수동 수집 원천·단계 CHECK에 LH 일반·사전청약을 추가하고 진행 중 요청 부분 UQ가 `MYHOME`과 `LH`를 같은 원천으로 보게 바꿉니다. `V6__walking_route_cache_coordinates.sql`(#190)은 도보 캐시에 출발·도착 좌표 열 4개를 더하고, `V9__add_query_indexes.sql`(#212)은 4절의 조회 인덱스 2개를 더합니다. V5는 아래 제58조 부적격 당첨 취소 이력에 적습니다.
- **공통 규칙** · ID는 V1과 같은 양수 `bigint GENERATED BY DEFAULT AS IDENTITY`(세션만 `uuid`), 문자열 코드는 `text` + CHECK, 금액은 `bigint ≥ 0`(원), 날짜는 `date`, 사건 시각은 `timestamptz`입니다. 회원 소유 행은 `member_id` FK `ON DELETE CASCADE`로 탈퇴 시 함께 지웁니다(탈퇴는 회원 행을 실제로 삭제하는 Hard Delete입니다. 아래 "탈퇴 삭제 범위").
- **애플리케이션 검증과 DB 제약을 둘 다 둡니다.** 400 응답과 메시지는 DTO 검증이 맡고, DB 제약은 검증을 빠뜨린 코드가 잘못된 값을 저장하지 못하게 막는 마지막 방어선입니다.

### 회원·인증

| 테이블 | 열과 제약 | 쓰는 곳 |
| --- | --- | --- |
| `member` | `id`, `email` text NULL(소문자·앞뒤 공백 제거 후 저장, CHECK `email = lower(btrim(email))`, 길이 ≤ 254, UQ), `password_hash` text NULL(카카오 전용 계정은 null), `role` CHECK(USER, ADMIN) 기본 USER, `email_verified_at` NULL, `created_at`, `updated_at` | 가입·로그인·이메일 확인·알림 설정 |
| `member_external_account` | `id`, `member_id` FK, `provider` CHECK(KAKAO), `subject` text(카카오 회원번호 문자열), `linked_at`. UQ(provider, subject), UQ(member_id, provider) | 카카오 로그인 |
| `member_session` | `id` uuid PK(JWT `sid`, `gen_random_uuid()`), `member_id` FK, `auth_method` CHECK(PASSWORD, KAKAO)(재인증 판단용 로그인 수단), `refresh_hash` bytea(32) UQ, `previous_refresh_hash` bytea(32) NULL UQ, `rotated_at` NULL, `created_at`, `expires_at`(절대 만료), `revoked_at` NULL, `revoke_reason` NULL CHECK(LOGOUT, REUSE_DETECTED, PASSWORD_RESET, WITHDRAWAL). CHECK(`revoked_at`과 `revoke_reason`은 함께 null이거나 함께 값), CHECK(`expires_at > created_at`). INDEX(member_id) | 재발급·로그아웃·전체 세션 폐기. 재인증은 `auth_method`와 `created_at`으로 판단합니다([보안 요구사항](03_보안요구사항.md) "재인증"). 교체 규칙은 [보안 요구사항](03_보안요구사항.md) "동시 재발급과 재사용 공격" |
| `member_one_time_token` | `id`, `member_id` FK, `purpose` CHECK(PASSWORD_RESET, EMAIL_VERIFICATION), `token_hash` bytea(32) UQ, `created_at`, `expires_at`, `used_at` NULL. UQ(member_id, purpose), CHECK(`expires_at > created_at`) | 같은 종류를 다시 요청하면 같은 행의 해시·만료를 교체해 이전 토큰을 무효로 만듭니다. 사용은 `used_at IS NULL AND expires_at > now()` 조건부 UPDATE가 1행일 때만 성공 |
| `kakao_login_transaction` | `id`, `state_hash` bytea(32) UQ, `browser_binding_hash` bytea(32)(거래 쿠키 해시), `mode` CHECK(LOGIN, SIGNUP), `notify_in_app` boolean NULL, `notify_email` boolean NULL, `status` CHECK(PENDING, LINK_PENDING, COMPLETED, FAILED), `created_at`, `expires_at`(10분, 제안), `consumed_at` NULL, `kakao_subject` text NULL, `link_member_id` FK NULL(`ON DELETE CASCADE`). CHECK(SIGNUP이면 `notify_in_app`·`notify_email` 필수, LOGIN이면 둘 다 null), CHECK(LINK_PENDING이면 `kakao_subject`·`link_member_id` 필수). CHECK(`expires_at > created_at`). INDEX(expires_at), INDEX(link_member_id) | 콜백은 `state_hash`·쿠키 해시가 일치하고 `status = 'PENDING' AND consumed_at IS NULL AND expires_at > now()`인 행을 조건부 UPDATE해 1행일 때만 진행합니다(재사용·재전송 차단). 같은 이메일의 회원이 있으면 `LINK_PENDING`으로 바꾸고 `expires_at`을 그 시각부터 10분(제안)으로 다시 정합니다. 연결 완료(`completeKakaoLink`)는 쿠키 해시와 대상 회원 및 `LINK_PENDING` 미만료 조건이 맞는 거래 행을 잠가 `member_external_account`를 삽입하고 같은 트랜잭션에서 거래 상태를 기록합니다. 삽입에 성공하면 `COMPLETED`입니다. 고유 키 충돌은 `ON CONFLICT DO NOTHING`으로 처리하여 `FAILED`를 커밋합니다. 거래 소유·결속 검증 실패는 다른 거래를 변경하지 않습니다. 카카오 토큰·인가 코드 원문은 저장하지 않습니다 |

- 카카오가 이메일을 주지 않을 수 있어 `member.email`은 null을 허용합니다. 이메일이 없는 회원은 이메일 알림을 켤 수 없습니다(`409 EMAIL_NOT_VERIFIED`). 이메일 없이 카카오로 가입하면서 이메일 수신을 고른 경우 EMAIL 채널은 꺼진 상태로 만들고 화면에서 안내합니다.
- 이메일이 같다는 이유로 카카오 계정을 자동 연결하지 않습니다. 연결은 기존 계정으로 로그인·재인증한 회원이 `completeKakaoLink`로만 완료합니다([보안 요구사항](03_보안요구사항.md) "카카오 계정 연결").
- 만료되거나 사용한 일회성 토큰과 만료되거나 결과가 확정된 카카오 거래는 하루 1회 지웁니다(#226, 실행 조건은 [보안 2절](03_보안요구사항.md#2-첫-통합-임시-입력)). 카카오 거래는 콜백을 받은 뒤에도 토큰 교환·계정 연결이 남아 있을 수 있어 `consumed_at`만으로는 지우지 않습니다.

### 프로필·선호 (관계형 저장)

임시 입력(GUEST_DRAFT)은 7일 뒤 사라지는 입력이라 기존 JSONB를 유지합니다. 회원 프로필은 오래 보관하고 조건별로 조회·검증하므로 **질문마다 타입이 있는 열**로 저장합니다. 질문의 뜻과 검증 규칙은 비회원과 같은 공통 답변 모델·검증기를 사용하고([아키텍처](05_시스템아키텍처_기술스택.md#공통-답변-모델) "공통 답변 모델"), 저장 구조만 다릅니다.

| 테이블 | 열과 제약 |
| --- | --- |
| `member_profile` | `member_id` PK·FK, `revision` bigint ≥ 0, `updated_at`. 본인 답변: `birth_date`, `is_householder`, `owns_home`, `owned_home_previously`, `disposed_home_on`, `has_winning_history`, `has_disqualified_win_cancellation` boolean NULL, `disqualified_won_on` date NULL (V5), `household_size` ≥ 0, `child_count` ≥ 0, `applying_with` NOT NULL 기본 'ALONE' CHECK(ALONE, SPOUSE, FIANCE — 분석 명의 범위), `marital_status` CHECK(SINGLE, PRE_MARRIED, MARRIED, DIVORCED, WIDOWED — 법적 혼인 상태 5종), `fact_as_of_date` date NULL(구버전 단일 기준일 — `factConfirmationDates` 전체 생략 시에만 제한 fallback, 명시적 NULL 그룹에는 재적용 금지), **그룹별 사실 확인 기준일 4열 + 산정 기준연도 2열**(`household_confirmed_on`, `housing_confirmed_on`, `income_asset_confirmed_on`, `subscription_confirmed_on` date NULL, `income_reference_year` smallint 2020~2100 NULL, `asset_reference_year` smallint 2020~2100 NULL — 그룹 전체 확인 시에만 갱신, 미래 날짜 거부, 선호·타 그룹 수정 시 미갱신), 확인일은 판정을 막지 않음(공고일 이후 변동 정보가 없으면 현재 상태로 추정 판정, [06-1 기준 시점](06-1_청약판정_구현명세.md#법적-판정-기준-시점과-비소급-원칙)), `household_members_complete` boolean, `household_owned_home_count` smallint 0~99, `owned_homes_complete` boolean, `monthly_applicant_income_won` bigint ≥ 0, `unborn_child_count` smallint 0~10(운영 기본 수집 OFF, 민감정보 검토·동의 확정 전 차단), `is_single_parent_household` boolean, `employment_started_on` date, `total_employment_months` smallint 0~600, `marriage_planned_on`, `paid_income_tax_for_five_years`, `monthly_household_income_won`, `household_assets_won`, `real_estate_assets_won`, `car_value_won`, `dual_income`, `youth_status` CHECK(STUDYING, GRADUATED, EMPLOYED, OTHER), `graduated_on`, `monthly_parent_income_won`, `parent_assets_won`, `support_status` text(≤ 40), 거주 답변(아래 Embeddable), 청약통장 답변(아래 Embeddable). 필수 선택형 `applying_with` 외 전 열 NULL 허용. **혼인·명의 전수 조합 DB CHECK**: `marital_status IS NULL OR (marital_status = 'MARRIED' AND applying_with IN ('ALONE','SPOUSE')) OR (marital_status = 'PRE_MARRIED' AND applying_with IN ('ALONE','FIANCE')) OR (marital_status IN ('SINGLE','DIVORCED','WIDOWED') AND applying_with = 'ALONE')` (`PRE_MARRIED+SPOUSE`, `SINGLE/DIVORCED/WIDOWED+SPOUSE/FIANCE`, `MARRIED+FIANCE` 전부 차단) |
| `member_profile_spouse` | `member_id` PK·FK(`member_profile`), `married_on`, `same_resident_register_as_applicant` boolean(본인·배우자 동일 등본 여부 — 분리세대 배우자 명의 부양가족 판정용), `owns_home`, `owned_home_previously` boolean, `disposed_home_on` date, `has_winning_history` boolean, `has_disqualified_win_cancellation` boolean NULL, `disqualified_won_on` date NULL (V5), `monthly_income_won` bigint ≥ 0, `birth_date`, `is_householder`, `paid_income_tax_for_five_years`, 거주 답변, 청약통장 답변(**배우자 명의 분석뿐 아니라 본인만 분석하는 기혼자의 배우자 통장 50% 가산에도 사용**). **보존 및 초기화 규칙**: `marital_status IN ('MARRIED','PRE_MARRIED')`이면 `applying_with=ALONE` 변경·구버전(`clientSchemaVersion=1`) 생략 요청에서도 배우자 행과 내부 확장 열을 보존합니다. 혼인 종료(`SINGLE`/`DIVORCED`/`WIDOWED`) 전환 또는 `spouseResetConfirmed=true` 시에는 ① `member_profile_spouse` 행과 ② **배우자 단독** `member_winning_record(owner_role='SPOUSE')`·`member_owned_home(owner_role='SPOUSE')`만 삭제하고, ③ **본인·배우자 공동 소유 주택(`owner_role='JOINT_APPLICANT_SPOUSE'`)은 절대 삭제하지 않고 `ownership_needs_reconfirmation = true`로 전환해 보존**합니다(본인 보유 주택 유실 및 무주택 오판 차단) |
| `member_household_member` | `id`, `member_id` FK, `member_key` text(1~36자) NOT NULL(UUID 등 안정 식별자, 최초 저장 시 서버 발급), `sort_order` smallint 0~29, `relationship` CHECK(LINEAL_ASCENDANT, SPOUSE_LINEAL_ASCENDANT, LINEAL_DESCENDANT, OTHER), `birth_date`, `owns_home`, `joined_household_on`, `owns_home_previously`(V4에서 `owned_home_previously`를 API 이름에 맞춰 변경), `disposed_home_on`, `same_resident_register` boolean, `registered_with` CHECK(APPLICANT, SPOUSE, BOTH), `actually_residing_together` boolean, `is_unmarried` boolean, `overseas_stay_exceeded` CHECK(YES, NO), `spouse_owns_home` boolean, `is_adopted` boolean, `adopted_on` date. UQ(member_id, member_key), UQ(member_id, sort_order)(V4부터 `DEFERRABLE INITIALLY IMMEDIATE` — 순서 교환을 한 문장으로 허용하되 중복은 문장 끝에 즉시 거부), UQ(member_id, id). **구버전 보호**: DB에 세대원 확장 열 또는 세대원 귀속 `member_owned_home`/`member_winning_record`가 있는 상태에서 `clientSchemaVersion=1` 요청이 `memberKey` 없는 `household[]`를 보내면 임의 매칭·삭제하지 않고 `409 STATE_CONFLICT`로 최신 화면 수정을 안내 |
| `member_winning_record` | `id`, `member_id` FK, `owner_role` text NOT NULL 기본 'APPLICANT' CHECK(APPLICANT, SPOUSE, HOUSEHOLD_MEMBER), `household_member_id` NULL(CHECK `(owner_role = 'HOUSEHOLD_MEMBER') = (household_member_id IS NOT NULL)`), `won_on`, `type` text(≤ 40, 기존 호환 유지), `supply_category` CHECK(GENERAL_POINT, GENERAL_LOTTERY, SP_FIRST, SP_MARRY, SP_MULTI, SP_ELDER, SP_NEW, SP_YOUTH, SP_ORG, PUBLIC_RENTAL, OTHER), `special_supply_exemption_type` CHECK(NONE, PRE_MARRIAGE_NEWLYWED, CHILDBIRTH_EXTRA_ONCE — 제55조의3 ②·③ 특례 사용 이력 구분), `rewinning_restriction_until` date. 복합 FK(`member_id`, `household_member_id`) → `member_household_member(member_id, id)`. DB에 v2 확장 당첨 열이 저장된 상태에서 `clientSchemaVersion=1`이 `winningHistory[]`를 보내면 `409 STATE_CONFLICT`로 보호 |
| `member_owned_home` | `id`, `member_id` FK(`ON DELETE CASCADE`), **`home_key`** text(≤ 36) NOT NULL(UUID 등 안정 식별자, 최초 저장 시 서버 발급), `sort_order` smallint 0~9, `owner_role` text NOT NULL CHECK(APPLICANT, SPOUSE, JOINT_APPLICANT_SPOUSE, HOUSEHOLD_MEMBER, JOINT_WITH_HOUSEHOLD — 물리 주택 1호=1행 원칙으로 공동 소유 중복 계산 차단), `household_member_id` NULL(CHECK `owner_role = 'HOUSEHOLD_MEMBER' AND household_member_id IS NOT NULL OR owner_role = 'JOINT_WITH_HOUSEHOLD' OR owner_role IN ('APPLICANT','SPOUSE','JOINT_APPLICANT_SPOUSE') AND household_member_id IS NULL` — `JOINT_WITH_HOUSEHOLD`는 공동 소유 세대원 삭제 시 본인 보유 주택 보존 + `ownership_needs_reconfirmation=true`를 위해 `household_member_id NULL` 허용), `asset_kind` CHECK(HOUSE, PRESALE_RIGHT, OCCUPANCY_RIGHT), `housing_kind` CHECK(APARTMENT, DETACHED, MULTI_USER, MULTI_HOUSEHOLD, ROW_HOUSE, MULTI_FAMILY, URBAN_HOUSING, OFFICETEL, OTHER), `exclusive_area_m2` numeric(7,2) CHECK(`> 0`), `official_price_won` bigint CHECK(`>= 0`), `official_price_base_year` smallint CHECK(`BETWEEN 1990 AND 2100`), `acquisition_price_won` bigint CHECK(`>= 0`), `ownership_share_percent` numeric(5,2) CHECK(`> 0 AND <= 100`), `acquisition_reason` CHECK(PURCHASE, INHERITANCE, GIFT, FIRST_COME_UNSOLD, JEONSE_DEPOSIT_UNRETURNED_AUCTION, TENANT_LIFETIME_FIRST_PURCHASE, RELOCATION, OTHER), `acquired_from_original_supply` boolean, `located_in_metro_area` boolean, `located_in_non_urban_or_myeon` boolean, `relocated_from_location` boolean, `lived_in_before_acquisition_one_year` boolean, `use_approved_on` date, `built_year` smallint CHECK(`BETWEEN 1900 AND 2100`), `acquired_on` date, `has_differing_co_owner_terms` boolean NULL(공동 소유자 간 지분·취득사유·연령 상이 또는 3인 이상 복합 공동소유 시 `true` → 보류), `ownership_needs_reconfirmation` boolean NOT NULL 기본 `false`(서버 관리 전용, 혼인 종료·배우자 변경·공동 소유 세대원 삭제 시 `true` → 주택 보존 + 무주택 판정 보류; 일반 수정·생략·구버전 요청으로 해제·삭제 불가, `home_key`와 `reconfirmationResolution` 명시 처리로만 해제/처분 반영). UQ(member_id, home_key), UQ(member_id, sort_order)(V4부터 `DEFERRABLE INITIALLY IMMEDIATE`), 복합 FK(`member_id`, `household_member_id`) → `member_household_member(member_id, id)`. 별도 소유자 다대다 관계 테이블은 MVP 복잡도 대비 과도해 도입하지 않으며 복합·상이 조건은 보류로 처리. **주소·동호수·등기번호 미수집** |
| `member_preference` | `member_id` PK·FK, `updated_at` |
| `member_preferred_region` · `member_preferred_facility` · `member_preferred_housing_type` | 각각 (`member_id`, 코드) 복합 PK로 중복 선택을 막습니다. 코드 CHECK는 지역 SEOUL·GYEONGGI, `FacilityCategory` 10종, `HousingType` 8종 |
| `profile_draft_import` | `id`, `member_id` FK, `idempotency_key` text(≤ 100), `request_hash` bytea(32)(요청 본문 정규화 해시), `completed_at`. UQ(member_id, idempotency_key). 임시 입력 사본은 저장하지 않습니다 |

**제58조 부적격 당첨 취소 이력(V5)**은 본인·배우자 각각 이력 여부와 가장 최근 부적격 당첨일을 저장합니다. 두 테이블에 `CHECK (disqualified_won_on IS NULL OR has_disqualified_win_cancellation IS TRUE)`를 적용합니다. 기존 행의 두 값은 `NULL`이며 미입력을 뜻합니다. 확인일은 기존 당첨 이력과 같은 `member_profile.housing_confirmed_on`(`factConfirmationDates.housingConfirmedOn`)을 재사용합니다.

- **Embeddable** · 같은 묶음이 본인과 배우자에게 반복되는 거주 답변(`current_sido_code` char(2), `current_sigungu_code` char(5), `overseas_stay_exceeded` CHECK(YES, NO), **`overseas_stay_business_exempt`** boolean, **`currently_in_korea`** boolean, `continuous_sido_code`·`continuous_sido_since`, `continuous_housing_area_code`·`continuous_housing_area_since`)과 청약통장 답변(`account_has_account`, `account_type`, `account_qualifying_joined_on`, `account_recognized_amount_won`, `account_opened_on`, `account_recognized_payment_count`, `account_recognized_payment_won`, `account_deposit_won`, **`account_was_used_for_winning`** boolean)만 `@Embeddable`로 재사용합니다. 계속 거주 배열은 OpenAPI상 SIDO·HOUSING_AREA 단계별 최대 1건씩이라 열 두 쌍으로 충분합니다. 지역 코드는 정규식 CHECK(`^[0-9]{2}$`, `^[0-9]{5}$`)를 둡니다.
- **revision** · 교체·이관은 `UPDATE … SET revision = revision + 1 WHERE member_id = ? AND revision = ?`가 1행일 때만 성공하고 0행이면 `409 STATE_CONFLICT`입니다. 처음 저장은 INSERT이며 PK 충돌도 409입니다. JPA `@Version`을 쓰면 같은 효과를 내므로 둘 중 하나만 씁니다(구현 시 선택하고 동시성 테스트로 확인).

**이관 트랜잭션(#184)** · 같은 회원의 이관은 회원 행 잠금으로 직렬화합니다. 트랜잭션에서 회원·키의 완료 기록을 먼저 확인합니다. 완료 기록이 없으면 임시 행을 잠그고 만료를 확인한 뒤 프로필을 검사합니다. 프로필이 있으면 호출자 revision으로 조건부 갱신하고, 없으면 PK가 유일한 INSERT를 사용합니다. 다른 API의 교체에도 같은 CAS를 적용합니다. CAS 0행 또는 동시 첫 INSERT 충돌은 전부 롤백하고 `409 STATE_CONFLICT`로 변환합니다. 프로필·선호 쓰기, 완료 기록 INSERT, 임시 행 삭제는 한 번에 커밋합니다. 자동 이관의 선호 쓰기는 임시 입력에 `preferredHousingTypes` 값이 있을 때만 하며, 기존 `member_preferred_region`·`member_preferred_facility` 값은 유지합니다. 값이 없으면 선호 3종을 모두 그대로 둡니다([2026-12-22 결정](https://github.com/kt-techup-back1/my-cheongyak/issues/184#issuecomment-7941624938), [07 명세 3절](07_MVP_구현명세_및_인수기준.md#3-이관-판단표와-postgresql-인수-조건-184)). 프로필 revision은 선호 단독 교체의 버전으로 쓰지 않습니다.

요청 해시는 검증된 `consent`, `overwriteExisting`, `revision`을 필드 순서를 고정해 계산합니다. 생략과 null은 같고 0은 별도 값입니다. 성공한 키의 재시도는 새 revision 검사나 이관을 실행하지 않습니다. 완료 기록이 없거나 롤백됐으면 최초 요청 검사를 적용합니다. HTTP 결과는 [OpenAPI](openapi.yaml)의 `importGuestDraft`가 기준입니다.

- **미입력과 0·false** · Boolean 답변은 true·false·NULL(미입력)입니다. '잘 모르겠어요' 선택지는 없으므로(2026-12-15 추가 결정, [서비스 기획서 "프로필 질문 정책"](01_서비스기획서.md#프로필-질문-정책-2026-12-15-추가-결정)) NULL은 "아직 답하지 않음" 하나의 뜻이고, 0·false는 실제 답입니다. 자격 분석은 NULL을 미입력(`NOT_ANSWERED`)으로 다뤄 답할 질문을 안내합니다. 비회원 v1 형식으로 저장한 null도 #386부터 미입력으로 분석합니다([청약 규칙](06_청약규칙.md#판정과-입력) "미입력과 하위 호환").

**탈퇴 삭제 범위 (2026-12-15 추가 결정)**

탈퇴는 재인증한 회원의 `member` 행 삭제 한 문장으로 처리하고, 나머지는 FK가 함께 지웁니다. 서비스 코드가 테이블마다 DELETE를 쓰지 않으므로 새 회원 테이블을 추가해도 빠뜨리지 않습니다.

| 지우는 것 | 방법 |
| --- | --- |
| 프로필·배우자·세대원·당첨 이력·**보유 주택(`member_owned_home`)**·선호 3종·이관 기록 | `member_id` FK `ON DELETE CASCADE` |
| 관심 공고·알림·메일 발송 기록·수신 설정 | `member_id` CASCADE(메일 발송 기록은 `notification_id` CASCADE) |
| 세션·일회성 토큰·카카오 연결(`member_external_account`)·연결 대기 거래 | `member_id`·`link_member_id` CASCADE |
| 남기는 것 | 공고·단지·시설·경로 캐시·자금 정책 등 공공 데이터. `announcement_sync_request.requested_by`는 `SET NULL`로 요청자만 지웁니다 |

- **트랜잭션** · 재인증 확인, 카카오 연결의 회원번호 읽기, `member` 삭제를 한 트랜잭션에서 처리합니다. 커밋 뒤 카카오 연결 해제(어드민 키 + 회원번호, [카카오 REST API](https://developers.kakao.com/docs/ko/kakaologin/rest-api) "연결 해제")를 요청합니다. 외부 호출을 트랜잭션 안에 두면 카카오 장애가 탈퇴를 막기 때문입니다.
- **카카오 해제 실패** · 1회 재시도 후에도 실패하면 탈퇴는 그대로 완료하고, 개인정보 없이 실패 횟수 지표와 경고 로그만 남깁니다. 재시도용으로 회원번호를 따로 보관하지 않습니다(데이터 최소화). 결과로 카카오 쪽 연결이 남을 수 있으며, 같은 카카오 계정으로 다시 로그인하면 새 가입 흐름이 됩니다.
- **재가입** · `member.email` UQ는 삭제된 행을 남기지 않으므로 같은 이메일로 바로 다시 가입할 수 있습니다.
- **검증** · 탈퇴 통합 테스트가 회원 소유 테이블 전체에서 해당 회원 행이 0건인지, 공공 데이터가 그대로인지, 탈퇴 전 Access·Refresh가 401인지 확인합니다.

### 관심·알림

| 테이블 | 열과 제약 |
| --- | --- |
| `member_interest` | `id`, `member_id` FK, `announcement_id` FK(announcement), `status` CHECK(INTERESTED, PLANNED, APPLIED, WON, NOT_WON), `bookmarked` boolean NOT NULL 기본 false, `updated_at`. UQ(member_id, announcement_id). 부분 INDEX(announcement_id) WHERE bookmarked — 정정·취소 알림 대상 조회용 |
| `notification_setting` | (`member_id`, `type`, `channel`) 복합 PK, `type` CHECK(`NotificationType` 6종), `channel` CHECK(IN_APP, EMAIL), `enabled` NOT NULL. 서비스가 정한 기본값은 없습니다(2026-12-15 추가 결정). 가입(일반·카카오)과 같은 트랜잭션에서 사용자가 고른 채널별 수신 여부로 6종 × 2채널 = 12행을 만듭니다. 행이 빠진 회원은 정합성 오류이므로 그 채널로 보내지 않고, 가입 통합 테스트가 12행 생성을 확인합니다 |
| `notification` | `id`, `member_id` FK, `announcement_id` FK, `type` CHECK(6종), `event_key` text(≤ 120), `correction_incident_key` text(64자리 소문자 16진수, 정정에 필수), `schedule_changed` boolean 기본 false, `in_app_visible` boolean 기본 true(생성 시 확정), **`change_categories`** text[] NULL(정정 알림에서 변경 전후 비교가 확인된 영역 `SCHEDULE`/`PRICE`/`SUPPLY_VOLUME`/`ELIGIBILITY`/`OTHER`, 추정 금지), **`change_summary`** text(≤ 300) NULL, `created_at`, `read_at` NULL. 정정은 부분 UQ(member_id, correction_incident_key), 그 외는 부분 UQ(member_id, announcement_id, type, event_key). 부분 INDEX(member_id, created_at DESC, id DESC) WHERE in_app_visible |
| `notification_email_delivery` | `notification_id` FK UQ, 상태 `PENDING/SENDING/SENT/FAILED/CANCELED/ACCEPTANCE_UNKNOWN`, 시도 횟수와 최초·최종 시도 및 재시도 예정 시각. SENDING에서만 `lease_token`·`lease_until` 유지. `payload_fingerprint`와 요청 시작·수락 불명 표시로 같은 키와 페이로드의 재처리를 확인합니다. SENT는 `provider_message_id`와 `sent_at`을 남깁니다. 주소와 본문 원문은 큐에 저장하지 않습니다 |
| `correction_incident_outbox` | 확정 근거의 `incident_key` UQ(64자리 소문자 16진수)와 공고 ID·revision, 근거 기관·근거 식별값(`evidence_authority`, `evidence_reference`, 공백 거부), `lineage_linked`, `schedule_changed`, 변경 분류·요약. `PENDING/PROCESSING/PROCESSED/CONFLICT`, `revision_seq`, 임대 토큰·만료 시각. 확정 정보 보강은 사건 버전을 올려 다시 처리하고, 대상 충돌은 격리합니다. 알림 쓰기와 완료에 버전과 임대를 함께 검증합니다 |

정정 알림 타입은 `CORRECTED`입니다. 계보 연결에는 `superseded:{최신 공고 ID}`, 동일 공고 개정에는 `revision:{공고 revision}`을 이벤트 키로 저장합니다. 계보 키의 공고 ID는 알림의 `announcement_id`와 같아야 합니다. 중복 방지에는 확정된 정정 근거의 기관과 사건 식별자를 바탕으로 생성한 `correction_incident_key`를 사용합니다. 같은 공고·revision, 내용 지문 또는 처리 이력만으로 사건을 합치지 않습니다. 같은 사건이라는 근거가 부족하면 확인할 때까지 알림 행과 메일 발송 예약을 보류합니다.

같은 사건의 두 경로는 하나의 사건 키와 확정된 대상 공고를 사용합니다. 최초 삽입만 반환된 알림 ID로 발송을 예약할 수 있으며, 같은 사건의 계보 연결을 뒤에 확인하면 기존 개정 키를 계보 키로 바꾸고 알림 ID와 발송·읽음 상태를 유지합니다. 같은 사건 키로 서로 다른 대상 공고가 제시되면 재확인까지 새 알림과 발송 예약을 보류합니다. 최초 삽입과 발송 예약은 하나의 트랜잭션을 사용하고 메일은 커밋한 뒤 처리합니다. 취소 알림은 `canceled`, 마감 임박 알림은 `deadline:{마감일}:D3` 또는 `:D1`(2026-12-17 결정, 같은 공고·마감일의 접수 일정은 한 건), 접수 시작·당첨 발표 알림은 일정 ID와 종류로 만듭니다(2026-12-17 결정: `schedule:{일정ID}:START`·`schedule:{일정ID}:WINNER`, 같은 날 같은 종류의 여러 일정은 가장 작은 일정 ID 하나). 기존 부분 UQ로 중복을 막으므로 마이그레이션은 필요하지 않습니다.

### 공고 확장·지도·시설·자금·수집

| 대상 | 변경과 제약 |
| --- | --- |
| `announcement` (ALTER) | `housing_type` text NOT NULL 기본 'UNKNOWN', CHECK(`HousingType` 8종). `recruitment_type` text NOT NULL 기본 'MAIN' CHECK(MAIN, REMAINING, UNKNOWN), `remaining_supply_kind` text NULL CHECK(POST_UNRANKED, OPTIONAL_SUPPLY, ILLEGAL_RESUPPLY, UNKNOWN) + CHECK(`(recruitment_type = 'REMAINING') = (remaining_supply_kind IS NOT NULL)`) — 잔여세대 수집(2026-12-15 결정 D2). `before_source_notice_no` text NULL(정정 직전 원천 공고번호, 예: 마이홈 `beforePblancId`), `superseded_by_announcement_id` bigint NULL(이 공고를 대체한 정정공고 ID), `lh_pan_id` text NULL(LH 공고번호 `PAN_ID`, 청약홈·마이홈·LH 3원천 교차 매칭 및 중복 제거 키 — **V3 승인 확정**). **제약**: `UQ(region, id)`, 복합 FK `(region, superseded_by_announcement_id) REFERENCES announcement(region, id)`(서울·경기 분리 공고 간 교차 연결 차단), `CHECK (superseded_by_announcement_id IS NULL OR superseded_by_announcement_id <> id)`(자기 참조 차단), `CHECK (lh_pan_id IS NULL OR lh_pan_id ~ '[^[:space:]]')`. **인덱스**: 부분 `INDEX(region, notice_date DESC NULLS LAST, id DESC) WHERE superseded_by_announcement_id IS NULL`(최신 공개 목록 조회), 부분 `INDEX(superseded_by_announcement_id) WHERE superseded_by_announcement_id IS NOT NULL`(계보 역추적), 부분 `INDEX(lh_pan_id, region) WHERE lh_pan_id IS NOT NULL`(3원천 중복 방지 및 기존 ID 보존 통합). 이미 적용된 V1·V2는 수정하지 않으며 V3에서 ALTER로만 추가합니다. 동시 쓰기 순환 차단 잠금(`pg_advisory_xact_lock`)·3원천 통합·증분 재검증은 [07 §4·§5](07_MVP_구현명세_및_인수기준.md#4-운영-전-설계-검증과-경계)를 따릅니다 |
| `notice_complex` (ALTER) | `latitude` numeric(9,6) CHECK −90~90, `longitude` numeric(9,6) CHECK −180~180, `coordinate_source` text NULL, `coordinate_verified_at` NULL. CHECK(위도·경도는 함께 null이거나 함께 값). 좌표가 없으면 지도 핀에서 제외합니다. 이전 검증 시각보다 오래된 좌표와 미검증 입력은 기존 검증 값을 바꾸지 않고, 좌표 생략은 기존 좌표를 보존합니다. 주소가 바뀌었는데 같은 입력에 더 최신 검증 좌표가 없으면 이전 주소의 좌표를 지웁니다(2026-12-17 결정). 청약홈 공고의 좌표는 수집 저장이 끝난 뒤 별도 단계가 주소 원문을 카카오 로컬 검색으로 변환해 채우고 `coordinate_source`에 `KAKAO_LOCAL`을 남깁니다(#256). 위치를 하나로 정하지 못하면 좌표는 null로 두고 `coordinate_source`와 `coordinate_verified_at`(확인 시각)만 기록해, 주소가 바뀌거나 재시도 기간(기본 30일)이 지날 때까지 다시 조회하지 않습니다. 좌표의 검증 여부는 위도·경도·출처·확인 시각으로 판단합니다. 공개 조회에는 확인된 단지(`VERIFIED`)와 카카오 주소 검증을 마친 자동 묶음 단지(`NOTICE_GROUP` + `KAKAO_LOCAL`)의 검증 좌표를 제공합니다 |
| `facility` | `id`, `source` text, `source_key` text, `category` CHECK(10종), `name` text, `latitude`, `longitude`(NOT NULL·범위 CHECK), `fetched_at`. UQ(source, source_key). INDEX(category, latitude, longitude) |
| `walking_route_cache` | (`complex_id`, `facility_id`) 복합 PK·FK, `distance_meters` ≥ 0, `duration_seconds` ≥ 0, `provider` text, `fetched_at`, `expires_at`, 조회한 출발·도착 좌표 `origin_latitude`·`origin_longitude`·`destination_latitude`·`destination_longitude`(V6, 좌표가 바뀌면 다시 조회). 2026-12-22 결정에 따라 **비상업·비공개 프로젝트 단계(로컬·개발·시연용 운영 배포 포함, 대국민 실서비스 제외)**에서는 TTL 만료 기반 DB 캐시로 사용합니다(`my-cheongyak.walking.cache-enabled` 설정 제어). 대국민 실서비스 공개 전환 전에는 제공자 약관 허용 여부를 재확인하거나 캐시 쓰기를 비활성화합니다. 공급자 변경 시 기존 `provider` 행을 무효화합니다 |
| `finance_policy` | `id`, `policy_key` text UQ, `loan_ratio_percent` numeric(5,2) 0~100, `policy_limit_won` ≥ 0 NULL, `annual_interest_percent` numeric(5,2) ≥ 0 NULL, `as_of` date, `official_url` text. 공식 출처로 검토한 값만 넣으며 초기 데이터는 비어 있을 수 있습니다(값이 없으면 계산 결과를 NEEDS_REVIEW로 반환) |
| `housing_model_payment_schedule` | `id`, `announcement_id` FK, `housing_model_id` FK, `announcement_revision` bigint ≥ 1(**최신 리비전 일치 검증용**), `installment_order` smallint 1~20(계약금 분납·중도금 다회차·잔금 순서), `stage` CHECK(CONTRACT, INTERIM, BALANCE), `label` text(≤ 60) NULL, `ratio_percent` numeric(5,2) 0~100 NULL, `amount_won` bigint ≥ 0 NULL, `amount_status` CHECK(CONFIRMED, ASSUMED, UNKNOWN), `due_date` date NULL, `due_condition_text` text(≤ 80) NULL(예: `입주지정기간`), `due_date_status` CHECK(CONFIRMED, ASSUMED, UNKNOWN), `data_origin` CHECK(API_CONFIRMED, MANUAL_CURATED, ATTACHMENT_PARSED — **사용자 가정 저장 금지**), `evidence_url` text NULL. **제약**: `UQ(announcement_id, housing_model_id, installment_order)`, 복합 FK(`announcement_id`, `housing_model_id`) → `housing_model(announcement_id, id)`(타 공고·타 주택형 혼용 차단), `CHECK(amount_status <> 'CONFIRMED' OR amount_won IS NOT NULL)`, `CHECK(due_date_status <> 'CONFIRMED' OR due_date IS NOT NULL OR due_condition_text IS NOT NULL)`. **리비전·이력 정책(별도 이력 테이블 미생성)**: ① 정정공고 계보(`superseded_by_announcement_id`)로 새 공고가 생성된 경우 구·신 공고의 `housing_model_id`가 분리되어 정정 전후 납부 조건을 그대로 비교합니다 ② 동일 공고 인플레이스 개정(`announcement.revision` 증가) 시 `estimateFinances`는 **`schedule.announcement_revision = announcement.revision`인 행만 공식 확정으로 반환**하고 구 리비전 행이 남아 있으면 `UNKNOWN` + 정정 재확인 안내를 반환합니다(재검수/재파싱 완료 시 새 `announcement_revision`으로 원자 교체) ③ `ATTACHMENT_PARSED`는 `#203`의 `verification_status='VERIFIED'` 통과 건만 적재합니다 ④ 일부 회차만 확보된 불완전 일정은 합계 검산(`paymentScheduleMatchesPrice`)을 `null`로 유지합니다 |
| `announcement_sync_request` | `id`, `source` CHECK(APPLYHOME, MYHOME, LH, LH_PRESUBSCRIPTION — V8에서 LH 2종 추가), `requested_by` FK NULL(`ON DELETE SET NULL`), `status` CHECK(QUEUED, RUNNING, COMPLETED, FAILED), `requested_at`, `started_at` NULL, `finished_at` NULL, `execution_token` UUID, `import_batch_id` FK NULL(기존 이력만 보존). 부분 UQ(원천, 단 `MYHOME`은 `LH`로 취급) WHERE status IN ('QUEUED','RUNNING')로 같은 원천의 동시 실행을 막습니다(위반 시 `409`). 마이홈 주 수집이 보류된 동안 `MYHOME`은 `LH`와 같은 LH 일반 수집을 실행하므로 두 원천은 진행 중 1건 자리를 함께 씁니다(#258). 마이홈 주 수집을 연결할 때 이 제한을 다시 정합니다 |
| `announcement_sync_stage` | `(sync_request_id, stage)` PK. 시작 때 확정된 수집 단계와 쓰기 실행권을 저장합니다. `stage` CHECK(APPLYHOME_MAIN, APPLYHOME_REMAINING, APPLYHOME_OPTIONAL, MYHOME_MAIN, LH_NEW, LH_DETAIL, LH_SUPPLY, LH_PRESUBSCRIPTION — 마지막 값은 V8에서 추가) |
| `announcement_import_batch` (ALTER) | `sync_request_id`·`sync_stage`가 함께 존재하거나 함께 NULL입니다. 수동 배치는 실행 단계에 복합 FK로 연결하며 같은 요청·단계의 배치는 1개입니다. 정기 배치는 귀속이 NULL입니다 |


**설계 가정과 한계**

- **PostGIS 미사용** · Compose·Testcontainers 이미지가 `postgres:17.12-alpine`이라 V3에서 `geography`·GiST를 쓸 수 없습니다. 좌표는 numeric 열로 저장하고, 주변 시설은 위·경도 범위(bounding box)로 후보를 좁힌 뒤 하버사인 식으로 직선거리를 계산합니다(기본 방식, 2026-12-15 추가 결정). 여유가 있을 때만 실제 시설 데이터 규모에서 핵심 쿼리 시간을 측정하고, 운영 DB(Supabase)·Compose·Testcontainers 이미지의 PostGIS 호환성을 확인해 도입을 검토합니다. 도입하려면 측정 결과와 대안을 담은 ADR을 남기고 승인을 받으며, 그 전에는 이미지·인프라를 바꾸지 않습니다.
- **마이홈·LH·청약홈 3원천 통합** · 마이홈(249행)·LH 3종·청약홈(300행)을 2026-12-15 실호출로 교차 검증했습니다. 전국 전세임대 4건이 서울·경기를 동시에 포함해 `(MYHOME, pblancId, region)`으로 분리 저장하고, 마이홈 22건 중 21건의 `url`에서 추출한 `lh_pan_id`로 LH 3종 상세·공급을 보강(위치 텍스트 78.4% 확보 — 도로명 5.2%·동+건물명 66.0%·동 단위 7.2%, 공식 `houseSn` 복구 0%, 세대수 76.2% 복구)합니다. 마이홈에 없는 LH 주거 54건 중 15건은 청약홈 APT와 중복이므로 청약홈 행에 `lh_pan_id`로 연결하고, 실제 순신규 39건만 `(LH, panId, region)`으로 적재합니다([07 §4·§5](07_MVP_구현명세_및_인수기준.md#4-운영-전-설계-검증과-경계)). 원본 이력 보존·최신본만 노출·서울/경기 정정 일관성을 위해 `before_source_notice_no`, `superseded_by_announcement_id`(복합 FK·자기 참조 차단 CHECK 포함), `lh_pan_id`를 **V3 스키마(#178)에 포함**합니다(V1·V2 불변).

### 후순위 설계: 첨부문서 분석 및 저장소 메타데이터 (#203 · V3 미포함, 마이그레이션 번호는 착수 시 확정)

원본 파일 바이너리는 PostgreSQL에 직접 저장하지 않고 환경별 파일 저장소(로컬 Docker Named Volume / 운영 Cloudflare R2 Standard / 테스트 임시 디렉터리)에 저장하며, PostgreSQL에는 메타데이터·추출 결과·용량 예약 원장만 둡니다. 아래 4개 테이블은 핵심 MVP V3에 포함하지 않고 `#203` 착수 시 그때의 다음 번호 마이그레이션(V4는 #246이 사용)으로 추가합니다.

| 테이블 (후순위) | 열과 제약 |
| --- | --- |
| `attachment_blob` | `id`, `sha256` bytea(32) **UQ**(동일 바이너리 중복 저장 차단), `storage_provider` CHECK(`LOCAL_VOLUME`, `CLOUDFLARE_R2`, `TEST_TEMP`), `storage_key` text **UQ**(예: `blobs/ab/cd/<sha256>`), `magic_type` CHECK(`HWPX`, `XLSX`, `PDF_TEXT`, `PDF_IMAGE`, `HWP5`, `UNKNOWN`), `byte_size` bigint CHECK(`> 0`), `upload_status` CHECK(`PENDING`, `STORED`, `FAILED`, `DELETED`), **`reservation_expires_at` timestamptz NULL**(업로드 용량 예약 만료 시각, 기본 `now() + 10분`, `STORED`/`FAILED` 전이 시 NULL), `created_at`, `deleted_at` NULL. 부분 INDEX(`upload_status`, `reservation_expires_at`) WHERE `upload_status = 'PENDING'`(만료 예약·강제 종료 복구용), 부분 INDEX(`upload_status`, `created_at`) WHERE `upload_status IN ('FAILED','DELETED')`(고아 파일 정리 스위프용) |
| `announcement_attachment` | `id`, `announcement_id` FK(`announcement`), `blob_id` FK(`attachment_blob`) NULL(다운로드 전/용량 제한 시 NULL 허용), `source_url` text NOT NULL, `source_agency` text NOT NULL, `original_filename` text NOT NULL, `attachment_role` CHECK(`NOTICE_PRIMARY`, `SUPPLY_LIST`, `CORRECTION_NOTICE`, `SUPPLEMENT`), `is_preferred_format` boolean NOT NULL(동일 내용 HWPX·PDF 중 **HWPX만 저장·분석**, 보완 정보가 있는 파일만 별도 처리), `download_status` CHECK(`DISCOVERED`, `STORED`, `SKIPPED_DUPLICATE_FORMAT`, `SKIPPED_UNSUPPORTED_FORMAT`, `SKIPPED_QUOTA_LIMIT`, `FAILED`), `fetched_at` NULL. `UQ(announcement_id, source_url)`. 동일 `blob_id`를 여러 공고(최초·정정·다중 지역)가 1:N 공유하며 최초·정정 원본 이력을 보존 |
| `attachment_parse_result` | `id`, `announcement_attachment_id` FK, `blob_id` FK, `parser_version` text NOT NULL, `extracted_json` jsonb NOT NULL, `evidence_locations` jsonb NOT NULL(페이지·표·시트·행·열·원문 발췌), `verification_status` CHECK(`EXTRACTED_UNVERIFIED`, `VERIFIED`, `NEEDS_REVIEW`, `FAILED`), `reviewed_by` FK(`member`) NULL(`ON DELETE SET NULL`), `reviewed_at` NULL, `parsed_at`. `UQ(announcement_attachment_id, parser_version)` — 파서 버전 변경 시 재분석 이력 분리. `VERIFIED` 전 추출값은 청약 자동 판정 사용 금지 |
| `storage_quota_ledger` | `provider` text PK(`CLOUDFLARE_R2`, `LOCAL_VOLUME`), `used_bytes` bigint CHECK(`>= 0`), `reserved_bytes` bigint CHECK(`>= 0`), `warning_bytes` bigint NOT NULL(기본 8 GiB, 설정 가능), `hard_limit_bytes` bigint NOT NULL(기본 9.5 GiB, 설정 가능), `period_ym` char(7) NOT NULL, `monthly_class_a_ops` bigint CHECK(`>= 0`), `monthly_class_b_ops` bigint CHECK(`>= 0`), `updated_at`. 업로드 전 조건부 원자 예약(`UPDATE ... SET reserved_bytes = reserved_bytes + :size WHERE provider = :p AND used_bytes + reserved_bytes + :size <= hard_limit_bytes`)으로 동시 업로드 용량 우회를 차단하고, 실패·프로세스 강제 종료·만료 예약(`reservation_expires_at < now()`)·고아 파일은 5분 주기 복구 배치와 일 1회 원장 대사로 회수·보정([아키텍처 3절](05_시스템아키텍처_기술스택.md#3-핵심-처리-흐름)) |
- **시설·경로 제공자** · 도보 경로 기본 공급자는 카카오(`KAKAO_WALK`, 일 무료 1,000건)로 확정했습니다. 2026-12-22 2차 멘토링 피드백 반영으로, 대국민 실서비스가 아닌 프로젝트 개발·시연·평가용 운영 환경에서는 `walking_route_cache`를 TTL 기반 DB 캐시로 활성화(`my-cheongyak.walking.cache-enabled`)하고 실서비스 공개 전환 시 약관 재확인 또는 비활성화를 적용합니다. `facility` 테이블은 카카오 로컬 45건 상한과 버스정류장 미제공 한계 때문에 기존대로 라이선스를 확인한 공공 파일 데이터만 적재합니다.
- **카카오 계정 연결** · 2026-12-15 추가 결정으로 연결 완료 API(`POST /auth/kakao/link`, `completeKakaoLink`)를 추가하고, 같은 날 공통 신청 안내(`getApplicationGuide`)를 화면 정적 콘텐츠로 옮겨 제거해 OpenAPI는 42개가 됐고, 2026-12-17 관리자 취소 확정 API를 추가해 43개가 됐습니다. 현재는 #419의 지역별 공고 수까지 44개입니다. 거래 테이블의 `LINK_PENDING`·`link_member_id`가 이 경로의 상태를 담습니다.
- **법적 보존 의무** · 현재 결제·계약·거래 기능이 없어 전자상거래 거래기록 보존 대상이 아니라고 봅니다. 개인정보 보호법 제21조는 목적을 다한 개인정보의 지체 없는 파기가 원칙이고, 다른 법령의 보존 의무가 있을 때만 분리 보관합니다. 2026-12-24에 국가법령정보센터 원문으로 다시 확인했으며, **세션 행(`member_session`)의 로그인·재발급·폐기 시각은 보존 대상인지 판단이 갈립니다.** 통신비밀보호법 제2조 제11호 마목은 인터넷 로그기록자료를 통신사실확인자료로 정하고 [시행령 제41조](https://www.law.go.kr/법령/통신비밀보호법시행령/제41조) 제2항은 전기통신사업자에게 3개월 이상 보관하게 합니다. 전기통신사업법 제2조 제8호의 전기통신사업자에는 신고가 면제된 경우도 포함되고, [시행령 제30조](https://www.law.go.kr/법령/전기통신사업법시행령/제30조)는 인터넷을 이용하는 자본금 1억 원 이하 부가통신사업자의 신고를 면제합니다. 반면 비상업 교육 프로젝트가 "사업"인지, 인증용 세션 행이 "로그기록자료"인지 정한 공식 해석은 찾지 못했습니다. DB에는 IP·접속 기기 정보를 저장하지 않습니다. 개인정보의 안전성 확보조치 기준 제8조의 접속기록은 정보주체를 제외한 접속자의 기록이라 회원 본인의 세션과 구별합니다. 탈퇴(#182)는 위 삭제 범위대로 세션까지 지우고(2026-12-24 결정), 적용 여부 확인과 필요 시 분리 보관 설계는 #352에서 합니다. 탈퇴 API를 demo·운영에 공개하기 전에 확인을 끝냅니다. 법률 자문을 거친 결론이 아닙니다.

### 영속성 계층 제공 범위

확정된 API에 실제로 필요한 쿼리만 만들고, 쓰일지 불분명한 범용 쿼리는 만들지 않습니다. 각 Repository 메서드의 이름·입력·반환·조회 의미는 해당 Repository JavaDoc을 기준으로 합니다. 다른 도메인은 Repository를 직접 쓰지 않고 소유 도메인의 `application` 공개 메서드를 사용합니다.

| 구분 | 스켈레톤 단계에서 동작까지 검증하는 것 |
| --- | --- |
| 저장·조회 | 회원 이메일·외부 계정 조회, 세션 조건부 교체·폐기, 일회성 토큰 교체·사용, 카카오 거래 1회 소비·연결 완료 1회 소비, 가입 시 수신 설정 12행 생성, 탈퇴 일괄 삭제, 프로필 조회·revision 조건부 저장, 선호 교체, 관심 저장·목록, 알림 목록·읽음, 수신 설정 교체, 이관 완료 기록, 수집 요청 중복 방지 |
| 제약 | 각 UQ·FK·CHECK가 실제로 잘못된 행을 거부하는지 실제 PostgreSQL에서 확인 |
| 동시성 | 세션 교체 1회 보장, 일회성 토큰·카카오 거래·연결 완료 1회 사용, 프로필 revision 충돌, 같은 원천 수집 동시 요청 |
| 성능 | 알림 목록·관심 목록·주변 시설 후보 쿼리의 `EXPLAIN`으로 인덱스 사용 확인 |
