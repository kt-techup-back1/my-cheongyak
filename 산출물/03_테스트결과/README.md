# 마이청약 테스트 결과 (첫 통합 1차 · 2026-12-14)

> **최신 전체 MVP 통합 검증 (2027-01-02, `#157`)**: 기준 커밋 `03e3acc7`에서 단위 **2,052건**·통합 **919건** 통과(건너뜀 16건), JaCoCo 합산 **LINE 96.13%**(BRANCH 85.60%), Newman 첫 통합 **31요청·69검증·실패 0**, 전체 MVP 확장 **48요청·88검증·실패 0**을 확인했습니다. 상세 보고서: [mvp-통합검증-157.md](mvp-통합검증-157.md) · 확장 컬렉션: [my-cheongyak-mvp.postman_collection.json](my-cheongyak-mvp.postman_collection.json)

첫 통합 7개 API(서울·경기 APT 공고 목록·상세 → 비회원 임시 입력 → 민영 일반공급 자격 분석)의 자동 테스트, 커버리지, Newman 기반 Postman E2E 실행 결과, 실제 공공데이터포털 라이브 원천 수집 검증, 캡처본과 미검증 항목을 정리한 문서입니다. (연결 이슈: `#78`)

## 1. 검증 환경과 기준

| 항목 | 내용 |
| --- | --- |
| 검증 일시 | 2026-12-14 (KST) |
| 기준 커밋 | `8d10727` (2026-12-14 첫 통합 검증 시점의 커밋) |
| 런타임·DB | Java 21 (Temurin 21.0.13), Spring Boot `local` 프로필, PostgreSQL 17.12 (`compose.yaml`) |
| E2E 실행 도구 | Newman `6.2.3` (Postman Collection v2.1.0) |
| 공용·실제 데이터 | 문래 공용 표본 `1024` (`fixtures/munrae.sql`), 로컬 가상 샘플 `9001~9059` (`fixtures/local-samples.sql`, 60건) + 실제 청약홈 최근 60일 라이브 수집 40건(총 100건) |
| 가상 입력 | `fixtures/s03.json` 기반 가상 생년월일·거주·청약통장 경계값 (계정·비밀값·실제 개인정보 미포함) |

## 2. 자동 테스트·정적 분석·커버리지 결과

실행 명령:

```bash
./gradlew clean check assemble
python3 .github/scripts/verify-backend-reports.py
```

| 항목 | 결과 | 비고 |
| --- | --- | --- |
| 빌드 및 패키징 (`bootJar`, `assemble`) | 통과 | `BUILD SUCCESSFUL` (1m 29s) |
| 단위 테스트 (`test`) | **197건 통과** (실패 0) | JUnit 5 + Mockito + ArchUnit |
| 통합 테스트 (`integrationTest`) | **114건 통과** (실패 0) | Testcontainers PostgreSQL 17.12 + Flyway |
| 정적 분석 (`checkstyleMain/Test/IntegrationTest`) | 통과 | 위반 0건 |
| JaCoCo 합산 커버리지 (`jacocoTestReport`) | **LINE 95.81%** (`2152/2246`), BRANCH 80.94% (`1087/1343`) | 기준(LINE 70% 이상) 충족 |
| JaCoCo 단위 단독 (`jacocoUnitTestReport`) | LINE 59.04% (`1326/2246`), BRANCH 52.87% (`710/1343`) | 리포트 분리 생성 확인 |
| JaCoCo 통합 단독 (`jacocoIntegrationTestReport`) | LINE 80.41% (`1806/2246`), BRANCH 57.26% (`769/1343`) | 리포트 분리 생성 확인 |

## 3. Postman 컬렉션 및 Newman E2E 1차 결과

### 컬렉션·환경 파일 및 실행 명령

- 컬렉션: [my-cheongyak-first-integration.postman_collection.json](my-cheongyak-first-integration.postman_collection.json)
- 로컬 환경: [my-cheongyak-local.postman_environment.json](my-cheongyak-local.postman_environment.json)

```bash
# 1) 로컬 PostgreSQL 기동 (깨끗한 기본 표본 상태가 필요하면 down -v 후 재기동)
docker compose up -d

# 2) 로컬 서버 기동 (SampleDataLoader가 문래 1024 + 가상 샘플 9001~9059 자동 적재)
./gradlew bootRun

# 3) Newman 실행
newman run 산출물/03_테스트결과/my-cheongyak-first-integration.postman_collection.json \
  -e 산출물/03_테스트결과/my-cheongyak-local.postman_environment.json
```

