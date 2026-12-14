# ERD · 스키마 정의서

[첫 통합 요구사항](04_MVP_기능정의서.md) · [첫 통합 OpenAPI](openapi-first-integration.yaml) · [전체 MVP 초안](openapi.yaml) · [자격 규칙](06_청약규칙.md)

**이 문서의 역할** · 첫 통합에서 DB에 무엇을 어떤 제약으로 저장하는지 정하는 기준 문서입니다. 공고 수집·조회와 비회원 임시 입력을 구현하는 사람이 읽습니다. 1~4절이 첫 통합 범위이고, 5절은 후속 기능의 모델 초안입니다.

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
| ANNOUNCEMENT | `id` PK, `source`, `house_manage_no`, `notice_no`, `title`, `region`, `source_status`, `revision`, `notice_fingerprint`, `updated_at`, `last_seen_at`, `missing_fields`, `housing_classification`(`PRIVATE` / `NATIONAL` / `UNKNOWN`, 기본값 `UNKNOWN`). UQ(source, house_manage_no, notice_no) | `notice_date`, `official_url`, `source_address`(공고 원천의 공급주소), `cancellation_evidence` JSONB, `housing_area_codes`, `speculative_overheated`, `adjustment_area`, `large_scale_site`, `metro_private_public_site` |
| NOTICE_COMPLEX | `id` PK, `announcement_id` FK, `complex_key`, `association_status`(NOTICE_GROUP 또는 VERIFIED). UQ(announcement_id, complex_key), UQ(announcement_id, id) | `name`, `address`. 좌표는 후속 시설 설계에서 추가 |
| HOUSING_MODEL | `id` PK, `announcement_id` FK, `model_key`, `model_no`, `source_supply_counts` JSONB. UQ(announcement_id, model_key), UQ(announcement_id, id) | `notice_complex_id`와 복합 FK(announcement_id, notice_complex_id), `name`, `exclusive_area_m2` NUMERIC > 0, `top_price_won` BIGINT ≥ 0, `special_household_total` INTEGER ≥ 0(원천 총계) |
| ANNOUNCEMENT_SUPPLY |  `id` PK, `announcement_id` FK, `type`. UQ(announcement_id, type), UQ(announcement_id, id) | 없음. type은 첫 OpenAPI의 SupplyType |
| HOUSING_MODEL_SUPPLY | `announcement_id`, `housing_model_id`, `supply_id`, `status`. PK(housing_model_id, supply_id), 복합 FK(announcement_id, housing_model_id) 및 FK(announcement_id, supply_id) | `household_count` INTEGER ≥ 0. CONFIRMED는 값 필수, SOURCE_EMPTY·UNVERIFIED_MAPPING은 null |
| ANNOUNCEMENT_SCHEDULE | `id` PK, `announcement_id` FK, `event_key`, `type`, `starts_on` DATE. UQ(announcement_id, event_key) | `supply_id`, `area`, `ends_on` DATE. 종료일은 시작일 이상. 공급 방식이 없는 공고 전체 일정은 supply_id null |
| ANNOUNCEMENT_IMPORT_BATCH | `id` PK, `source`, `scope_key`, `query_scope` JSONB, `observed_at`, `outcome`(COMPLETE/PARTIAL/FAILED), `received_row_count`, `distinct_source_key_count`, `page_evidence` JSONB | `expected_row_count`, `count_basis`. 기대 건수와 페이지 근거가 확인된 COMPLETE만 누락 판정에 사용 |
| GUEST_DRAFT | `id` PK, `token_hash` UQ, `answers` JSONB, `created_at`, `expires_at`. 최초 저장부터 7일 | JSON 객체에 `birthDate`, `residence`, 선택적 `subscriptionAccount` 및 조건부 확장용 `firstTimeBuyer`를 허용 계약에 따라 저장합니다. 키 생략은 미입력, JSON null은 미확인입니다. |

