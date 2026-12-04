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
    NOTICE_COMPLEX ||--o{ HOUSING_MODEL : "포함"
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
| ANNOUNCEMENT | `id` PK, `source`, `house_manage_no`, `notice_no`, `title`, `region`, `source_status`, `revision`, `notice_fingerprint`, `updated_at`, `last_seen_at`, `missing_fields`, `housing_classification`(`PRIVATE` / `NATIONAL` / `UNKNOWN`, 기본값 `UNKNOWN`). UQ(source, house_manage_no, notice_no) | `notice_date`, `official_url`, `housing_area_codes`, `speculative_overheated`, `adjustment_area`, `large_scale_site`, `metro_private_public_site` |
| NOTICE_COMPLEX | `id` PK, `announcement_id` FK, `complex_key`. UQ(announcement_id, complex_key), UQ(announcement_id, id) | `name`, `address`. 좌표는 후속 시설 설계에서 추가 |
| HOUSING_MODEL | `id` PK, `announcement_id`, `notice_complex_id`, `model_no`. UQ(notice_complex_id, model_no), UQ(announcement_id, id), 복합 FK(announcement_id, notice_complex_id) | `name`, `exclusive_area_m2` NUMERIC > 0, `top_price_won` BIGINT ≥ 0, `special_household_total` INTEGER ≥ 0(원천 총계) |
| ANNOUNCEMENT_SUPPLY |  `id` PK, `announcement_id` FK, `type`. UQ(announcement_id, type), UQ(announcement_id, id) | 없음. type은 첫 OpenAPI의 SupplyType |
| HOUSING_MODEL_SUPPLY | `announcement_id`, `housing_model_id`, `supply_id`, `status`. PK(housing_model_id, supply_id), 복합 FK(announcement_id, housing_model_id) 및 FK(announcement_id, supply_id) | `household_count` INTEGER ≥ 0. CONFIRMED는 값 필수, SOURCE_EMPTY·UNVERIFIED_MAPPING은 null |
| ANNOUNCEMENT_SCHEDULE | `id` PK, `announcement_id` FK, `event_key`, `type`, `starts_on` DATE. UQ(announcement_id, event_key) | `supply_id`, `area`, `ends_on` DATE. 종료일은 시작일 이상. 공급 방식이 없는 공고 전체 일정은 supply_id null |
| GUEST_DRAFT | `id` PK, `token_hash` UQ, `answers` JSONB, `created_at`, `expires_at`. 최초 저장부터 7일 | JSON 객체에 `birthDate`, `residence`, 선택적 `subscriptionAccount` 및 조건부 확장용 `firstTimeBuyer`를 허용 계약에 따라 저장합니다. 키 생략은 미입력, JSON null은 미확인입니다. |

- **일정 소속** · 일정은 `(announcement_id, supply_id)`로 같은 공고의 공급 방식만 참조합니다. `supply_id`가 null인 일정은 별도 `announcement_id` FK로 공고를 참조합니다.
- **단지 연결** · 청약홈 공고가 한 단지임을 해당 공고 원문으로 확인한 경우 `complex_key`는 주택관리번호를 사용할 수 있습니다. 여러 단지 또는 연결 근거가 불명확하면 주택형을 임의 단지에 붙이지 않고 `missing_fields`에 해당 누락을 기록합니다. `SUPLY_AR`는 이름만으로 전용면적으로 해석하지 않습니다.
- **일정 키** · 일정 `event_key`는 공급 방식 또는 공고 전체 구분과 원천 일정 슬롯에서 정합니다. 한 슬롯에서 날짜가 정정되면 같은 일정 ID를 유지합니다. 슬롯 구분이 불명확하거나 여러 공급 방식이 원천에서 구분되지 않으면 원문을 대조합니다.
- **버전과 지문** · 조회·분석에 의미 있는 변경으로 `revision`과 `updated_at`을 갱신합니다. `notice_fingerprint`는 규칙 입력에 영향을 주는 원문·원천 데이터의 정규화된 내용 지문이며 수집 시각과 상태 점검 값은 제외합니다. 검증한 지문과 다르면 공고별 규칙을 보류합니다. 동일 데이터 수집은 `last_seen_at`만 갱신합니다.
- **지역·규제·누락** · `housing_area_codes`는 검증된 주택건설지역 코드 집합입니다. 집합이 확인되지 않으면 null입니다. 규제·택지 원천값은 첫 통합에선 문자열로 보존합니다. 원문과 대조된 뒤에만 판정에 사용합니다. `missing_fields`는 상세 응답 경로와 사유의 JSONB 배열이며 누락이 확인되지 않으면 빈 배열입니다.
- **공급 등록** · 확인된 유형마다 `(announcement_id, type)`으로 공급 한 건과 안정적인 ID를 유지합니다. 해당 유형의 양수 물량 또는 원문 근거가 있을 때 유형을 등록합니다. 이미 확인된 유형의 주택형별 명시적 0은 0으로 저장합니다. 일부 주택형이 누락되거나 매핑 미확인이면 해당 수량과 이유를 구분합니다. 0만 있거나 총계만 확인된 경우 새 유형의 존재 근거로 삼지 않습니다. 정정은 같은 유형 ID를 유지하며 수량과 공개 내용을 갱신합니다.
- **유형과 분류** · `type`은 GENERAL, FIRST_TIME_BUYER, NEWLYWED 등 공급 세부 유형입니다. 일반/특별 상위 그룹은 유형에서 파생할 수 있고, 민영 여부는 별개의 공고 속성인 `housing_classification`으로 확인합니다. 민영 규칙은 `PRIVATE`에만 적용합니다. `NATIONAL`·`UNKNOWN`의 GENERAL 분석은 `UNSUPPORTED_SUPPLY`로 보류하며 기존 취소·출처 미확인 사유가 우선합니다.
- **수량 원천** · `getAPTLttotPblancMdl`의 HOUSE_MANAGE_NO/PBLANC_NO/MODEL_NO를 문자열로 보존합니다. SUPLY_HSHLDCO → GENERAL, LFE_FRST_HSHLDCO → FIRST_TIME_BUYER, NWWDS_HSHLDCO → NEWLYWED, MNYCH_HSHLDCO → MULTI_CHILD, OLD_PARNTS_SUPORT_HSHLDCO → ELDERLY_PARENT_SUPPORT, INSTT_RECOMEND_HSHLDCO → INSTITUTION_RECOMMENDATION, TRANSR_INSTT_ENFSN_HSHLDCO → RELOCATED_INSTITUTION입니다. ETC_HSHLDCO는 의미를 원문과 대조한 범위에서만 SPECIAL_OTHER로 매핑합니다. SPSPLY_HSHLDCO는 별도 총계이며 차액을 세부 유형에 배정하지 않습니다. 총계 불일치나 총계만 있는 경우 상세에 누락·미확인 사유를 표시합니다. [청약홈 APT 주택형 API](https://www.data.go.kr/data/15098547/openapi.do)
- **선택 주택형과 접수 경로** · 분석 요청의 housingModelId는 공고·공급과 일치하는 HOUSING_MODEL_SUPPLY 관계로 확인합니다. 확인된 물량과 공고 일정은 기존 수량·일정 관계를 재사용합니다. 접수 후보 일정 ID를 분석 응답으로 조립합니다.
- **분석 결과** · 분석 결과를 첫 통합에서 별도 저장할 필요가 없습니다. 공고·공급 방식의 일관된 조회 결과와 유효한 임시 입력을 받아 요청 시 계산합니다. 입력은 [보안 요구사항](03_보안요구사항.md)에 따라 만료·파기합니다.

## 3. OpenAPI 대응

**주택 분류 원천 매핑** · 청약홈 APT 분양정보 `getAPTLttotPblancDetail`의 `HOUSE_DTL_SECD`(주택상세구분코드)를 문자열로 읽어 `01`(민영) → `PRIVATE`, `03`(국민) → `NATIONAL`로 저장합니다. 빈 값·누락·그 밖의 미인식 값은 `UNKNOWN`입니다. `HOUSE_SECD`는 APT 등 주택 구분이며 민영·국민 분류에는 사용하지 않습니다. 응답 필드는 API 명세에서, 두 코드값은 같은 제공기관의 공개 APT 파일 미리보기에서 확인했습니다. [청약홈 APT API 명세](https://www.data.go.kr/data/15098547/openapi.do) · [한국부동산원 APT 분양정보 미리보기](https://www.data.go.kr/data/15101046/fileData.do)

| API 값 | 저장 위치 또는 생성 방법 |
| --- | --- |
| 공고 id / title / region / noticeDate / officialUrl | ANNOUNCEMENT.id / title / region / notice_date / official_url |
| 상세 updatedAt / complexes[].housingModels | ANNOUNCEMENT.updated_at / NOTICE_COMPLEX와 HOUSING_MODEL |
| supplyTypes / supplies[].id·type, schedules[].supplyId | 확인된 유형의 중복 없는 목록 / ANNOUNCEMENT_SUPPLY.id·type, ANNOUNCEMENT_SCHEDULE.supply_id |
| housingModels[].supplyQuantities / specialHouseholdTotal | HOUSING_MODEL_SUPPLY의 공급 ID·수량·상태 / HOUSING_MODEL.special_household_total |
| exclusiveAreaM2 / topPriceWon, startsOn / endsOn | HOUSING_MODEL의 단위 확인 값, ANNOUNCEMENT_SCHEDULE의 원천 날짜 |
| answers / expiresAt | GUEST_DRAFT.answers / expires_at |
| sourceStatus / missingFields / schedules[].area | ANNOUNCEMENT의 출처 상태와 누락 기록 / ANNOUNCEMENT_SCHEDULE.area |
| referenceDate / lawRuleSetKey / noticeRuleSetKey / checks | 확인된 기준일과 적용 집합에서 계산. 사용하지 않은 집합은 null |
| announcementRevision | 분석에 사용한 ANNOUNCEMENT.revision |

### 청약홈 APT 일정 매핑

| 공식 API 슬롯 | type / area | 공급 연결 및 event_key 기준 |
| --- | --- | --- |
| `RCEPT_BGNDE` / `RCEPT_ENDDE` | RECEIPT / null | 공고 전체 접수 요약 |
| `SPSPLY_RCEPT_BGNDE` / `SPSPLY_RCEPT_ENDDE` | SPECIAL_RECEIPT / null | 공고 공통 특별공급 일정(supply_id null). 원문에서 특정 유형 일정이 확인될 때만 유형에 연결 |
| `GNRL_RNK1_CRSPAREA_RCEPT_PD` / `GNRL_RNK2_CRSPAREA_RCEPT_PD` | 순위별 접수 / LOCAL | 확인된 일반공급과 해당지역 슬롯 |
| `GNRL_RNK1_ETC_GG_RCPTDE_PD` / `GNRL_RNK2_ETC_GG_RCPTDE_PD` | 순위별 접수 / PROVINCE | 확인된 일반공급과 경기지역 슬롯 |
| `GNRL_RNK1_ETC_AREA_RCPTDE_PD` / `GNRL_RNK2_ETC_AREA_RCPTDE_PD` | 순위별 접수 / OTHER_AREA | 확인된 일반공급과 기타지역 슬롯 |
| `PRZWNER_PRESNATN_DE`, `CNTRCT_CNCLS_BGNDE` / `CNTRCT_CNCLS_ENDDE` | WINNER 또는 CONTRACT / null | 확인된 공고 또는 공급의 발표·계약 슬롯 |

날짜 값이 같은 슬롯도 원천 지역·순위가 다르면 각각 유지합니다. 일반공급 연결이나 날짜 해석이 미검증인 행은 원문 대조 전 누락으로 기록합니다. 필드명은 공식 명세에서 확인했고 실제 값 형식은 대상 표본을 대조합니다. [청약홈 APT API](https://www.data.go.kr/data/15098547/openapi.do)

`area`의 LOCAL / PROVINCE / OTHER_AREA는 해당지역 / 경기 기타지역 / 그 밖의 기타지역 접수 칸을 뜻합니다. 같은 1순위라도 지역 우선공급에 따라 접수일이 다를 수 있어 따로 저장합니다.

## 4. 조회·수집 경계

- 목록은 공고 단위로 지역 조건 적용 후 `notice_date DESC NULLS LAST, id DESC`로 정렬합니다. 첫 계약은 0부터 시작하는 페이지와 크기 상한 50을 사용합니다. 목록의 정렬 후 상세 자식 데이터를 효율적으로 가져올 방식을 실제 쿼리로 확인합니다.
- 전체 목록에는 (notice_date DESC NULLS LAST, id DESC), 지역별 목록에는 (region, notice_date DESC NULLS LAST, id DESC)를 후보로 두고 `EXPLAIN`으로 비교합니다. UQ가 FK 선두 인덱스를 이미 제공하는 경우 중복 인덱스를 만들 필요가 없습니다. 만료 정리에는 `guest_draft(expires_at)`를 사용합니다.
- 첫 통합은 스케줄로 수집하며 같은 원천의 실행이 겹치지 않게 합니다. 수동 수집 API는 후속 MVP 초안입니다. 외부 통신·검증을 마친 뒤 공고 단위 트랜잭션으로 저장합니다. UQ로 중복을 막고, 실패·누락 응답만으로 기존 행을 삭제하지 않습니다. [PostgreSQL 제약](https://www.postgresql.org/docs/current/ddl-constraints.html)
- `source_status`는 ACTIVE, MISSING_UNCONFIRMED, CANCELED_CONFIRMED입니다. 같은 조회 범위의 전체 페이지를 성공적으로 확인한 뒤 빠진 기존 항목만 MISSING_UNCONFIRMED로 둡니다. 부분 실패·검색 범위 변경·수집 장애는 상태를 바꾸지 않습니다. 미확인 건은 같은 원천 키로 정상 재수신되면 ACTIVE로 복귀합니다. 상태가 바뀌면 `revision`과 `updated_at`을 갱신하고, 본문이 같으면 `notice_fingerprint`를 유지합니다.
- `last_seen_at`은 해당 공고를 성공적으로 수신한 마지막 시각입니다. 동일 내용과 동일 상태를 재수집하면 이 값만 갱신합니다. 공식 취소는 기본 목록에서 제외하고 상세에 남깁니다. 취소 확정 건은 단순 재등장만으로 복귀시키지 않으며 공식 상태를 다시 확인합니다.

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

아래는 후속 통합 기능의 모델 초안입니다. 첫 통합의 마이그레이션 범위는 2절입니다.

| 기능 | 모델과 제약 | 검토할 항목 |
| --- | --- | --- |
| 회원·인증 | MEMBER(정규화 이메일 UQ, 비밀번호 해시, 인증 상태), 외부 계정(provider, subject) UQ, 일회성 검증/재설정 토큰과 Refresh 해시 | 제공자별 계정 연결, 토큰 전송·만료, 탈퇴와 잔여 접근 차단 |
| 프로필 | PROFILE(member_id) UQ, 원본 날짜·금액과 미입력/미확인 보존, 가구·배우자는 검증된 조건에 필요한 관계·입력만 추가 | 어떤 공급 조건이 개인별 이력을 요구하는지 확인 |
| 임시 입력 이관 | 이관 완료 기록은 회원 ID와 Idempotency-Key로 유일하게 식별합니다. 성공일과 요청 조건만 기록하며 임시 입력 사본은 남기지 않습니다. | 성공 후 재시도 기간과 정리 주기 |
| 선호 | PREFERENCE(member_id) UQ, 선택 지역·시설 분류. 시설 선택 중복 방지 | 희망 지역 다중 선택 범위. 도보 시간은 공통 정책 사용 |
| 관심 공고 | INTEREST(member_id, announcement_id) UQ. 신청 상태와 변경 시각 포함 | 관심 해제 시 신청 상태 보존 여부 |
| 서비스 내 알림·이메일 | 수신 설정은 회원·종류·채널, 알림은 회원·공고·종류·이벤트 키로 중복 방지. 이메일 승인 시 채널 발송 상태와 재시도 관리 | 마감 임박 시간, 재시도·구독 동의·정정 일정 처리 |
| 시설 | 원천별 시설 키 UQ. 단지·시설의 좌표는 품질과 저장 조건 확인 후 `geography(Point, 4326)`와 GiST 검토 | 시설별 출처, 실제 도보 제공 범위, 비용·보존 조건 |

`Profile`과 `GuestAnswers`의 후속 세부 항목은 검증할 정책 입력의 후보입니다. 임시 입력은 JSON 객체를 사용합니다. 회원 프로필은 확정된 질문의 타입을 기준으로 저장하며, 여러 세대원의 자격을 따로 판단해야 하는 경우에만 세대원 관계를 둡니다. `InterestStatus`, `NotificationType` 등 후속 코드값은 [OpenAPI](openapi.yaml)를 기준으로 제약을 맞춥니다.

후속 지도 핀은 공고·단지 ID를 같이 사용하고, 자금 계산은 해당 공고 소속 주택형 ID를 확인합니다. 다른 공고의 단지·주택형·공급을 요청에 섞으면 없는 조합으로 처리합니다. 인증·관심·알림 스키마의 물리 타입과 선택 필드는 출시 정책이 확정되면 이 절에 보강합니다.

`ST_DWithin`은 geography에서 미터 단위 거리 비교에 쓸 수 있습니다. 시설 후보를 좁힌 뒤 제공 가능한 경로 정보로 도보 시간을 확인하며, 순위 계산은 최종 페이징 전에 적용할 범위를 정합니다. [PostGIS ST_DWithin](https://postgis.net/docs/ST_DWithin.html)