> **실행 전제**:
> - `01-1`(`region=SEOUL&page=0&size=50`)은 첫 50건 안에 문래 표본(`1024`)이 존재해야 통과하며, `01-2`(`region=GYEONGGI&page=0&size=50`)는 첫 50건 내 취소 공고(`9009`) 제외를 확인합니다. `SampleDataLoader` 기본 표본(60건: 서울 30건·경기 29건) 또는 최근 60일 라이브 수집(+서울 5건) 상태에서는 첫 페이지 안에 모두 포함되지만, 더 최근 서울 공고가 31건 이상 추가된 DB에서는 `1024`가 다음 페이지로 밀려 `01-1`이 실패할 수 있습니다.
> - 서버는 보안을 위해 `mycheongyak_draft` 쿠키에 `Secure; HttpOnly; SameSite=Lax` 속성을 부여합니다. 일반 브라우저는 `http://localhost:8080`에서도 `Secure` 쿠키를 전송하지만, Postman/Newman은 평문 HTTP에서 `Secure` 쿠키를 자동 첨부하지 않을 수 있습니다. 이를 보완하기 위해 컬렉션의 `03-1` 테스트 스크립트가 `Set-Cookie` 헤더에서 토큰을 추출해 컬렉션 변수 `draftCookie`에 저장하고 이후 요청(`03-2`~`06-2`)에 `Cookie: mycheongyak_draft={{draftCookie}}`로 전달하도록 구성했습니다. (계정·비밀값·고정 토큰은 저장소에 포함하지 않습니다.)

### Newman 실행 요약 (**31 Requests · 69 Assertions · 0 Failed**)