- **일정 소속** · 일정은 `(announcement_id, supply_id)`로 같은 공고의 공급 방식만 참조합니다. `supply_id`가 null인 일정은 별도 `announcement_id` FK로 공고를 참조합니다.
- **주택형·단지 연결** · 청약홈 주택형은 `(source, HOUSE_MANAGE_NO, PBLANC_NO)`로 부모 공고에 연결하고 `MODEL_NO` 원문을 `model_key`로 사용합니다. 부모 미연결이나 같은 키의 충돌은 수집 오류로 격리합니다. 청약홈 APT는 공고·주택관리번호·원천 공급주소(`HSSPLY_ADRES`)가 있고 다단지·소속 충돌 징후가 없으면 그 공고 안에서 관리번호를 `complex_key`로 NOTICE_GROUP을 자동 생성합니다. 원천 단지 식별자나 공식 단일 단지 근거가 확인되면 VERIFIED로 표시합니다. 다단지·주소 충돌 등으로 소속이 불명확하면 공고 아래 주택형·수량을 유지하고 `notice_complex_id`는 null로 둡니다. `HSSPLY_ADRES` 원문은 단지 연결과 별개로 `source_address`에 보존하며, 단지 확정·분리 후에도 기존 주택형 ID를 유지합니다. 공고 간 단지 병합 또는 도보 출발점 확정에 이 키를 사용하지 않습니다. 후속 원천의 모델 키는 원천별 고유 범위를 확인해 정의합니다.
- **면적** · 청약홈 `HOUSE_TY`의 전용면적 숫자와 유형 접미사를 해석하되, 공식 공급표와 대조한 형식에만 적용합니다. 예를 들어 문래 `084.9409A`의 전용면적은 84.9409㎡이고 `SUPLY_AR`는 공급면적 109.7007㎡입니다. 미검증 형식은 전용면적을 null로 둡니다. [해링턴 플레이스 문래 모집공고](https://www.xn--hj2b8hr9b52bo7rgihfns6hhx0a.com/assets/pdf/%EC%9E%85%EC%A3%BC%EC%9E%90%EB%AA%A8%EC%A7%91%EA%B3%B5%EA%B3%A0_%EC%B6%95%EC%95%BD.pdf#page=1)
- **일정 키** · 일정 `event_key`는 공급 방식 또는 공고 전체 구분과 원천 일정 슬롯에서 정합니다. 한 슬롯에서 날짜가 정정되면 같은 일정 ID를 유지합니다. 슬롯 구분이 불명확하거나 여러 공급 방식이 원천에서 구분되지 않으면 원문을 대조합니다.
- **버전과 지문** · 조회·분석에 의미 있는 변경으로 `revision`과 `updated_at`을 갱신합니다. `notice_fingerprint`는 규칙 입력에 영향을 주는 원문·원천 데이터의 정규화된 내용 지문이며 수집 시각과 상태 점검 값은 제외합니다. 검증한 지문과 다르면 공고별 규칙을 보류합니다. 동일 데이터 수집은 `last_seen_at`만 갱신합니다.
- **지역·규제·누락** · `housing_area_codes`는 검증된 주택건설지역 코드 집합입니다. 집합이 확인되지 않으면 null입니다. 규제·택지 원천값은 첫 통합에선 문자열로 보존합니다. 원문과 대조된 뒤에만 판정에 사용합니다. `missing_fields`는 상세 응답 경로와 사유의 JSONB 배열이며 누락이 확인되지 않으면 빈 배열입니다.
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

## 4. 조회·수집 경계

- 목록은 공고 단위로 지역 조건 적용 후 `notice_date DESC NULLS LAST, id DESC`로 정렬합니다. 첫 계약은 0부터 시작하는 페이지와 크기 상한 50을 사용합니다. 목록의 정렬 후 상세 자식 데이터를 효율적으로 가져올 방식을 실제 쿼리로 확인합니다.
- 전체 목록에는 (notice_date DESC NULLS LAST, id DESC), 지역별 목록에는 (region, notice_date DESC NULLS LAST, id DESC)를 후보로 두고 `EXPLAIN`으로 비교합니다. UQ가 FK 선두 인덱스를 이미 제공하는 경우 중복 인덱스를 만들 필요가 없습니다. 만료 정리에는 `guest_draft(expires_at)`를 사용합니다.
- 첫 통합은 스케줄로 수집하며 같은 원천의 실행이 겹치지 않게 합니다. 수동 수집 API는 후속 MVP 초안입니다. 외부 통신·검증을 마친 뒤 공고 단위 트랜잭션으로 저장합니다. UQ로 중복을 막고, 실패·누락 응답만으로 기존 행을 삭제하지 않습니다. [PostgreSQL 제약](https://www.postgresql.org/docs/current/ddl-constraints.html)
- `source_status`는 ACTIVE, MISSING_UNCONFIRMED, CANCELED_CONFIRMED입니다. 같은 조회 범위의 전체 페이지를 성공적으로 확인한 뒤 빠진 기존 항목만 MISSING_UNCONFIRMED로 둡니다. 부분 실패·검색 범위 변경·수집 장애는 상태를 바꾸지 않습니다. 미확인 건은 같은 원천 키로 정상 재수신되면 ACTIVE로 복귀합니다. 상태가 바뀌면 `revision`과 `updated_at`을 갱신하고, 본문이 같으면 `notice_fingerprint`를 유지합니다. 출처 미확인 상태는 마지막 확인 정보·시각과 공식 링크를 상세에 보존하고 분석과 후보 집계를 보류합니다. 배치 기록의 `scope_key`는 동일한 원천·엔드포인트·필터·정렬을 정규화한 값입니다. `query_scope`에는 실행 당시의 절대 날짜 범위와 필터 값을 저장합니다.
- **완전 수집과 누락 판정** · 청약홈 필터 조회는 `matchCount`로 기대 건수를 확인합니다. 필터 없는 `totalCount`와 필터 적용 결과를 직접 비교하지 않습니다. 기대 건수가 확인되고 필요한 페이지 전체가 성공하며 건수·고유 원천 키가 일치하고 페이지 간 중복·범위 이탈·건수 변동이 없을 때 COMPLETE로 기록합니다. 확인이 부족하거나 저장이 끝나지 않은 실행은 누락 판정에 쓰지 않습니다. 기존 공고가 실제 조회 날짜 창과 필터에 속하는지 확인한 뒤에만 누락 상태로 전환합니다. 날짜 창 밖이거나 범위 포함 여부를 입증할 수 없는 공고는 기존 상태를 보존합니다.
- `last_seen_at`은 해당 공고를 성공적으로 수신한 마지막 시각입니다. 동일 내용과 동일 상태를 재수집하면 이 값만 갱신합니다. 공식 취소는 기본 목록에서 제외하고 상세에 남깁니다. 첫 통합에서는 리뷰된 공식 증거를 수집 내부 입력으로 받습니다. 원천 공고 키, 공식 URL, 게시일, 확인 시각과 취소 범위를 기록합니다. 정확히 일치하는 공고 전체 취소만 `CANCELED_CONFIRMED`로 전환하고 취소 링크를 상세에 노출합니다. 특정 공급만 취소됐거나 대상 식별이 불명확하면 공고 전체 상태를 유지합니다. 누락·부분 실패·수집 장애는 취소 근거가 될 수 없습니다. 취소 확정 건은 단순 재등장만으로 복귀시키지 않으며 공식 상태를 다시 확인합니다. 개발·테스트는 검토한 근거 입력을 격리 DB에 재현합니다.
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

## 5. 후속 도메인 데이터 설계

마이홈 등 후속 원천은 공고 식별자와 지역별 공급 행 식별을 구분합니다. 같은 공고 ID와 주택 번호를 가진 지역별 행은 근거 확인 전에 병합하지 않습니다. 마이홈의 `beforePblancId`로 확인한 정정 계보는 이력으로 유지하고, 목록에는 확인된 최신 공개본을 하나만 표시합니다. 링크가 불확실한 행은 임의 병합하지 않습니다. 목록은 공고 단위로, 상세는 확인된 공급 지역 단위로 조립합니다.

아래는 후속 통합 기능의 모델 초안입니다. 첫 통합의 마이그레이션 범위는 2절입니다.

| 기능 | 모델과 제약 | 검토할 항목 |
| --- | --- | --- |
| 회원·인증 | MEMBER(정규화 이메일 UQ, 비밀번호 해시, 계정 상태, 이메일 소유 확인 시각 nullable), 외부 계정(provider, subject) UQ, 일회성 토큰(비밀번호 재설정·이메일 소유 확인, 종류별 회원당 유효 1건) 및 브라우저 세션별 Refresh 해시(현재 값, 직전 값과 교체 시각), 절대 만료와 폐기 시각·사유 | 토큰 만료·재발급 충돌 검증, 기존 계정 확인 후 카카오 연결, 현재/전체 세션 폐기 검증 |
| 프로필 | PROFILE(member_id) UQ, 버전 `revision`(0 이상, 교체·이관마다 1 증가, 조건부 갱신으로 동시 수정 거절), 원본 날짜·금액과 미입력/미확인 보존. 함께 신청하는 사람(혼자·배우자·예비 배우자)과 배우자 개인 항목(생년월일·거주지·계속 거주 시작일·세대주·소득세 납부·청약통장)은 배우자 명의 분석용으로 구분해 보관하고, 혼자이면 저장하지 않습니다. 세대원 관계는 직계존속·배우자의 직계존속·직계비속·기타로 구분합니다 | 어떤 공급 조건이 개인별 이력을 요구하는지, 배우자 명의 분석의 세부 조건 검증 범위 |
| 임시 입력 이관 | 이관 완료 기록은 회원 ID와 Idempotency-Key로 유일하게 식별합니다. 성공일과 요청 조건만 기록하며 임시 입력 사본은 남기지 않습니다. | 성공 후 재시도 기간과 정리 주기 |
| 선호 | PREFERENCE(member_id) UQ, 선택 지역·시설 분류. 시설 선택 중복 방지 | 희망 지역 다중 선택 범위. 도보 시간은 공통 정책 사용 |
| 관심 공고 | INTEREST(member_id, announcement_id) UQ. 즐겨찾기 여부와 사용자가 기록한 신청 상태·변경 시각을 구분합니다. 즐겨찾기 해제 시 신청 기록을 유지합니다. | 관심만 등록한 행의 정리와 검증 |
| 서비스 내 알림·이메일 | 수신 설정은 회원·종류·채널 UQ, 알림은 회원·공고·종류·이벤트 키로 중복 방지(종류 CHECK는 OpenAPI `NotificationType` 6종). 이메일은 채널별 발송 기록(상태·시도 횟수·다음 시도 시각)을 따로 두고 소유 확인된 회원에게만 만듦. 정정·취소 알림의 이벤트 키는 공고 리비전 또는 공식 취소 근거로 정함 | 마감 임박 시간과 채널별 재시도·수신 동의. 정정 시 미발송 알림은 재예약하고 기존 인앱에는 변경 표시 |
| 시설 | 원천별 시설 키 UQ. 단지·시설의 좌표는 품질과 저장 조건 확인 후 `geography(Point, 4326)`와 GiST 검토 | 시설별 출처, 실제 도보 제공 범위, 비용·보존 조건 |

`Profile`과 `GuestAnswers`의 후속 세부 항목은 검증할 정책 입력의 후보입니다. 임시 입력은 JSON 객체를 사용합니다. 회원 프로필은 확정된 질문의 타입을 기준으로 저장하며, 여러 세대원의 자격을 따로 판단해야 하는 경우에만 세대원 관계를 둡니다. `InterestStatus`, `NotificationType` 등 후속 코드값은 [OpenAPI](openapi.yaml)를 기준으로 제약을 맞춥니다.

후속 지도 핀은 공고·단지 ID를 같이 사용하고, 자금 계산은 해당 공고 소속 주택형 ID를 확인합니다. 다른 공고의 단지·주택형·공급을 요청에 섞으면 없는 조합으로 처리합니다. 인증·관심·알림 스키마의 물리 타입과 선택 필드는 출시 정책이 확정되면 이 절에 보강합니다.

`ST_DWithin`은 geography에서 미터 단위 거리 비교에 쓸 수 있습니다. 시설 후보를 좁힌 뒤 제공 가능한 경로 정보로 도보 시간을 확인하며, 순위 계산은 최종 페이징 전에 적용할 범위를 정합니다. [PostGIS ST_DWithin](https://postgis.net/docs/ST_DWithin.html)
