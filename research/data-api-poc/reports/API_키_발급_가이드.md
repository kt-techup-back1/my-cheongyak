# API 키 발급 가이드

2026-11-25 기준. 검증 폴더에서 `.env.example`을 `.env`로 복사하고 해당 이름에 값을 입력합니다. 환경변수에 값이 이미 있으면 그 값이 우선합니다.

## 1. 공공데이터포털 일반 인증키

1. 공공데이터포털에 로그인합니다. 아래 서비스 상세 페이지마다 **활용신청**을 누릅니다. 활용 목적에는 예를 들어 ‘청약 공고·주택형·공공임대 공고 데이터 확보 가능성을 확인하는 교육 프로젝트 PoC’라고 씁니다.
2. 마이페이지 → 오픈 API → 개발계정에서 서비스별 승인 상태를 확인합니다. 활용신청 상세의 **일반 인증키 (Decoding)** 값을 `DATA_GO_SERVICE_KEY`에 입력합니다. 같은 계정의 일반 인증키를 사용해도 승인 범위는 서비스별로 달라집니다. 요청을 보낼 때 Python이 URL 인코딩합니다.
3. 개발계정이 승인된 뒤 아래 명령으로 확인합니다. HTTP 401/403이 나오면 승인 상태, 키 종류, 호출 경로를 확인합니다. 본문 성공 여부와 실제 데이터 행도 확인합니다.

| 서비스 | 활용신청 | 포털에 표기된 개발계정 신청 가능 트래픽 | 승인 |
|---|---|---:|---|
| 청약홈 분양·주택형 P0 | [15098547](https://www.data.go.kr/data/15098547/openapi.do) | 40,000 | 개발 자동 · 운영 심의 |
| 마이홈 공공임대 P0 | [15108420](https://www.data.go.kr/data/15108420/openapi.do) | 1,000 | 개발·운영 자동 |
| LH 공고 P1 | [15058530](https://www.data.go.kr/data/15058530/openapi.do) | 10,000 | 개발·운영 자동 |
| 청약홈 경쟁률·가점 P2 | [15098905](https://www.data.go.kr/data/15098905/openapi.do) | 40,000 | 개발 자동 · 운영 심의 |
| 아파트 매매 실거래 P2 | [15126469](https://www.data.go.kr/data/15126469/openapi.do) | 10,000 | 개발·운영 자동 |
| 상가정보 API 대안 | [15012005](https://www.data.go.kr/data/15012005/openapi.do) | 10,000 | 파일 PoC에는 불필요 |
| 병의원 API 대안 | [15000736](https://www.data.go.kr/data/15000736/openapi.do) | 신청 상세 확인 | HIRA 파일 PoC에는 불필요 |

개발 트래픽 표시값의 적용 기간, 실제 잔여량, 개발/운영 승인 상태는 마이페이지에서도 확인합니다. 학교·철도·상가·버스·공원·HIRA 공개 파일 검증에는 이 키가 필요 없습니다.

## 2. 카카오 REST API 키

1. 카카오 Developers에 로그인하고 **내 애플리케이션**에서 앱을 만듭니다.
2. 앱 설정의 **앱 키**에서 **REST API 키**를 복사합니다. 제품 설정의 카카오맵에서 사용을 활성화합니다.
3. `KAKAO_REST_API_KEY`에 입력합니다. Python은 `Authorization: KakaoAK …` 헤더에 넣습니다.
4. 카카오맵은 계정에서 첫 번째로 활성화한 앱에 무료 쿼터가 적용됩니다. 콘솔에서 테스트 앱의 사용량과 과금 여부를 확인합니다. 주소와 도보는 같은 REST 키를 사용합니다. [내 애플리케이션](https://developers.kakao.com/console/app) · [활성화와 이용 정책](https://developers.kakao.com/docs/ko/kakaomap/common) · [쿼터와 요금](https://developers.kakao.com/docs/ko/getting-started/quota)

## 3. 비교용 지도 API

| 서비스 | 발급 및 확인 | 입력 |
|---|---|---|
| VWorld 주소 좌표 | 회원가입 → 오픈 API → 인증키 발급. 서비스 정보와 등록 도메인의 적용 조건을 확인합니다. 계정별 할당량, 서버 호출 등록 방식, 좌표 저장 가능 범위는 발급 화면이나 기관에 확인합니다. [오픈 API](https://www.vworld.kr/v4po_openapi_s001.do) · [제공기관 코드 예제](https://github.com/V-world/V-world_API_sample) | `VWORLD_API_KEY`, 필요한 경우 `VWORLD_DOMAIN` |
| TMAP 보행자 경로 | TMAP API에서 앱을 등록하고 보행자 경로가 포함된 플랜과 발급된 App Key를 확인합니다. 제공처 약관에는 경로안내 일 1,000건과 저장 후 24시간 이상 사용 불가가 표시됩니다. 플랜별 적용량과 유료 단가는 신청 시 확인합니다. [TMAP API](https://tmapapi.tmapmobility.com/) · [보행자 명세](https://tmap-skopenapi.readme.io/reference/보행자-경로안내) · [이용약관](https://tmapapi.tmapmobility.com/terms.html) | `TMAP_APP_KEY` |

```powershell
Copy-Item .env.example .env
python -m scripts.live --as-of 2026-11-25
python -m scripts.live --as-of 2026-11-25 --geo --walk
```

`Copy-Item`은 첫 설정에서 실행합니다. `--geo --walk`는 각각 공급자당 주소 최대 30회, 경로 최대 5회를 호출합니다. 키는 채팅, Git, 스크린샷에 공유하지 않습니다. 실행 결과 경로와 형식은 [README](../README.md)에 있습니다.

## 4. 네이버 클라우드 Maps 비교

NCP 콘솔 → Maps → Application의 인증 정보에서 **API Key ID**와 **API Key**를 확인합니다. 앱에 Geocoding이 활성화되어 있어야 합니다. 두 값을 각각 NAVER_MAPS_API_KEY_ID와 NAVER_MAPS_API_KEY에 저장합니다. 확인한 무료 잔여량 범위에서 python -m scripts.naver_maps --limit 30을 실행합니다. 네이버 Developers 검색·API HUB 인증과는 별도입니다. 공식 Maps Directions는 차량 경로이며 도보 비교에는 사용하지 않습니다. [NCP 콘솔](https://console.ncloud.com/) · [Maps 인증](https://api.ncloud-docs.com/docs/application-maps-overview) · [Geocoding](https://api.ncloud-docs.com/docs/application-maps-geocoding)

## 5. NAVER API HUB 지역 검색

NCP 콘솔 → Application Services → NAVER API HUB → Application → 인증 정보에서 같은 앱의 **Client ID**와 **Client Secret**을 각각 NAVER_HUB_CLIENT_ID, NAVER_HUB_CLIENT_SECRET에 입력합니다. 앱에서 Search API 사용을 선택합니다. Maps와 HUB에서 헤더 이름은 같고 API 호스트와 발급 앱이 다릅니다. python -m scripts.naver_hub를 실행합니다. 처음 받은 401 Authentication Failed는 같은 HUB 앱 키 쌍을 맞춘 뒤 HTTP 200으로 해결했습니다. Maps는 별도 Maps 키로 주소 30건을 실행했습니다. [HUB 앱](https://guide.ncloud-docs.com/docs/apihub-application) · [지역 검색](https://api.ncloud-docs.com/docs/naver-api-hub-search-local)