> 아래 요약과 이미지는 첫 통합 당시 컬렉션의 결과입니다. 2026-12-25에 비회원 분석 통합(#386)에 맞춰 컬렉션의 입력(`depositWon`)과 `04`·`05` 기대값을 고쳤고, 격리 DB의 로컬 서버에서 31 Requests · 69 Assertions · 0 Failed를 확인했습니다.

- 총 소요 시간: **756ms**, 평균 응답 시간: **14ms** (min 1ms, max 99ms, s.d. 18ms), 수신 데이터: **80.01kB** — 실제 청약홈 라이브 수집 40건 반영 후(총 100건) 단일 실행 원본(`--reporter-cli-no-assertions`) 기준

![Newman 6.2.3 E2E 실행 원본 출력](images/newman-e2e-result.png)

| 폴더 | 요청 수 | 검증한 주요 항목 | 결과 |
| --- | ---: | --- | --- |
| 00. 문서화 확인 | 2 | `/dev/openapi` (OpenAPI 3.0.3 JSON), `/swagger-ui/index.html` 200 응답 | 2/2 통과 |
| 01. 공고 목록·상세 조회 | 8 | 서울 목록(`1024` 포함), 경기 목록(취소 `9009` 제외), 미등록 쿼리 400, 문래 상세(`1024` 공급 7·주택형 3·일정 8), 누락 샘플(`9005`), 공식 취소 상세(`9009`), 잘못된 ID 400, 미존재 ID 404 | 8/8 통과 |
| 02. 비회원 임시 입력 사전 가드 | 4 | 쿠키 없음 복원 404(`GUEST_DRAFT_NOT_FOUND`), 쿠키 없음 분석 404, 허용되지 않은 Origin 403(`REQUEST_ORIGIN_REJECTED`), 잘못된 입력 형식 400(`INVALID_REQUEST`) | 4/4 통과 |
| 03. 비회원 임시 입력 생성·복원 | 3 | `seoulAtBoundary` 최초 저장 201(`Set-Cookie`, `Cache-Control: no-store`), 유효 쿠키 중복 생성 409(`GUEST_DRAFT_EXISTS`), 복원 200 및 `expiresAt` 일치 | 3/3 통과 |
| 04. 자격 분석 | 5 | 문래 일반공급+84A(`NEEDS_REVIEW`, `LOCAL`, `UNKNOWN`, 6개 조건 모두 `MET`), 주택형 생략(`MORE_INPUT_REQUIRED`, 통장 3건 `NOT_ANSWERED`), 미지원 공급유형 신혼부부(`UNSUPPORTED_SUPPLY`), 공식 취소 공고(`NOTICE_CANCELED`), 없는 `supplyId` 404 | 5/5 통과 |
| 05. 임시 입력 교체·경계 재분석 | 6 | 거주 1일 부족(`2024-11-14`) + 예치금 1원 부족(`2999999`) 교체 시 `expiresAt` 유지 및 재분석(`NOT_MET`, `METROPOLITAN_OTHER`), `overseasStayExceeded: null` → `UNKNOWN`, 키 생략 → `NOT_ANSWERED` 구분 | 6/6 통과 |
| 06. 비회원 임시 입력 삭제·삭제 후 검증 | 3 | 삭제 204(`Set-Cookie` 만료, `no-store`), 삭제된 쿠키로 복원 시도 404(`GUEST_DRAFT_NOT_FOUND`), 삭제 재호출 멱등성 204 | 3/3 통과 |

### Swagger UI 확인 캡처

![Swagger UI 화면](images/swagger-ui.png)

## 4. 실제 공공데이터포털 라이브 원천 수집 검증

실제 공공데이터포털 청약홈 APT 분양정보 API(`api.odcloud.kr`, `DATA_GO_SERVICE_KEY` 환경변수 주입)를 대상으로 `AnnouncementSyncJob.sync` → `CheongyakHomeClient` → `CheongyakHomeMapper` → `AnnouncementImportService.apply` → PostgreSQL 저장 경로를 2회 연속 실행해 검증했습니다.

| 회차 | 조회 범위 | 배치 결과 (`outcome`) | 소요 시간 | DB 반영 결과 (`SyncResult`) |
| --- | --- | --- | ---: | --- |
| 1회차 (최초 수집) | `청약홈-최근60일` (`2026-10-15` ~ `2026-12-14`, 서울·경기) | `COMPLETE` (`40 / 40 / 40`) | 4,102 ms | `inserted=40, revised=0, unchanged=0, missing=0, canceled=0` (서울 5건 + 경기 35건) |
| 2회차 (연속 재수집 · AC-01) | 동일 범위 | `COMPLETE` (`40 / 40 / 40`) | 2,605 ms | `inserted=0, revised=0, unchanged=40, missing=0, canceled=0` (중복 0건, 기존 ID·revision 유지) |

- **실제 수집 공고 API 조회 확인**: `GET /api/v1/announcements/9095` (`서초 롯데캐슬 아트팰리스`, 서울, 공고일 `2026-12-03`) → 200 OK (`supplies: 7`, `housingModels: 6`, `schedules: 8`, `missingFields: 0`)
- **발견한 후속 개선 포인트 (`#162`, `#156` 연결)**:
  - 공용 표본 SQL(`fixtures/munrae.sql`)의 `source` 값은 `'CHEONGYAKHOME'`이고, 실제 수집기(`AnnouncementSyncJob.SOURCE_NAME`)의 `source` 값은 `'청약홈'`으로 표기가 다릅니다. 이로 인해 문래 표본(`house_manage_no=2026000560`)이 로컬 DB에 `id=1024`(`CHEONGYAKHOME`)와 `id=9096`(`청약홈`) 2건으로 공존하는 현상을 확인했습니다. 후속 이슈 `#162`(연계 `#156`)에서 `source` 식별자 표기 통일을 진행합니다.

### 실제 청약홈 수집 공고 상세 화면 및 API 검증 캡처 (`9095` 서초 롯데캐슬 아트팰리스)

![실제 청약홈 수집 공고 9095 상세 및 API 검증 화면](images/live-sync-ui.png)

## 5. 인수 기준(AC)·비기능 기준(NFR) 연결

| 기준 | 확인 내용 | 검증 근거 | 상태 |
| --- | --- | --- | --- |
| AC-01 | 동일 표본·실제 원천 2회 수집 중복 방지, 목록·상세 ID 일치 | 라이브 2회 재수집(`unchanged=40`), `AnnouncementSyncTest`, Newman `01-1`·`01-4` | 통과 |
| AC-02, AC-03 | 저장·분석 후 교체·재분석 시 최신 답변 반영, `null` vs 키 생략 구분 | Newman `05-1`~`05-6`, `EligibilityApiTest` | 통과 |
| AC-04 | 미지원 공급유형(`UNSUPPORTED_SUPPLY`)·공식 취소(`NOTICE_CANCELED`)·근거 누락 보류 | Newman `04-3`·`04-4`, `EligibilityEvaluatorTest` | 통과 |
| AC-05 | 쿠키 없음 차단, 교체 시 만료 유지, 삭제 204 및 삭제 후 404, 만료 경계 | Newman `02-1`·`02-2`·`03-3`·`05-1`·`06-1`~`06-3`, `GuestDraftApiTest` | 통과 |
| AC-06 | 정상 누락(`MISSING_UNCONFIRMED`)·부분 실패 보존·재등장 복귀·공식 취소 | `AnnouncementSyncTest`, `CheongyakHomeFlowTest`, Newman `01-2`·`01-6`·`04-4` | 통과 |
| NFR-01 | 서버 로그 개인정보·쿠키 원문 미노출, `Cache-Control: no-store`, Origin 차단 | 로컬 서버 로그 점검(`1990-01-01`/`birthDate`/`mycheongyak_draft=` 0건), Newman `02-3`·`03-1` | 통과 |
| NFR-02 | 수집 장애·DB 오류 시 기존 데이터 보존 및 안전 오류 응답 | `CheongyakHomeFlowTest`, `DatabaseOutageErrorLogTest`, `DatabaseTimeoutIntegrationTest`, `DatabaseStatementTimeoutErrorLogTest` | 통과 |
| NFR-03 | 동일 공고 버전·답변 반복 평가 일관성 | `EligibilityServiceTest`, `EligibilityApiTest` | 통과 |
| NFR-04 | 목록·상세·분석 응답 시간 실측 | 아래 6절 표 참고 | 통과 (로컬) |

## 6. 응답 시간 실측 (NFR-04)

- 조건: 로컬 warm 서버(`127.0.0.1:8080`, `local` 프로필), Docker PostgreSQL 17.12, 공고 표본 60건, 각 API 10회 순차 호출

| API | 평균 (avg) | 중앙값 (p50) | 최대 (max) | 최소 (min) |
| --- | ---: | ---: | ---: | ---: |
| 공고 목록 (`GET /api/v1/announcements?region=SEOUL&page=0&size=20`) | 10.4 ms | 10.3 ms | 11.6 ms | 9.6 ms |
| 공고 상세 (`GET /api/v1/announcements/1024`) | 11.3 ms | 11.1 ms | 12.0 ms | 10.9 ms |
| 자격 분석 (`POST /api/v1/announcements/1024/supplies/2050/eligibility?housingModelId=3101`) | 9.4 ms | 8.4 ms | 11.9 ms | 8.2 ms |

## 7. 미검증 항목과 후속 계획

이번 1차 통합 검증에서 다루지 않았거나 후속 단계에서 검증할 항목은 다음과 같이 구분합니다.

1. **비회원 임시 입력 요청 제한 (`429 Too Many Requests`)**: 중간 발표 이후 보안 강화 과제(`#68`)로 분리되어 있어 이번 1차 E2E에서는 검증하지 않았습니다.
2. **전체 기간 전수 수집 및 `source` 식별자 통일**: 이번 1차에서는 최근 60일(`청약홈-최근60일`, 40건) 라이브 수집과 2회차 멱등성까지 검증했습니다. 전체 기간 원천 데이터 전수 분석 및 공통 수집 정책 개선은 `#156`, `CHEONGYAKHOME` vs `청약홈` 표기 통일은 `#162`에서 진행합니다.
3. **대량 데이터·동시 부하 테스트 (k6) 및 공용 DB(`shared-dev`) 측정**: 공용 DB 보호 정책에 따라 로컬 DB에서만 응답 시간을 측정했습니다. 대량 데이터 기준 실행 계획·인덱스 점검(`#141`), N+1 회귀 테스트(`#140`), k6 부하 테스트는 중간 발표 이후 `MVP 완성` 단계에서 진행합니다.
   - **후속 완료 (2026-12-26, `#212`)**: 격리 환경(`colima-ci`)에서 1,200건·12,000건 합성 데이터 기준 공고 목록·상세·맞춤 검색 k6 부하 테스트 및 Flyway `V9` 보조 인덱스 2개 적용 전후 비교를 완료했습니다. 상세 결과와 원시 요약은 [k6 핵심 조회 API 부하 테스트 및 개선 전후 비교 (`#212`)](k6-부하테스트-212.md)에서 확인할 수 있습니다.
