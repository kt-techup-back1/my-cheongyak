# 마이청약 k6 핵심 조회 API 부하 테스트 (`#212`)

공고 목록(`GET /api/v1/announcements`), 공고 상세(`GET /api/v1/announcements/{id}`), 맞춤 검색(`POST /api/v1/recommendations`)의 성능을 격리된 Docker 환경(`colima-ci`)에서 측정하기 위한 스크립트와 구성입니다.

## 안전 원칙

- **격리 VM 고정**: `run.sh`는 `DOCKER_HOST=unix:///Users/wxxk/.colima/ci/docker.sock`을 강제하고 `docker info --format '{{.Name}}'`이 `colima-ci`인지 확인합니다.
- **대상 주소 가드**: `lib/guard.js`는 `http://127.0.0.1:<port>`와 `http://localhost:<port>`만 허용하며, 공개 서비스 포트(`24180`)와 외부 도메인은 실행 전에 즉시 차단합니다.
- **합성 데이터**: 공개 DB·백업을 복사하지 않고 `seed.sql`의 고정 시드(`setseed(0.212)`)로 1,200건(1x)과 12,000건(10x) 합성 공고를 생성합니다.
- **외부 호출 차단**: 청약홈·LH·카카오·Resend 키를 비우고 도보 캐시를 꺼서 외부 API 호출을 막습니다.
- **요청 제한 구분**:
  - 조회 성능 측정을 위해 테스트 Compose 환경 설정(`SPRING_APPLICATION_JSON`)으로만 IP별 요청 제한(`global`, `read`, `write`, `recommendation`)을 상향합니다. 제품 코드와 기본값은 바꾸지 않습니다.
  - 맞춤 검색의 서버 전체 동시 처리 상한(`max-concurrent-analyses: 3`)은 기본값을 유지하며, `recommend-load.js`가 상한 초과 `429`를 서버 오류(`5xx`)와 분리 집계합니다.

## 구성 파일

| 파일 | 역할 |
| --- | --- |
| `compose.yaml` | `mc-perf-212` 격리 Compose (앱 1GB / 1.25 CPU + `JAVA_TOOL_OPTIONS`, DB 512MB / 0.75 CPU + `pg_stat_statements`) |
| `seed.sql` | 고정 시드(`0.212`) 합성 데이터 생성 및 분포 요약 출력 |
| `lib/guard.js` | 로컬호스트 전용 가드, 공개 포트 차단, 합성 비회원 답변 |
| `smoke.js` | 공고 목록(전체·지역·깊은 페이지)·상세·맞춤 검색 정상 응답 및 `districtCode` 501 확인 |
| `read-load.js` | 공고 목록·상세 혼합 부하 측정 (상태 코드 + JSON 본문 핵심 필드 검증) |
| `recommend-load.js` | 맞춤 검색 부하 측정 (비회원 답변 쿠키 자동 생성, `200`/`429`/`5xx` 분리 집계) |
| `run.sh` | 빌드·기동·시딩·측정·느린 쿼리 조회·정리 일괄 진입 스크립트 |

## 실행 방법

```bash
# 1) 격리 DB·앱 빌드 및 기동 (colima-ci, 포트 127.0.0.1:24280)
./perf/k6/run.sh up

# 2) 합성 데이터 적재 (1,200건 또는 12,000건)
./perf/k6/run.sh seed 1200

# 3) 짧은 smoke 검증
./perf/k6/run.sh smoke

# 4) 공고 목록·상세 부하 측정 (예: 20 VU, 60초)
./perf/k6/run.sh read 20 60s .local/logs/perf-212/read-1200-r1.json

# 5) 맞춤 검색 부하 측정 (예: 상한 내 3 VU / 상한 초과 6 VU, 60초)
./perf/k6/run.sh recommend 3 60s mixed .local/logs/perf-212/rec-1200-vu3-r1.json
./perf/k6/run.sh recommend 6 60s mixed .local/logs/perf-212/rec-1200-vu6-r1.json

# 6) 느린 쿼리·컨테이너 자원 확인
./perf/k6/run.sh slow-queries
./perf/k6/run.sh stats

# 7) 격리 자원 정리 (mc-perf-212만 제거)
./perf/k6/run.sh down
```
