<div align="center">

<img src="docs/assets/readme/logo.svg" width="96" alt="마이청약 로고: 집 모양 안의 체크 표시">

# 마이청약

**청약 공고를 찾고, "내가 넣을 수 있는지와 그 이유"를 공식 근거와 함께 확인하는 서비스의 백엔드**

[![CI](https://github.com/kt-techup-back1/my-cheongyak/actions/workflows/repository-checks.yml/badge.svg?branch=develop)](https://github.com/kt-techup-back1/my-cheongyak/actions/workflows/repository-checks.yml)
![Java 21](https://img.shields.io/badge/Java-21-437291)
![Spring Boot 4.1](https://img.shields.io/badge/Spring_Boot-4.1-6DB33F?logo=springboot&logoColor=white)
![PostgreSQL 17](https://img.shields.io/badge/PostgreSQL-17-4169E1?logo=postgresql&logoColor=white)

[빠른 시작](#빠른-시작) · [구현 상태](#구현-상태) · [아키텍처](#아키텍처) · [문서](#문서) · [개발자 포털](https://1wxxk.pages.dev/my-cheongyak/)

</div>

KT cloud TECH UP 백엔드 3기 1조의 팀 프로젝트입니다(2026-12-02 ~ 2027-01-07).

> [!IMPORTANT]
> **전체 MVP 44개 API 구현을 완료했습니다**(지도 지역 외 필터·추천 `districtCode` 2개 세부 필터만 의도적 `501`). 첫 통합 7개, 지역별 공고 수·지도 핀·자금 계산 3개, 알림·수신 설정 4개, 가입·로그인·세션 4개, 이메일 확인·비밀번호 재설정 4개, 프로필·선호 4개, 비회원 입력 이관 1개, 관심 공고 3개, 시설·도보 2개, 관리자 2개, 자격 요약·가점 2개, 회원 탈퇴 1개, 카카오 로그인·연결 3개, 맞춤 추천·캘린더·대시보드 4개를 모두 구현했습니다. 기본 설정에서 `demo`는 공고 조회·지역별 공고 수 3개, 비회원 입력 4개, 자격 분석 1개, 추천·자격 요약·가점·시설·도보 5개, 가입·로그인·세션 4개, 관심 공고 3개, 알림 4개(`demo` 단독 프로필)로 총 24개 API를 엽니다. 자격 분석은 표본 공고 1건(해링턴 플레이스 문래)의 공고별 규칙과 함께, 수집한 민영 APT 일반공급·특별공급 4종 공통 규칙 및 잔여세대 기본 자격 판정을 지원합니다. 청약홈 본청약·잔여세대·임의공급과 LH 일반·사전청약 수집은 구현됐으나 정기 실행은 기본 꺼져 있습니다. 잔여세대·임의공급은 별도 설정을 켠 관리자 수동 수집에서만 실행됩니다. 알림은 `demo`의 마감 알림까지 연결했고 그 메일은 로컬 `demo`에서 표본 공고로 수신을 확인했습니다(2026-12-28). 메일 운영 공개([#308](https://github.com/kt-techup-back1/my-cheongyak/issues/308))와 배포 운영 검증([#213](https://github.com/kt-techup-back1/my-cheongyak/issues/213))은 남아 있습니다. ([상세 상태](#구현-상태))

## 해결하려는 문제

청약을 처음 하는 사람은 공고문의 자격 조건을 읽고도 자신이 해당하는지 판단하기 어렵습니다. 필요한 자금, 주변 생활환경, 접수 일정은 따로 찾아야 합니다.

마이청약은 서울·경기 공고를 대상으로 이 흐름을 하나로 잇는 것을 목표로 합니다. 실제 신청과 대출 심사는 공식 기관에 맡깁니다.

| 설계 원칙 | 의미 |
| --- | --- |
| **이유와 근거를 함께** | 합격·불합격 한 줄 대신 조건별 상태, 판단 이유, 공식 출처를 제공합니다. |
| **모르면 모른다고** | 미입력·미확인·누락을 0이나 미충족으로 바꾸지 않습니다. 판단에 필요한 값이 부족하면 `NEEDS_REVIEW`(추가 확인 필요)로 답합니다. |
| **확실할 때만 상태 변경** | 외부 수집이 일부 실패하면 기존 공고를 "사라짐"으로 처리하지 않습니다. |

기존 서비스와의 비교 초안과 전체 기획은 [서비스 기획서](산출물/02_설계문서/01_서비스기획서.md)에 있습니다.

### 화면 미리보기 (UI 프로토타입)

> [!NOTE]
> 아래는 **예시 데이터로 만든 HTML 데모**이며 이 백엔드와 연결되어 있지 않습니다. 공고, 시설, 자격 판정, 금융 계산은 모두 가상입니다. 직접 눌러 보려면 [프로토타입 HTML](산출물/00_UI_프로토타입/마이청약_프로토타입.html)을 내려받아 브라우저로 여세요. Spring Boot에 통합된 실제 화면은 `frontend/`에 있으며 로컬 실행 후 `http://localhost:8080/`에서 확인할 수 있습니다([프론트엔드 안내](frontend/README.md)).

| 공고 탐색 | 자격 · 필요 자금 |
| :---: | :---: |
| <img src="docs/assets/readme/prototype-home.webp" alt="프로토타입 홈: 검색 필터, 지도, 공고 목록"> | <img src="docs/assets/readme/prototype-analysis.webp" alt="프로토타입 공고 상세: 조건별 자격 결과와 주택형별 필요 자금 계산"> |

<sub>지도 이미지: [XIIIfromTOKYO · OpenStreetMap contributors](https://commons.wikimedia.org/wiki/File:Map_Seoul.jpg), [CC BY-SA 2.0](https://creativecommons.org/licenses/by-sa/2.0/)</sub>

## 구현 상태

<!-- 갱신 위치: 김한욱이 주 1회 아래 표와 상단 IMPORTANT 문구의 개수를 함께 고칩니다. 팀원 PR에서는 고치지 않고 PR 본문의 "문서에 반영할 점"에 적습니다. -->

기준: `develop` (`2027-01-02`, 전체 MVP **44개 API 구현 완료** · 지도 지역 외 필터·추천 `districtCode` 2개 세부 필터만 의도적 `501`). 첫 통합 7개 API의 기준은 [첫 통합 OpenAPI](산출물/02_설계문서/openapi-first-integration.yaml), 전체 44개 계약은 [전체 MVP OpenAPI](산출물/02_설계문서/openapi.yaml)입니다.

### 구현됨 (44개 API + 수집 배치 2종)

| 기능 | API (`/api/v1`) | 상태 | 담당 이슈 |
| --- | --- | --- | --- |
| 공고 상세 | `GET /announcements/{id}` | ✅ 동작 | [#42](https://github.com/kt-techup-back1/my-cheongyak/issues/42) |
| 공고 목록 | `GET /announcements` | ✅ 동작(모든 환경, 기본 지역·페이지 필터) | [#57](https://github.com/kt-techup-back1/my-cheongyak/issues/57) |
| 지역별 공고 수 | `GET /announcements/map/summary` | ✅ 동작(모든 환경) | [#419](https://github.com/kt-techup-back1/my-cheongyak/issues/419) |
| 지도 핀 조회 | `GET /announcements/map` | ✅ 구현(개발 프로필, 검증 좌표 기반 경계 조회·상한 200건. 지역 외 세부 필터는 의도적 `501`) | [#193](https://github.com/kt-techup-back1/my-cheongyak/issues/193) |
| 필요 자금 계산 | `POST /announcements/{id}/housing-models/{modelId}/finance` | ✅ 구현(개발 프로필, 현재 리비전 공식 납부 일정·가정 분리 계산) | [#188](https://github.com/kt-techup-back1/my-cheongyak/issues/188) |
| 비회원 임시 입력 | `POST` `GET` `PUT` `DELETE /guest/draft` (4개) | ✅ 동작(개발·`demo` 기본 켜짐, 운영 기본 꺼짐, `GUEST_API_ENABLED`로 설정). 호출자 IP별 요청 제한 적용(저장·교체·삭제 30회/분, 복원 120회/분, 초과 시 `429`·`Retry-After`) | [#59](https://github.com/kt-techup-back1/my-cheongyak/issues/59), [#68](https://github.com/kt-techup-back1/my-cheongyak/issues/68) |
| 자격 분석 (비회원·회원) | `POST /announcements/{id}/supplies/{supplyId}/eligibility` | ✅ 구현(비회원 입력과 같은 `GUEST_API_ENABLED` 설정, 개발·`demo` 기본 켜짐, 운영 기본 꺼짐). 문래 표본 공고 규칙 + 수집 민영 APT 일반공급([#409](https://github.com/kt-techup-back1/my-cheongyak/pull/409))·특별공급 4종 공통 규칙([#332](https://github.com/kt-techup-back1/my-cheongyak/issues/332)) + 잔여세대 기본 자격 판정([#215](https://github.com/kt-techup-back1/my-cheongyak/issues/215)). 비회원과 회원 모두 저장한 답변으로 공급별 분석. #337(문래 표본 주택 유형 추가) 반영 전에 표본을 넣은 로컬 DB는 [표본 값 갱신](docs/LOCAL_SETUP.md#표본-데이터)이 필요합니다 | [#60](https://github.com/kt-techup-back1/my-cheongyak/issues/60), 회원 [#192](https://github.com/kt-techup-back1/my-cheongyak/issues/192) |
| 자격 요약·가점 (비회원·회원) | `POST /eligibility/summary`, `POST /announcements/{announcementId}/supplies/{supplyId}/score` (2개) | ✅ 구현(개발·`demo` 기본 켜짐, `GUEST_API_ENABLED`, 운영은 열리지 않음). 수집 민영 APT 공통 규칙 및 잔여세대 기본 자격 판정 반영([#215](https://github.com/kt-techup-back1/my-cheongyak/issues/215)) | [#191](https://github.com/kt-techup-back1/my-cheongyak/issues/191) |
| 이메일 가입·로그인·세션 | `POST /auth/signup`, `/auth/login`, `/auth/reissue`, `/auth/logout` (4개) | ✅ 동작(개발·`demo` 기본 켜짐, 운영은 `SIGN_IN_ENABLED=true`와 `SERVICE_ORIGIN` 필요, PBKDF2·JWT 발급, Refresh 회전·재사용 탐지·세션 폐기) | [#81](https://github.com/kt-techup-back1/my-cheongyak/issues/81), [#82](https://github.com/kt-techup-back1/my-cheongyak/issues/82) |
| 카카오 로그인·계정 연결 | `GET /auth/kakao`, `/auth/kakao/callback`, `POST /auth/kakao/link` (3개) | ✅ 구현(개발 프로필, 키가 없으면 503). 실제 카카오 서버 연동은 검증 전 | [#180](https://github.com/kt-techup-back1/my-cheongyak/issues/180) |
| 맞춤 추천 | `POST /recommendations` | ✅ 구현(개발·`demo` 기본 켜짐, `GUEST_API_ENABLED`, 운영은 열리지 않음). 행정구역 코드 필터(`districtCode`)는 의도적 `501` | [#195](https://github.com/kt-techup-back1/my-cheongyak/issues/195) |
| 청약 달력 | `GET /announcements/calendar`, `/announcements/calendar/{date}` (2개) | ✅ 구현(개발 프로필, 월별 요약·일별 상세 조회) | [#186](https://github.com/kt-techup-back1/my-cheongyak/issues/186) |
| 개인화 대시보드 | `GET /dashboard` | ✅ 구현(개발 프로필, 부분 실패 응답·프로필 기본 가점 요약 포함) | [#194](https://github.com/kt-techup-back1/my-cheongyak/issues/194) |
| 이메일 확인·비밀번호 재설정 | `POST /auth/email-verification/*`, `/auth/password-reset/*` (4개) | ✅ 구현(`EMAIL_AUTH_ENABLED`로 활성화). 이메일 확인 메일은 로컬 `demo`에서 수신 확인(2026-12-28), 확인 링크 클릭과 비밀번호 재설정 메일 수신은 검증 전 | [#181](https://github.com/kt-techup-back1/my-cheongyak/issues/181) |
| 회원 탈퇴 | `DELETE /members/me` | ✅ 구현(개발 프로필, 재인증 필요). 접속기록 보존 의무를 확인한 뒤 공개([#352](https://github.com/kt-techup-back1/my-cheongyak/issues/352)) | [#182](https://github.com/kt-techup-back1/my-cheongyak/issues/182) |
| 회원 프로필·선호 | `GET` `PUT /members/me/profile`, `/members/me/preferences` (4개) | ✅ 구현(개발 프로필) | [#183](https://github.com/kt-techup-back1/my-cheongyak/issues/183) |
| 비회원 입력 이관 | `POST /members/me/profile/import-draft` | ✅ 구현(개발 프로필) | [#184](https://github.com/kt-techup-back1/my-cheongyak/issues/184) |
| 관심 공고 | `GET /interests`, `PUT` `DELETE /interests/{id}` (3개) | ✅ 구현(개발·`demo` 기본 켜짐, 운영은 `ALERT_API_ENABLED`로 활성화) | [#185](https://github.com/kt-techup-back1/my-cheongyak/issues/185) |
| 알림·수신 설정 | `GET /notifications`, `PUT /notifications/{id}/read`, `GET` `PUT /notifications/settings` (4개) | ✅ 구현(개발 프로필, `demo` 단독 프로필은 `ALERT_API_ENABLED`). 알림 생성·메일 예약은 `demo`의 마감 알림만 연결했고 기본은 꺼짐. 마감 알림 메일은 로컬 `demo`에서 표본 공고로 수신 확인(2026-12-28). 나머지 알림 종류와 운영 공개(#308)는 남음 | [#344](https://github.com/kt-techup-back1/my-cheongyak/issues/344), [#187](https://github.com/kt-techup-back1/my-cheongyak/issues/187) |
| 주변 시설·도보 경로 | `GET /announcements/{id}/complexes/{complexId}/facilities`, `…/{facilityId}/walking-route` (2개) | ✅ 구현(개발·`demo` 기본 켜짐, `GUEST_API_ENABLED`, 운영은 열리지 않음). 기본 시설 공공 데이터 적재 절차 추가([#257](https://github.com/kt-techup-back1/my-cheongyak/issues/257)) | [#190](https://github.com/kt-techup-back1/my-cheongyak/issues/190), 데이터 [#257](https://github.com/kt-techup-back1/my-cheongyak/issues/257) |
| 관리자 수동 수집 | `POST /admin/announcements/sync` | ✅ 동작(개발 프로필, `ADMIN` 권한, 비동기 접수 `202`·중복 차단 `409`) | [#189](https://github.com/kt-techup-back1/my-cheongyak/issues/189) |
| 관리자 취소 확정 | `POST /admin/announcements/{id}/cancellation` | ✅ 구현(개발 프로필, `ADMIN` 권한) | [#235](https://github.com/kt-techup-back1/my-cheongyak/issues/235) |
| 청약홈·LH 공고 수집 | (API 아님, 배치) | ✅ 청약홈 본청약(규제지역 값·검증 좌표 변환 [#256](https://github.com/kt-techup-back1/my-cheongyak/issues/256) 포함)·잔여세대·임의공급(수동 수집 전용, 기본 꺼짐)·LH 일반/사전청약 수집·저장·개정·누락 처리 구현(정기 실행 기본 꺼짐). 공식 취소 자동 수집 없음 | [#58](https://github.com/kt-techup-back1/my-cheongyak/issues/58), [#189](https://github.com/kt-techup-back1/my-cheongyak/issues/189) |

### 의도적 조건부 `501` 필터 (2개 세부 조건)

전체 44개 API operation은 모두 구현되어 OpenAPI의 미구현 목록(`x-scaffolding-contract.notImplemented.operationIds`)은 비어 있습니다. 아래 2개 세부 필터만 빈 결과로 오해하지 않도록 의도적으로 `501 NOT_IMPLEMENTED`를 반환합니다.

- 지도 핀(`GET /api/v1/announcements/map`): `region` 외 8개 세부 필터(`keyword`, `districtCode`, `housingType`, `recruitmentType`, `supplyType`, `minExclusiveAreaM2`, `maxExclusiveAreaM2`, `receiptStatus`)
- 맞춤 추천(`POST /api/v1/recommendations`): 행정구역 코드 필터(`districtCode`, 공고 시군구 코드 확보 전 [#354](https://github.com/kt-techup-back1/my-cheongyak/issues/354))

전체 MVP 요구사항과 인수 기준은 [전체 MVP 44개 API 계약](산출물/02_설계문서/openapi.yaml), [MVP 기능 정의서](산출물/02_설계문서/04_MVP_기능정의서.md), [MVP 구현 명세 및 인수 기준](산출물/02_설계문서/07_MVP_구현명세_및_인수기준.md)에서 관리합니다.

## 아키텍처

서버는 하나로 두되 내부를 업무 영역별 6개 구역으로 나눈 **모듈형 모놀리스**입니다. 5명이 기능을 나눠 개발하면서도 배포와 운영을 단순하게 유지하려는 선택입니다.

```mermaid
flowchart LR
    client(["클라이언트<br/>웹 화면 · Swagger"]) --> security["common<br/>보안 · JWT · 요청 제한 · 검증"]

    subgraph app["Spring Boot 단일 서버 (6개 도메인 구역)"]
        security --> housing["housing<br/>공고 조회·수집저장<br/>지역별 공고 수·지도 핀·자금 계산"]
        security --> member["member<br/>비회원·가입로그인·프로필·관심<br/>카카오 로그인<br/>알림"]
        security --> eligibility["eligibility<br/>자격 분석·요약·가점<br/>(비회원·회원)"]
        security --> location["location<br/>시설·도보 구현"]
        security --> personalization["personalization<br/>추천·달력·대시보드"]
        security --> integration["integration<br/>청약홈·LH·수동수집 동작"]

        personalization --> eligibility & member & housing & location
        eligibility --> member & housing
        location --> housing
        integration --> housing
    end

    source[("공공 API<br/>청약홈 · LH")] -.-> integration
    housing & member & integration --> db[("PostgreSQL 17<br/>34개 테이블")]
```

실선은 현재 구현된 요청 흐름(공고 조회·지도 핀·자금 계산·비회원 입력·이메일/카카오 가입·로그인·프로필·관심 공고·알림·자격 분석/요약/가점·추천·달력·대시보드·시설과 도보 경로·관리자 기능), 점선은 설정을 켜야 도는 정기 수집(기본 꺼짐)입니다.

- 각 도메인 내부는 `web → application → persistence` 한 방향으로만 호출합니다.
- 다른 도메인의 데이터는 그 도메인의 **Service(`application`)**를 통해서만 가져옵니다.
- 위 규칙과 순환 의존 금지, 인증 정보 수신 규칙은 [`ArchitectureTest`](src/test/java/kr/co/mycheongyak/ArchitectureTest.java)가 빌드할 때마다 자동 검사합니다.

요청 하나가 처리되는 순서, 수집 상태 전이, 자격 분석 흐름은 [학습 가이드 3~5절](docs/LEARNING_GUIDE.md#3-요청이-db를-거쳐-응답이-되기까지)의 다이어그램을 보세요. 데이터 모델은 [ERD·스키마 정의서](산출물/02_설계문서/02_ERD_스키마정의서.md), 실제 테이블은 [Flyway 마이그레이션](src/main/resources/db/migration)에 있습니다.

## 기술 스택

| 영역 | 사용 기술 | 선택 이유 |
| --- | --- | --- |
| 언어·프레임워크 | Java 21, Spring Boot 4.1.4, [Gradle Wrapper](gradle/wrapper/gradle-wrapper.properties) | 팀 확정 버전. Toolchain과 CI를 같은 Java 21로 고정 |
| 데이터 | PostgreSQL 17.12, Spring Data JPA | 팀 공용 Supabase, 로컬 Compose, 테스트 컨테이너의 DB 버전을 일치 |
| 스키마 | Flyway(V1~V9, 34개 테이블) + Hibernate `validate` | 변경 이력을 파일로 남기고 앱은 테이블을 만들지 않고 검증만 수행 |
| 보안·제한 | Spring Security, JWT(가입·로그인·재발급·로그아웃 동작), Bucket4j·Caffeine | 등록하지 않은 경로는 모두 거부하고 IP별 과다 요청을 차단 |
| API 문서 | OpenAPI YAML, springdoc 3.1.1 | 승인한 계약 파일 하나를 Swagger와 테스트가 함께 사용 |
| 테스트 | JUnit 5, Mockito, Testcontainers, ArchUnit | DB 동작은 실제 PostgreSQL로, 계층 규칙은 코드로 검증 |
| 품질·CI | Checkstyle, JaCoCo, SonarQube Cloud, GitHub Actions | 병합 전에 같은 기준과 Docker 이미지 빌드를 자동 검증 |

서버 자동 배포는 ARM64 이미지 게시와 배포·롤백까지 구성했고([배포 안내](docs/DEPLOYMENT.md), #374) 운영 검증은 [#213](https://github.com/kt-techup-back1/my-cheongyak/issues/213)에 남아 있습니다. 위치 검색은 PostGIS 없이 위·경도 열과 거리 계산으로 처리합니다. 전체 선정 기준은 [아키텍처·기술 스택](산출물/02_설계문서/05_시스템아키텍처_기술스택.md)에 있습니다.

## 빠른 시작

### 준비물

| 도구 | 확인 명령 | 기대 결과 |
| --- | --- | --- |
| Git | `git --version` | 버전 표시 |
| JDK 21 | `java -version` | `21`로 시작 |
| Docker Desktop (Linux 컨테이너 모드) | `docker info` | 오류 없이 정보 표시 |

Gradle 설치, 공공데이터 API 키, 환경변수 설정은 **필요 없습니다.**

### 1. DB와 서버 실행

Windows PowerShell 기준입니다.

```powershell
git clone https://github.com/kt-techup-back1/my-cheongyak.git
cd my-cheongyak

docker compose up -d --wait db
.\gradlew.bat bootRun
```

macOS·Linux·WSL에서는 `.\gradlew.bat` 대신 `./gradlew`를 씁니다. 로그에 `Started MyCheongyakApplication`이 보이면 성공이며 이 터미널은 켜 둡니다.

`bootRun`은 프로필을 지정하지 않으면 `local`(내 PC의 Docker DB, 포트 15432)로 시작하고 Flyway 마이그레이션을 자동 적용합니다.

### 2. API 호출

`local`로 켜면 서버가 표본 공고 60건을 자동으로 넣습니다. `1024`는 실제 공고(해링턴 플레이스 문래) 표본이고 `9001`~`9059`는 제목이 `[샘플]`로 시작하는 가상 공고입니다. 이미 있는 공고는 건너뛰므로 직접 바꾼 값은 유지됩니다.

**새 터미널**에서 실행합니다.

```powershell
curl.exe http://localhost:8080/api/v1/announcements/1024
```

macOS·Linux·WSL에서는 `curl.exe` 대신 `curl`을 씁니다. `"title":"해링턴 플레이스 문래"`가 포함된 JSON이 나오면 끝입니다.

| 확인할 것 | 주소·값 |
| --- | --- |
| 서비스 화면 | <http://localhost:8080/> ([시연 순서](docs/LOCAL_SETUP.md#7-자격-분석-화면-시연)) |
| API 검증 화면 | <http://localhost:8080/dev/verify> |
| Swagger UI (문서 열람용, 실행 버튼 없음) | <http://localhost:8080/swagger-ui.html> |
| 표본 ID | 공고 `1024`, 일반공급 `2050`, 주택형 84A `3101` (원천 공고번호 `2026000560`) |
| 가상 표본 | `9001`~`9009` 특수 사례, `9010`~`9059` 조합 사례 ([목록](docs/LOCAL_SETUP.md#표본-데이터)) |

### 3. 종료

서버 터미널에서 `Ctrl+C`를 누른 뒤 `docker compose down`을 실행합니다. 데이터는 남습니다.

> [!WARNING]
> `docker compose down -v`는 로컬 DB 데이터를 삭제합니다. 같은 PC의 모든 클론과 Git worktree가 이 DB 하나를 함께 씁니다.

### IntelliJ, 공용 DB, 실행 오류

- **IntelliJ**: DB를 켠 뒤 실행 구성 `서버 실행 - 로컬 개발 환경`을 고릅니다. `main` 옆의 ▶는 프로필이 없어 실패합니다.
- **팀 공용 Supabase**: `shared-dev` 프로필을 사용하며 `.env.shared-dev`에 `DATABASE_URL`, `DATABASE_USERNAME`, `DATABASE_PASSWORD`, `SERVICE_ORIGIN`을 설정합니다([예시](.env.example)). 공용 DB 스키마는 스키마 담당자만 적용합니다.
- **공고 수집 (청약홈·LH)**: 정기 수집은 기본으로 꺼져 있습니다. 청약홈은 환경변수 `DATA_GO_SERVICE_KEY`를 설정하고 `.\gradlew.bat bootRun --args="--my-cheongyak.cheongyakhome.sync-enabled=true"`로 실행하면(macOS·Linux·WSL은 `./gradlew`) 시작 시 최근 60일 수집(이후 1시간마다)과 전체 수집(이후 24시간마다)이 서울·경기 공고를 로컬 DB에 저장합니다. 전체 수집은 모든 페이지를 조회하므로 API 호출량과 소요 시간이 크게 늘어납니다. LH 일반·사전청약 수집과 관리자 수동 수집(`POST /api/v1/admin/announcements/sync`)도 구현돼 있습니다.

설정 절차와 오류 문구별 해결 방법은 [개발 환경 설정과 실행](docs/LOCAL_SETUP.md)에 있습니다.

## 테스트와 품질 관리

| 명령 (macOS·Linux·WSL은 `./gradlew`) | 하는 일 | Docker |
| --- | --- | :---: |
| `.\gradlew.bat test` | 단위 테스트, 아키텍처 규칙 | 불필요 |
| `.\gradlew.bat integrationTest` | HTTP → PostgreSQL 통합 테스트 | 필요 |
| `.\gradlew.bat clean check assemble` | PR 전 전체 검사 (테스트, Checkstyle, 커버리지, 빌드) | 필요 |
| `python .github/scripts/verify-backend-reports.py` | 위 전체 검사의 리포트 재확인 (Python 필요) | 불필요 |

- 단위·통합 테스트를 합산한 **LINE 커버리지가 70% 미만이면 빌드가 실패**합니다. 합산 리포트는 `build/reports/jacoco/test/html/index.html`, 단위·통합 리포트(참고용)는 `build/reports/jacoco/unit/html/index.html`, `build/reports/jacoco/integration/html/index.html`에 생성됩니다.
- 통합 테스트는 일회용 PostgreSQL 컨테이너를 띄우며 로컬·공용 DB를 사용하지 않습니다.
- PR에서는 비밀값 스캔, 의존성 취약점 검토, OpenAPI 검사, SonarQube Quality Gate가 추가로 실행됩니다([CI/CD 운영 기준](docs/CI_CD.md)).
- 의존성을 바꾸면 `.\gradlew.bat dependencies --write-locks`로 `gradle.lockfile`을 갱신합니다.
- 미구현 스켈레톤 기능의 인수 테스트는 사유와 이슈 번호를 적어 `@Disabled` 상태로 관리하며 각 기능 구현 PR에서 활성화해 통과시켜야 병합합니다.

## 기술적 의사결정

| 결정 | 이유 | 감수한 점 |
| --- | --- | --- |
| 등록하지 않은 경로는 모두 거부 ([`ApiSecurity`](src/main/java/kr/co/mycheongyak/common/security/ApiSecurity.java)) | 실수로 열린 경로가 생기지 않게 함 | 새 API를 등록하지 않으면 404 ([해결 순서](docs/LEARNING_GUIDE.md#8-새-api-체크리스트와-404-문제-해결)) |
| 미구현 API는 빈 200 대신 501 | 가짜 성공을 완료로 오해하지 않게 함 | 개발 프로필에서만 노출하는 별도 규칙 필요 |
| 다른 공고의 공급·주택형 참조를 복합 FK로 차단 | 애플리케이션 버그가 있어도 DB에서 정합성 유지 | 하위 테이블마다 `announcement_id` 보유 |
| Flyway 자동 적용은 `local`과 테스트에서만 | 공용 DB가 개인 브랜치의 스키마로 바뀌지 않게 함 | 공용 DB는 담당자가 별도 적용 |

## 트러블슈팅 기록

| 문제 | 원인 | 해결 |
| --- | --- | --- |
| 서로 다른 설정 실수가 모두 `'url' must start with "jdbc"`로 보임 ([#48](https://github.com/kt-techup-back1/my-cheongyak/issues/48)) | 값 없는 `${DATABASE_URL}`이 글자 그대로 접속 주소가 됨 | DB 연결 전에 설정을 검사하고 원인과 해결법을 안내 |
| 거절 응답이 JSON 대신 빈 403 | Spring Security가 `/error` 내부 전달까지 차단 | ERROR 디스패치인 `/error`만 허용 |
| 줄 커버리지 90%인데 일부러 넣은 결함 8개 중 6개를 놓침 | 코드를 실행만 하고 결과를 충분히 검증하지 않음 | 검증을 보강해 8개 모두 감지 ([기록](docs/LEARNING_GUIDE.md#7-테스트-작성과-실행)) |
| DB 초기화 중인데 준비 완료로 판정될 수 있음 | 초기화용 임시 서버는 TCP를 열지 않는데 상태 검사가 이를 구분하지 못함 | `pg_isready -h 127.0.0.1`로 TCP 확인 ([compose.yaml](compose.yaml)) |

<!-- 갱신 위치: 새 항목은 이슈·PR·테스트로 확인할 수 있는 것만 추가합니다. -->

## 팀

| 이름 | GitHub | 팀 역할 | 담당 영역 |
| --- | --- | --- | --- |
| 강영훈 | [kyhdudgns113](https://github.com/kyhdudgns113) | 팀장 | 청약홈·LH·잔여세대 공고 수집, 수동 수집, 정정·취소 처리 |
| 김한욱 | [1wxxk](https://github.com/1wxxk) | 부팀장 | 공통 기반·DB·보안, 회원 인증·계정, 생활환경·추천, 프론트엔드, CI/통합 |
| 김동윤 | [Dy-990221](https://github.com/Dy-990221) | 팀원 | 공고 목록·상세 조회, 지도 핀, 필요 자금 계산, 대시보드 |
| 심민승 | [minseung0521](https://github.com/minseung0521) | 문서 관리 | 비회원 임시 입력, 회원 프로필·이관, 관심 공고, 알림·이메일, 캘린더 |
| 박상민 | [Sara03C](https://github.com/Sara03C) | 회의록 | 청약 법령 규칙, 유형별 자격·배우자 명의·가점 분석 |

작업별 시작 파일과 리뷰어는 [팀 개발 준비](docs/TEAM_PREPARATION.md#스켈레톤-기준-시작점), 현재 진행 상황은 [Issues](https://github.com/kt-techup-back1/my-cheongyak/issues)에서 확인합니다.

## 협업 방식

```text
이슈 → 작업 브랜치(타입/도메인/이슈번호-작업명) → PR(develop) → CI·리뷰 → Squash merge
```

- 기본 브랜치는 `develop`, 발표용은 `main`입니다. 두 브랜치에는 직접 push하지 않습니다.
- 커밋·PR 제목은 `타입: 요약` 형식의 한국어로 쓰고 PR 본문에 `Closes #이슈번호`를 적습니다.
- 일정과 작업 상태는 조직의 GitHub Projects `마이청약 개발 보드`(팀 비공개)에서 관리합니다.
- 자세한 규칙은 [협업 가이드](docs/GUIDE.md), AI 에이전트 공통 지침은 [AGENTS.md](AGENTS.md)를 따릅니다.
- 보안 취약점은 공개 이슈 대신 [보안 정책](SECURITY.md)의 비공개 신고를 이용해 주세요.

## 문서

처음 참여한다면 **개발 환경 설정 → 학습 가이드 → 담당 작업** 순서로 읽으세요.

| 구분 | 알고 싶은 것 | 문서 |
| --- | --- | --- |
| 시작 | 실행·설정·오류 해결 | [개발 환경 설정](docs/LOCAL_SETUP.md) |
| 시작 | 코드 구조, 테스트, 새 API, DB 변경 (비전공자용) | [학습 가이드](docs/LEARNING_GUIDE.md) |
| 화면 | 프론트엔드 실행·API 매핑·시연 | [프론트엔드 안내](frontend/README.md) |
| 협업 | 담당 작업·시작점·공용 표본 | [팀 개발 준비](docs/TEAM_PREPARATION.md) |
| 협업 | 브랜치·PR·리뷰 규칙 | [협업 가이드](docs/GUIDE.md) |
| 운영 | 테스트·품질 게이트·CI/CD, 개발 보드 자동화 | [CI/CD 운영 기준](docs/CI_CD.md) |
| 품질 | 중간 발표 이후 코드 안전장치 계획과 점검 결과 | [코드 안전장치 개선 계획](docs/POST_MIDTERM_CODE_SAFETY.md), [점검 결과(12/18)](docs/CODE_SAFETY_AUDIT_2026-12-18.md) |
| 설계 | 기획·요구사항·ERD·보안·청약 규칙, 제출 일정 | [산출물 안내](산출물/README.md) |
| 설계 | 전체 MVP 44개 API 구현 명세·인수 기준 및 후속 로드맵 | [MVP 구현·인수 기준](산출물/02_설계문서/07_MVP_구현명세_및_인수기준.md), [후속 로드맵·품질 검증](산출물/02_설계문서/08_후속_개선_로드맵_및_품질_검증_체계.md) |
| 설계 | API 계약 | [첫 통합 7개](산출물/02_설계문서/openapi-first-integration.yaml), [전체 MVP 44개](산출물/02_설계문서/openapi.yaml) |
| 설계 | 설계 문서를 웹에서 탐색 | [개발자 포털](https://1wxxk.pages.dev/my-cheongyak/) (특정 시점의 사본이며 원본은 이 저장소) |
| 조사 | 외부 API 최신 검증과 연동 권장안 | [MVP 외부 API 검증](docs/MVP_EXTERNAL_API_RESEARCH.md) |
| 조사(보관) | 외부 데이터 사전 조사(11/25) | [데이터 API PoC](research/data-api-poc/README.md) |
