# 마이청약 MVP 외부 API 검증 및 연동 권장안

초기 검증 2026-12-09 · 최신 실호출·벤치마크 2026-12-15 KST · 범위 서울·경기 P0 FR-01~14 · [이슈 #33](https://github.com/kt-techup-back1/my-cheongyak/issues/33)

이전 조사(11/25)는 [데이터 실증 보고서](../research/data-api-poc/reports/회의_공유용_최종_보고서.md)와 [사전 조사 보고서](../research/마이청약_데이터_API_조사.md)에 남아 있습니다. 연동 여부 판단은 이 문서의 최신 검증을 기준으로 합니다.

**첫 통합은 청약홈 APT 공고·주택형과 검수된 민영 일반공급 조건으로 착수할 수 있습니다.** 전체 MVP의 지도는 카카오 웹 지도·로컬·도보, 시설 DB는 이용허락을 확인한 공공파일, 로그인은 카카오 OAuth, 이메일은 Resend를 권장합니다. TMAP은 도보 대체 후보입니다. 팀 앱 권한, 시설 운영 상태·출입구, 메일 실제 수신, 공고 정정·취소는 운영 인수에 남아 있습니다.

## 기능별 연동

| 기능 | 권장 원천 및 확인 범위 | 남은 조건 또는 대안 |
| --- | --- | --- |
| FR-01 회원·인증 | 카카오 OAuth는 개인 PoC의 인가·토큰·고유 ID·로그아웃 성공. Resend 발송 접수 200, 상태 조회 401 | 팀 앱과 발신 도메인에서 실제 수신. 개발은 Fake/로컬 SMTP |
| FR-02 프로필·선호 | 자기신고와 내부 저장, 외부 호출 없음 | 미입력·미확인·0을 구분 |
| FR-03 공고 수집 | 청약홈 APT + 마이홈 임대 + **LH 3종 API(핵심 MVP 포함)** | LH 3종으로 마이홈 결측 위치 텍스트 78.4%(도로명 5.2%·동+건물 66.0%·읍면동 7.2%, 공식 `houseSn` 복구 0%)·세대수 76.2% 복구, 청약홈 중복 15건 제외 순신규 39건 확보. 보증금·월임대료 복구 0%(첨부문서 분석 `#203` 후순위). SH·GH·지자체 전체 수집률은 동일 기간 공식 목록 전수 대조 전 `미측정`(`#207` 심화 검증) |
| FR-04 공고·캘린더 | 수집한 공고·원문·공급·날짜의 내부 조회 | 일정·공급 누락은 근거와 함께 표시 |
| FR-05 자격 | 공식 법령과 공고, 사용자 자기신고 | 첫 통합은 검수한 민영 일반공급 조건, 종합은 NEEDS_REVIEW |
| FR-06 순위·가점 | 공고별 순위·지역·예치금, 법령상 가점 항목 | 과거 당첨가점·경쟁률은 P1 참고값 |
| FR-07 관심 공고 | 내부 공고 ID 및 사용자가 기록한 신청 상태 | 실제 신청·당첨 상태 연동은 범위 밖 |
| FR-08 알림 | 수집 일정 및 회원 설정, 인앱 내부 처리, 이메일 Resend | 발송 접수·수신·실패 구분. 정정 시 미발송 일정 재예약 |
| FR-09 자금 | 원천 분양·임대 가격과 공식 정책 기반 예상치 | 계약금·시점은 공고 원문. LTV·상한은 적용일·대상·예외를 검수 |
| FR-10 생활환경 | 카카오 지도·로컬/도보, 공개 시설 파일 | 상세 출입구와 운영 상태, 장기 보관 조건 확인 |
| FR-11 맞춤 탐색 | 내부 지역·자격 및 평가한 도보 경로 | 제한한 공고·시설에서 실제 거리와 시간 계산. 평가 범위와 미확인 표시 |
| FR-12 대시보드 | 내부 후보·가점·일정·관심·입력 상태 | 원본 조회와 집계 일치, 비회원 접근 제어 |
| FR-13 신청 안내 | 공식 모집공고·기관 신청 페이지 | 공고별 절차와 서류는 최신 원문 확인 |
| FR-14 목록·지도 | FR-04와 FR-10의 공통 결과 | 동일 필터, 수동 영역 재검색, 모바일 전환 시 상태 유지 |

## 공고 데이터와 매핑

청약홈 APT 200 응답의 전체 표기 2,971공고·15,169모델은 전국 기준입니다. 임대 245행·서울경기 고유 16공고는 마이홈의 같은 날짜 관측입니다. 35공고·101모델의 개발 표본은 민영 APT 13, 공공분양 7, 무순위·잔여 4, 행복 2, 국민임대 1, 매입 2, 오피스텔·도시형 4, 전세임대 2입니다. APT 20공고·81모델·81일반공급 연결만 기존 임시 DB 적재로 확인했습니다. 공고별 공급·가격·정정 검증은 [#39](https://github.com/kt-techup-back1/my-cheongyak/issues/39)와 연결합니다.

| 원천 | 매핑과 확인 항목 |
| --- | --- |
| 청약홈 APT 공고 | `HOUSE_MANAGE_NO + PBLANC_NO`를 문자열로 보존해 ANNOUNCEMENT 원천 키로 사용. `HOUSE_DTL_SECD`로 민영·국민 분류. `HSSPLY_ADRES` 원문 주소, `PBLANC_URL` 원문 링크 |
| 청약홈 주택형 | `MODEL_NO`를 공고 안의 모델 키로 사용. `HOUSE_TY`는 원문과 형식을 대조 후 전용면적 후보로 사용하고 `SUPLY_AR`는 공급면적으로 취급. `LTTOT_TOP_AMOUNT`는 단위 검증 후 원으로 변환. `SUPLY_HSHLDCO` 등 유형별 수량과 특별공급 총계 분리 |
| 청약홈 일정·상태 | 접수 슬롯과 발표·계약 날짜를 ANNOUNCEMENT_SCHEDULE로 조립. 날짜 정정 시 슬롯 ID 유지. `matchCount`로 필터 기대 건수 확인. 부분 수집은 기존 상태 유지, 전체 취소에는 공식 근거 필요 |
| 마이홈 공고·공급 | `pblancId,houseSn,brtcNm,signguNm,fullAdres,beginDe,endDe,url,pcUrl`. 기존 347행에서 `pblancId+houseSn` 키 초과행 92, 완전히 같은 행 0. 지역 단위를 유지. `beforePblancId`는 정정 계보, `rentGtn,mtRntchrg`의 0과 주소 공란은 원문 검수 전 미확인 |
| 공고별 자격·자금 | 규칙 적용일·공식 출처·공고 지문을 관리. 최신 정정으로 지문이 바뀌면 재검수. 예상 대출 계산에 필요한 정책 근거가 빠지면 사용자 가정 또는 미확인 표시 |

[현행 ERD](../산출물/02_설계문서/02_ERD_스키마정의서.md) · [MVP 정의서](../산출물/02_설계문서/04_MVP_기능정의서.md) · [청약 규칙](../산출물/02_설계문서/06_청약규칙.md) · [청약홈](https://www.data.go.kr/data/15098547/openapi.do) · [마이홈](https://www.data.go.kr/data/15108420/openapi.do) · [LH API](https://www.data.go.kr/data/15058530/openapi.do) · [SH 공고](https://housing.seoul.go.kr/site/main/sh/publicLease/list) · [주택공급 규칙](https://www.law.go.kr/LSW/lsInfoP.do?lsId=008243) · [금융위 감독규정 LTV 기준](https://www.law.go.kr/LSW/flDownload.do?flSeq=169824033#page=4)

## 시설과 도보

서울 문래·경기 판교 인근 각 한 지점에서 반경 1.5km, 검색어당 첫 5건을 조회했습니다. 26건의 기본 검색은 모두 200이었고, 버스정류장만 두 지점에서 각각 빈 응답이었습니다. 좌표·분류 후보를 확인했으며 정확한 출입구와 최신 운영 상태는 별도 검수가 필요합니다.

| 시설 | 카카오 결과 서울/경기 | 시설 DB 또는 확인 대안 |
| --- | --- | --- |
| 지하철역 | SW8 5/5 | [서울 역 좌표](https://www.data.go.kr/data/15171250/fileData.do), 경기 범위·환승 중복·출입구 검수 |
| 버스정류장 | 키워드 0/0 | [TAGO](https://www.data.go.kr/data/15067528/fileData.do), 도시코드+정류장번호·좌표·수집일 |
| 편의점 | CS2 5/5 | [상권 파일](https://www.data.go.kr/data/15083033/fileData.do) G20405 |
| 마트·슈퍼마켓 | 키워드 5/5 | [상권 파일](https://www.data.go.kr/data/15083033/fileData.do) G20404, 일반 마트 분류 검수 |
| 대형마트 | MT1 5/5 | [대규모점포 표준](https://www.data.go.kr/data/15045013/standard.do), 업태·운영 상태. 경기 API 표본 검증, 서울 범위 확인 필요 |
| 병원·의원·약국 | HP8·의원·PM9 각각 5/5 | [HIRA 파일](https://www.data.go.kr/data/15051059/fileData.do), 요양기관 키·종별·좌표 |
| 어린이집·유치원 | 각 키워드 5/5 | [어린이집 표준](https://www.data.go.kr/data/15013108/standard.do)·[유치원 공시](https://www.data.go.kr/data/15020786/openapi.do), 운영·지역 범위와 공시 데이터 변경금지 조건 검토 |
| 초등학교 | 키워드 5/5 | [학교 표준](https://www.data.go.kr/data/15021148/standard.do), 학교 ID·학교급·운영상태 |
| 헬스장 | 키워드 5/5 | [상권 파일](https://www.data.go.kr/data/15083033/fileData.do) R10307 |
| 공원 | 키워드 5/5 | [공원 표준](https://www.data.go.kr/data/15012890/standard.do), 관리번호·좌표·기준일, 중복과 진입점 확인 |

카카오와 TMAP은 같은 출발·도착점 4쌍에 각각 4/4 양수 거리(m)·시간(초)을 반환했습니다. 두 곳 모두 2쌍은 600초 이내, 2쌍은 초과로 일치했습니다. 편의점 페이지 1·2는 각 5건으로 ID 교집합 0이었고, 별도 빈 검색은 200/0건, 범위 밖 페이지와 필수 도보 입력 누락은 400이었습니다. 12월 9일 09:53 KST 최종 요청은 총 40건으로 시설 26, 페이지 2, 빈·오류 2, 도보 9, LH 1건입니다.

직선거리는 후보 축소에만 사용합니다. 실제 경로가 600초 이내면 충족, 600초 초과면 미충족, 유효 응답이 없거나 후보 평가가 불충분하면 미확인으로 처리합니다. 네이버 지도·지오코딩은 비교 검증을 마쳤고 Maps Directions는 자동차 목적입니다. VWorld 지오코딩은 보조 후보입니다. 장기 저장은 파일별 라이선스를 확인한 공공 좌표부터 적용합니다. 상용 좌표·장소·경로의 상시 보관과 지도 간 혼용은 계약을 확인할 때까지 유보합니다.

[카카오맵 REST 및 도보](https://developers.kakao.com/docs/ko/kakaomap/rest-api) · [카카오맵 이용 정책](https://developers.kakao.com/docs/ko/kakaomap/common) · [TMAP 보행자](https://tmap-skopenapi.readme.io/reference/보행자-경로안내) · [TMAP 약관](https://tmapapi.tmapmobility.com/terms.html) · [네이버 자동차 Directions](https://api.ncloud-docs.com/docs/ai-naver-mapsdirections-driving) · [VWorld](https://www.data.go.kr/data/15101106/openapi.do)

## 연동 재현과 비용

| 제품 | 요청 예시와 핵심 응답 | 설정 |
| --- | --- | --- |
| 청약홈 | GET `https://api.odcloud.kr/api/ApplyhomeInfoDetailSvc/v1/getAPTLttotPblancDetail?page=1&perPage=5&serviceKey=<KEY>`. 주택형은 `getAPTLttotPblancMdl`, 공고번호 조건과 `data/matchCount/currentCount` 확인 | 포털 제품별 활용신청, 개발 자동/운영 심의. 무료·개발 신청량 40,000 표기 |
| 마이홈 | GET `https://apis.data.go.kr/1613000/HWSPR02/rsdtRcritNtcList?pageNo=1&numOfRows=50&serviceKey=<KEY>`. 본문 코드와 totalCount 확인 | 공공데이터포털 승인 키, 팀 할당량 확인 |
| 카카오 | GET `https://dapi.kakao.com/v2/local/search/category.json?category_group_code=CS2&x=126.8948&y=37.5179&radius=1500&page=1&size=5&sort=distance`. 도보는 GET `https://dapi.kakao.com/v2/routing/walk`에 `start_x,start_y,end_x,end_y`, 응답 `route.properties.totalDistance,totalTime` | 서버 `Authorization: KakaoAK <REST_KEY>`, 웹 지도는 등록 도메인의 JS 키 |
| TMAP | POST `https://apis.openapi.sk.com/tmap/routes/pedestrian?version=1`, `appKey` 헤더. JSON `startX,startY,endX,endY,startName,endName,reqCoordType,resCoordType`, 좌표계 WGS84GEO. 응답 `features[0].properties.totalDistance,totalTime` | SK Open API 앱과 TMAP 상품 연결 |
| 카카오 로그인 | `https://kauth.kakao.com/oauth/authorize` → POST `/oauth/token` → GET `https://kapi.kakao.com/v2/user/me`의 `id` | 등록 콜백·state 검증, 서버 측 Client Secret, provider+subject로 식별 |
| Resend | POST `https://api.resend.com/emails`, Bearer 및 `from,to,subject,text`, 응답 `id` | 팀 발신 도메인 SPF/DKIM, 발송 권한 키, 승인된 수신함에서 인수 |

발표 규모를 일 60세션 × 3공고 × 3시설 × 1후보 + 상세 60회로 가정하면 도보 600회/일입니다. 카카오 첫 활성 앱과 TMAP Free의 각 1,000회/일 표기 한도 안입니다. 메일 40건/일·1,200건/월 가정은 Resend Free의 100건/일·3,000건/월 범위입니다. 도보 8,200회/일을 30일 호출하면 카카오에서 초과분 과금이 적용될 때 월 216만원(10원/건), TMAP Premium에서 전체 사용량 과금 시 월 270.6만원(11원/건, VAT 포함)입니다. TMAP Free는 초과 시 자동 차단됩니다. 실제 팀 앱의 일·월 한도와 상품 적용 여부를 콘솔에서 확인합니다.

[카카오 쿼터](https://developers.kakao.com/docs/ko/getting-started/quota) · [카카오 로그인 명세](https://developers.kakao.com/docs/ko/kakaologin/rest-api) · [TMAP 요금](https://openapi.sk.com/products/calc?menuSeq=5&svcSeq=4) · [Resend 발송](https://resend.com/docs/api-reference/emails/send-email) · [Resend 요금](https://resend.com/pricing)

## 서비스별 실호출 검증 (2026-12-15)

팀 키(로컬 `.env`)로 읽기 전용 PoC를 직접 호출한 결과입니다. 호출은 서비스당 수 건~수십 건이며 키·응답 원문은 문서·Git에 남기지 않았습니다. **실호출**은 오늘 호출한 사실, **기존 응답**은 11/25·12/9 기록, **문서**는 공식 문서 확인만 한 것을 뜻합니다.

| 서비스 | 상태 | 확인한 사실과 설계 영향 |
| --- | --- | --- |
| 청약홈 APT 공고·주택형 (`api.odcloud.kr`) | 실호출 검증 완료 | 공고 2,979건·주택형 15,203건. `HOUSE_MANAGE_NO+PBLANC_NO`는 최근 300건에서 중복 0이고 `PBLANC_NO`와 `HOUSE_MANAGE_NO`가 같았습니다(300/300). 날짜는 `YYYY-MM-DD`, 구분은 `HOUSE_DTL_SECD` 01 민영·03 국민, `HOUSE_SECD_NM`에 APT·신혼희망타운이 섞여 있습니다. 특별공급 접수일은 47/300건, 경기 일반접수 열은 261/300건이 빈 문자열이므로 빈 값은 미확인 처리합니다. 범위를 넘긴 페이지는 오류 없이 `data: []`입니다. 잘못된 키는 401 |
| 청약홈 경쟁률·특별공급 신청현황 | 실호출 검증 완료 | `getAPTLttotPblancCmpet`(56,702행)의 `CMPET_RATE`는 숫자가 아니라 문자열이며 미달은 `(△2)` 형태입니다. 숫자로 파싱하지 않고 원문과 함께 보관하며 경쟁률은 P1 참고값으로 유지합니다. `getAPTSpsplyReqstStus`는 지역별(해당·경기·기타) 유형별 신청 건수를 제공합니다 |
| 마이홈 임대 공고 (`HWSPR02/rsdtRcritNtcList`) | 실호출 검증 완료 | 249행. 공급유형은 매입임대 109·전세임대 64·국민임대 34·행복주택 20·영구임대 14·장기전세 4·통합공공임대 2·50년임대 2. 정정공고 16건은 모두 `beforePblancId`가 같은 응답 안의 원본을 가리키며 2단계 이상 연쇄는 없습니다. **정정되어도 원본이 `일반공고`로 계속 남으므로** 정정본이 있는 원본은 대체된 것으로 표시해야 합니다. `pblancId+houseSn`은 고유하지 않습니다(14개 키가 지역별 여러 행. 예: 한 공고가 대전·천안·논산 9행). 지역 단위 키가 필요합니다. 빈 값: 주소 170, 시군구 71, 총세대수 50. `rentGtn`은 170행이 0이므로 매입·전세임대의 0은 미확인입니다. 숫자 필드는 정수, `totalCount`는 문자열입니다. 시도명은 현행 명칭(예: 전남광주통합특별시)이므로 지역 코드 매핑 표를 별도 관리해야 합니다. 잘못된 키는 HTTP 403, 범위 밖 페이지는 200과 빈 `item` |
| LH 공고 3종 API (`lhLeaseNoticeInfo1` · `lhLeaseNoticeDtlInfo1` · `lhLeaseNoticeSplInfo1`) | **실호출 검증 완료 (핵심 MVP 포함 · #178·#189)** | 3종 모두 **HTTP 200 JSON** 검증 완료. 2026-12-15 서울·경기 3원천(청약홈·마이홈·LH) 실측: 마이홈 117행(고유 22건) 중 21건(95.5%)의 `url`에 LH `panId`가 포함되며, 기간 확장 조회로 17/22건(107/117행, 91.5%) 1:1 매칭. **① 주소 vs 주택 식별자 분리 측정(마이홈 결측 97행 기준)**: 위치 텍스트 전체 확보 `76/97(78.4%)` — 세부: **정확한 도로명 주소 `5/97(5.2%)`**(`SBD_LGO_ADR`), **동+건물명 표기 `64/97(66.0%)`**(`DNG_HS_ADR`, 키워드 지오코딩 후보), **읍면동 단위만 `7/97(7.2%)`**, 미확보 `21/97(21.6%)`. 반면 **실제 공식 주택 식별자(`houseSn`/주택코드) 복구율은 `0/97(0%)`**(LH `dsList01`/`dsList02`에 대응 코드 없음, 합성 키로 내부 식별). 세대수는 89.7%→21.4%(80/105행, 76.2% 복구), **보증금·월임대료 복구율은 0%**(`"공고문 참조"` 또는 필드 부재). **② LH 단독 54건 vs 청약홈 중복 실측**: 마이홈에 없는 LH 주거 54건(`가정어린이집` 2 제외) 중 **15건(공공분양/신혼희망 원본 10 + LH `[정정공고]` 5)은 청약홈 APT(`HOUSE_DTL_SECD=03`)와 중복**이므로 기존 청약홈 행에 `lh_pan_id`로 연결해 중복을 막고, **실제 순신규 확보량은 39건**(임대 32 + LH 자체 무순위/잔여·오피스텔 7)입니다. 매칭 17건 첨부 분포는 `.hwpx` 17/17(100%), `.pdf` 17/17(100%), `.xlsx` 6/17(35.3%), `.hwp` 1/17(5.9%)입니다. 통합·3원천 중복 방지·증분 정책은 [07 §4·§5](../산출물/02_설계문서/07_MVP_구현명세_및_인수기준.md#4-운영-전-설계-검증과-경계) 참조 |
| 국가법령정보 API (`law.go.kr/DRF`, `OC=mycheongyak`) | 실호출 검증 완료 (개정 감지 P1) | `lawSearch.do`(`target=law`/`eflaw`/`admrul`)와 `lawService.do` 모두 **HTTP 200 JSON** 검증 완료. `주택공급에 관한 규칙`(현행 `20261124`·시행예정 `20271125`·연혁 `MST=286965`)과 `공공주택 특별법 시행규칙`(`MST=291921`)의 조문 110개·부칙·별표 텍스트까지 조회됩니다. 단 `target=eflaw`에 과거 시행일(`efYd=20260615`)을 넣으면 HTTP 200 `{}`를 반환하므로 과거 연혁은 `MST`로 조회합니다. 법령 개정 감지·조문 diff·관리자 검토 알림(P1)에 활용하되, 미검증 규칙의 자동 운영 반영은 금지합니다 |
| 청약홈 오피스텔·도시형 / 잔여세대 (`getUrbtyOfctl*` · `getRemndr*` · `getOPT*`) | `getUrbtyOfctl*`·`getRemndr*` 실호출 검증 완료. 잔여세대(`getRemndr*` 무순위 사후 `HOUSE_SECD=04`·불법행위 재공급 `06`, `getOPT*` 임의공급)는 **핵심 MVP 포함**(2026-12-15 결정 D2, `#209`). `getOPT*`는 [공공데이터포털 공식 명세](https://www.data.go.kr/data/15098547/openapi.do)만 확인했으며 실호출은 `#209` 착수 시 확인. 두 잔여세대 API는 지역명 조건이 없어 응답의 `SUBSCRPT_AREA_CODE_NM`으로 서울·경기를 거름. 오피스텔·도시형은 P1 확장 | 기존 `DATA_GO_SERVICE_KEY`로 목록·주택형 모두 **HTTP 200 JSON** 확인. `getUrbtyOfctlLttotPblancDetail`의 `HOUSE_DTL_SECD`(`02` 오피스텔 등)로 `OFFICETEL_URBAN` 내부 법적 분류를 분리하고, `Mdl`에서 `EXCLUSE_AR`·`SUBSCRPT_REQST_AMOUNT`·`SUPLY_AMOUNT`를 제공합니다 |
| 버스정류소 (`BusSttnInfoInqireService` · `BusStop`) | 부분 검증 (파일 적재 유지) | TAGO `BusSttnInfoInqireService`는 **HTTP 200 JSON**이나 경기도(판교 3건)만 반환하고 서울(문래)은 0건입니다. 구 `tn_pubr_public_bus_sttn_api`는 400(폐기), `1613000/BusStop/getBusStop`은 403(미신청)입니다. MVP `facility` 테이블은 서울·경기를 모두 포함하는 **전국버스정류소표준데이터 CSV 파일(`15067528`)** 적재를 유지합니다 |
| 주택금융상품정보 (`1160100/GetHousFinGdsInfoService`) | 실호출 검증 완료 (도입 제외) | **HTTP 200 JSON**(`totalCount=132`)이나 1982~2000년대 포함 상품명·유동화 분류·판매기간 메타목록뿐이며 FR-09에 필요한 **LTV·한도·금리·소득 요건이 전혀 없어 도입 제외**합니다(`finance_policy` 공식 출처 검수 등록 유지). HF `rent-loan-rate-info`는 403 미신청 |
| 아파트 매매·전월세 실거래가 (`RTMSDataSvcAptTrade` · `AptRent`) | 실호출 검증 완료 (P2 향후 확장) | 매매 기본(`AptTrade`)·전월세(`AptRent`) 모두 **HTTP 200 XML** 확인(`AptTradeDev`는 403 미신청). 제53조 소형저가 판정은 실거래가가 아닌 공동주택 공시가격 기준이므로 자격 분석에 쓰지 않고, 분양가 대비 시세 참고용 **P2 확장 후보**로 유지합니다 |
| 카카오 로컬 | 실호출 검증 완료 | 카테고리 검색 `size`≤15, `radius`≤20,000m(초과 시 400). 문래 반경 1.5km 편의점은 `total_count` 196이지만 `pageable_count` 45라 **최대 45건까지만 조회**됩니다. 페이지 간 ID 중복은 0. `버스정류장` 키워드는 0건이어서 버스정류장은 공공 시설 파일이 필요합니다. 주소 검색은 청약홈 `HSSPLY_ADRES` 원문 20건 중 5건이 0건이라 지번·번지·'일원' 같은 표현 정규화와 키워드 검색 대체 경로가 필요합니다. 잘못된 키는 401 |
| 도보 경로 | 실호출 검증 완료 (기본 공급자: 카카오 확정) | 카카오 `GET /v2/routing/walk`(`KAKAO_WALK`)를 기본 공급자로 확정합니다(문래역 인근 673m·693초, 단계별 안내 포함). 일 무료 쿼터는 개발자 계정 기준 **첫 활성화 앱 1개에 1,000건/일**(도보·대중교통·자전거 공통, 초과 시 비즈월렛 미연동이면 429 차단). 2026-12-22 2차 멘토링 피드백 반영 결정에 따라 **비상업·비공개 프로젝트 단계(로컬·개발·시연용 운영 배포 포함, 대국민 실서비스 제외)**에서는 `walking_route_cache` TTL 만료 기반 DB 캐시를 허용합니다(`my-cheongyak.walking.cache-enabled` 설정으로 제어하며, 대국민 실서비스 공개 전환 시에는 약관 재확인 또는 `false` 전환 필수). 직선거리 사전 필터는 FR-11(도보 10분 판정, `>1,000m` 제외)과 FR-10(1,500m 내 사용자 선택 시설 직접 조회)의 실제 검색 조건에 맞게 분리합니다. 장거리에서 **HTTP 200 + `status: TOO_FAR_AWAY` + 거리 0**이 반환되므로 HTTP 코드만으로 성공 판정하지 않습니다. TMAP(671m·601초, 92초 차이)은 대체 후보로만 유지하고 동일 정렬에서 공급자를 섞지 않습니다. 상세 규칙·의사코드는 [07 §5](../산출물/02_설계문서/07_MVP_구현명세_및_인수기준.md#5-외부-api-실호출-결과-기반-정규화오류-처리인수-기준) 참조 |
| 지도 렌더링 | 실호출 검증 완료 | 실제 브라우저에서 카카오 지도 SDK가 `http://localhost:8080`에서 지도 타일과 마커를 그렸습니다. `http://127.0.0.1:8080`에서는 SDK가 로드되지 않았습니다(웹 플랫폼 도메인 화이트리스트 방식). 웹 플랫폼 도메인·`SERVICE_ORIGIN`·Redirect URI·Resend 발신 도메인은 각각의 역할에 맞게 독립 설정합니다([07 §5](../산출물/02_설계문서/07_MVP_구현명세_및_인수기준.md#5-외부-api-실호출-결과-기반-정규화오류-처리인수-기준)) |
| 카카오 로그인 | 실호출 검증 완료 (`scope=openid`, 이메일 미제공 확인) | `http://localhost:8080/api/v1/auth/kakao/callback` 등록 후 실제 브라우저 로그인으로 **인가 → `state`/쿠키 검증 → 토큰 교환(HTTP 200, `access_token`·`refresh_token`·`id_token`, 만료 21,599초/5,183,999초) → `GET /v2/user/me`(HTTP 200, 정수 `id`·`connected_at`) → 인가 코드 재사용 차단(HTTP 400 `KOE320`)** 전 흐름을 검증했습니다. 현재 팀 앱은 `scope: openid`만 발급되어 `kakao_account.email`이 내려오지 않습니다(`email_present: false`). 현행 설계의 `member.email NULL` 허용 및 이메일 미보유 시 EMAIL 알림 비활성화 정책과 정확히 일치하며, 향후 비즈 앱 전환·`account_email` 동의 항목 활성화 시 같은 이메일 충돌(`LINK_PENDING`) 분기도 자동 동작합니다 |
| Resend | 실제 수신 검증 완료 (샌드박스) | 키가 `send-only`(restricted)라 도메인 조회는 401입니다. 승인된 팀 테스트 수신함으로 `onboarding@resend.dev` 발신 테스트 메일 1통 발송 시 **HTTP 200 접수 및 실제 받은편지함 수신**을 확인했습니다. 타 회원 이메일 발송을 위해 운영 전 커스텀 발신 도메인(SPF/DKIM) 인증과 `RESEND_FROM` 설정이 필요합니다 |
| 공고 원문·첨부 | 실측 벤치마크 완료 (후순위·점진 적용) | 아래 "모집공고 첨부문서 파싱 도구 비교 및 실측 벤치마크"와 [청약 판정 구현 명세](../산출물/02_설계문서/06-1_청약판정_구현명세.md) 참조 |
| 자금 계획 외부 데이터 | 공식 문서 계약 확인 | 정책 금리·대출 한도는 적용일·대상 검수 뒤 사용, 없으면 사용자 가정 또는 미확인 표시 |

오류·한도 요약: 청약홈 키 오류 401(JSON `code -4`), 마이홈·LH 키 오류 403(JSON `OpenAPI_ServiceResponse`), 카카오 키 형식 오류 401, 입력 범위 오류 400(`ValidationError`). 응답 헤더에 호출 한도 정보는 없었고, 호출 지연은 청약홈·카카오 40~120ms, 마이홈 600~800ms, TMAP 270~490ms였습니다. 장애·타임아웃·재시도·한도 초과는 운영 서비스에 부하를 주지 않도록 Mock 서버로 구현 이슈에서 검증합니다.

## 모집공고 첨부문서 파싱 도구 비교 및 실측 벤치마크 (2026-12-15)

LH 공고 첨부파일의 100%가 `.hwpx`·`.pdf`를 함께 제공하고 청약홈 공고문은 텍스트형·이미지형 PDF가 혼재하므로, **생성형 AI·LLM 없이** 서버에서 처리 가능한 오픈소스 도구를 공식 저장소·라이선스·Spring Boot(Java 21) 호환성 기준으로 비교했습니다.

### 도구 비교표 (확정 도입 정책 · 실제 검증 완료 vs 최종 도입 후보 구분)

형식별 최종 정책: **HWPX(P1 필수)** · **텍스트형 PDF(P1 필수)** · **XLSX(실제 LH 데이터 확인 후 도입 결정)** · **HWP 5.x(도입 보류, 대체 불가 공고 확인 시 재검토)** · **이미지형 PDF OCR(MVP 제외)**. 이에 따라 `hwplib` 및 OCR 의존성은 현재 구현 범위에서 제외하고, `Apache POI`는 실제 LH `.xlsx` 데이터 확인 후 도입합니다.

| 도구 | 언어·최신 버전(2026-12-15 확인) | 지원 형식 | 검증 구분 | 라이선스·운영 적합성 | 확정 정책·선정 의견 |
| --- | --- | --- | --- | --- | --- |
| **순수 JDK 21 `ZipInputStream`+StAX** | Java 21 표준(의존성 0) | HWPX (`Contents/section*.xml`) | **실행 검증 완료**(Mac/Linux 6건) | JDK 표준. XXE·ZIP Bomb·Zip-slip 직접 제어, 병합셀 100% 보존 | **P1 필수 도입 — HWPX 1순위** |
| **`kr.dogfoot:hwpxlib`** | Java `1.0.5` (`neolord0/hwpxlib`, ★188) | HWPX | **도입 후보**(공식 저장소 확인, 미실행) | Apache-2.0, Spring Boot 직접 연동. 복잡한 HWPX 서식 필요 시 보완 | P1 필수(HWPX 보완 대안) |
| **Apache PDFBox** | Java `3.0.8` (`apache/pdfbox`, ★3,150) | 텍스트형 PDF | **도입 후보**(PDFKit으로 텍스트 PDF 12건 선행 검증, PDFBox 실행은 `#203`) | Apache-2.0, Spring Boot 직접 연동. 좌표/행 기반 표 파서 조합 | **P1 필수 도입 — 텍스트 PDF 1순위** |
| **Apache POI (`poi-ooxml`)** | Java `6.0.1` (`apache/poi`, Maven Central 확인) | XLSX (필요 시 SAX 스트리밍 `XSSFReader`) | **조건부 후보**(실제 LH `.xlsx` 미확보·미실행) | Apache-2.0. 실제 LH `.xlsx`의 공급·주소·임대료 확인 전 의존성 미도입 | **조건부 도입 결정** (실제 XLSX 확인 후) |
| **`kr.dogfoot:hwplib`** | Java `1.1.9` (`neolord0/hwplib`, ★589) | HWP 5.x (OLE2) | **도입 보류**(현재 구현 범위 제외) | Apache-2.0. 대체 불가능한 유의미한 `.hwp` 공고 확인 시 재검토 | **도입 보류** (현재 범위 제외) |
| **Tabula Java** | Java `1.0.5` (2021-08 릴리스 정체) | 텍스트형 PDF 표 | 공식 저장소 확인 | MIT. **PDFBox 2.x 의존으로 PDFBox 3.x와 충돌** | **비추천** |
| **Apache Tika** | Java `4.3.0` (`apache/tika`, ★4,191) | 다형식 메타/텍스트 | 공식 저장소 확인 | Apache-2.0. 전이 의존성 과다 및 HWP 표 구조 손실 | **비추천** |
| **이음오피스 / `rhwp`** | Rust/Wasm `v0.9.2` (`edwardkim/rhwp`, ★4,230) | HWP·HWPX | 공식 저장소 확인 | MIT. 별도 Rust CLI 프로세스·컨테이너 빌드 관리 필요 | 대안(Java 파서 정확도 한계 시 격리 CLI) |
| **`kordoc`** | TypeScript/Node `v4.25.89` (`chrisryugj/kordoc`, ★3,339) | HWP·HWPX·PDF | 공식 저장소 확인 | MIT. 별도 Node 런타임 운영 부담 | 대안(외부 배치 CLI 후보) |
| **Tesseract OCR** | C++ `5.5.5` (`tesseract-ocr/tesseract`, ★77,925) | 이미지형 PDF OCR | Vision OCR로 실패 실증 | Apache-2.0. 신문형 표 숫자 탈락 오판 위험(`10년→0년`) | **MVP 제외** (OCR 의존성 제외, `NEEDS_REVIEW` 유지) |

### Mac mini (ARM64) · Linux Docker 실측 벤치마크 (실제 공식 문서 21건)

청약홈 민영 공고 PDF 5건, 문래 신문형 이미지 PDF 3건, 서울 청년 매입임대 PDF 1건, 국가법령정보센터 별표·지침 HWPX 2건·HWP 5.x 4건·PDF 6건 등 **실제 공식 문서 21건**으로 측정했습니다(신규 패키지 미설치, 기존 OpenJDK 21.0.13.1·Docker `my-cheongyak-jade:local` Linux aarch64·macOS PDFKit/Vision 사용).
- **LH 원본 `.hwpx`/`.xlsx` 다운로드 검증 결과 (미검증 사유 명시)**: LH 상세 API에서 실제 첨부 URL(예: `26년4차_신혼·신생아매입임대Ⅱ(전세형)_공급주택목록(서울지역본부).xlsx`, `...입주자모집공고문.hwpx`)을 확인했으나, 현 로컬 네트워크에서 `apply.lh.or.kr`(`58.233.31.81:443`) TCP 연결 자체가 타임아웃되어 원본 바이너리를 내려받지 못했습니다. 따라서 **LH `.xlsx` 내부의 주소·주택형·보증금·월임대료 컬럼 구조와 LH `.hwpx` 원본 실측은 `#203` 착수 전 배포(한국 리전) 환경의 egress 검증이 선행 필수 조건**입니다.

| 대상·환경 | 표본 수 | 문서당 처리 시간(평균 / p95) | 최대 메모리(RSS) | 실패율 | 구조화 추출 정확도 및 검증 발견 |
| --- | --- | --- | --- | --- | --- |
| **HWPX (순수 JDK 21, macOS ARM64)** | 2건(9~21KB) | `2.23 ms` / `3.84 ms` | `150.7 MB` (JVM 전체) | `0%` (2/2) | 34행 107셀 표에서 **병합셀 14/14(100%) 정확 인식**, 텍스트 손실 0 |
| **HWPX (순수 JDK 21, Linux Docker)** | 2건(9~21KB) | `3.75 ms` / `6.71 ms` | 동일 컨테이너(`127 ms` 전체) | `0%` (2/2) | macOS·Linux 결과 해시·행/셀/병합셀 수 **100% 일치** |
| **HWP 5.x OLE2 (순수 JDK 21, Mac/Linux)** | 4건(28~77KB) | `0.45 ms` / `0.93 ms` (Linux `0.64 / 1.63 ms`) | `150.7 MB` (JVM 공유) | `0%` (4/4) | 본문·표 1~28행 텍스트 추출 정상. `law.go.kr` 잘못된 `flSeq`가 GIF를 반환해 **Magic Bytes 판별 필수** 확인 |
| **텍스트형 PDF (PDFKit, Mac ARM64)** | 12건(319쪽, 98KB~1.9MB) | `63.5 ms` / `167.1 ms` (`2.15~4.19 ms/쪽`) | OCR 제외 구간 경량 | `0%` (12/12) | 청약홈 표준 5열 요약표(`재당첨·전매·거주의무·분양가상한제·택지유형`+규제지역) 괄호 정규화 후 **5/5(30/30 필드, 100%) 정확 추출**. 가점/추첨 비율 4/5(80%) 추출. 단 비정형 2줄 줄바꿈 표는 단순 정규식 실패 |
| **이미지형 PDF 감지 + Vision 한국어 OCR** | 3건(문래 2~15.4MB) | 감지 `84 ms`, **OCR 1쪽 `992~21,517 ms`** | **`490.3 MB` (514MB)** | 텍스트 0자 감지 3/3(100%) | 문래 5단 신문형 전문(`15.4MB`)은 축소 OCR 93자 추출 실패(21.5초). 축약본 OCR에서 **`재당첨 제한 10년`을 `0년`으로 숫자 탈락 오인식** → 청약 판정 치명적 오판 위험 실증 |

### 첨부문서 저장소(Cloudflare R2 Standard) 공식 요금·용량 산정 및 이용조건 (#203)

- **Cloudflare R2 Standard 공식 요금(2026-12-15 공식 문서 확인)**: 매월 **무료 저장량 10 GB-월**, **Class A(쓰기·목록·삭제) 100만 건/월**, **Class B(읽기·메타 조회) 1,000만 건/월**, **Egress $0(무료)**. 무료 한도 초과 시 Standard Storage `$0.015/GB-월`(일부 계정·시점 `$0.0185/GB-월` 조정 안내가 있으므로 버킷 생성 시 콘솔 요금표 재확인), Class A `$4.50/100만 건`, Class B `$0.36/100만 건`.
- **서울·경기 실측 기반 저장 용량 산정**: 확보 PDF 13건 실측 크기(평균 `3.05 MB`, 중앙값 `1.27 MB`, 이미지형 3건 제외 평균 `1.10 MB`)와 서울·경기 월간 신규+정정 공고량(실측 관측 ~60~80건/월, 보수 상한 **100건/월**) 기준:
  - **권장 정책(HWPX 우선 저장 + 별도 XLSX 보존, 동일 PDF 미중복, SHA-256 중복 제거)**: 공고당 평균 `1.10~1.50 MB` 가정 시 **월 ~110~150 MB / 연 ~1.3~1.8 GB** (무료 10 GB의 **13~18%**).
  - **최악 시나리오(이미지형 포함 평균 `3.05 MB` × 월 100건 × 정정 1.3배)**: **월 ~397 MB / 연 ~4.8 GB** → **8 GB 경고까지 약 20개월, 9.5 GB 신규 저장 제한까지 약 24개월**.
  - **API 요청량**: 월 100공고 × 첨부 2건 기준 Class A ~200~500건/월(무료의 0.05%), Class B ~1,000~5,000건/월(무료의 0.05%). 단 배치 무한 재시도 버그에 의한 요청 폭주를 막기 위해 월간 Class A·B 카운터 경고를 함께 둡니다.
- **공공기관 저장·재배포 이용조건**: 공공데이터포털·청약홈·마이홈·LH 공고문은 개별 **공공누리(KOGL 제0~4유형)** 및 기관 약관(상업적 이용·변경 금지 여부)을 확인해야 합니다. 따라서 R2 Private Bucket은 **서버 내부 비공개 파싱·검증·이력 보존 전용**으로만 사용하고 원본 파일의 외부 재배포·공개 프록시를 금지하며, 사용자에게는 항상 **공식 기관 공고문 URL(`official_url`)을 우선 제공**합니다.

**벤치마크·도입 결론**: 첨부문서 분석은 **MVP 후순위(`#203`)**로 유지하며, **HWPX(P1 필수) · 텍스트형 PDF(P1 필수)**를 우선 도입하고 **XLSX(`Apache POI`)는 실제 LH 공급·주소·임대료 데이터 확인 후 도입을 결정**합니다. **HWP 5.x(`hwplib`)는 도입 보류**(대체 불가 공고 확인 시 재검토), **이미지형 PDF OCR은 MVP 제외**합니다. 동일한 내용의 HWPX와 PDF는 HWPX만 저장·분석하고 보완 정보가 담긴 파일만 별도 처리합니다. 신규 의존성(`pdfbox`, `aws-sdk-s3`, 조건 충족 시 `poi-ooxml`)과 R2 버킷 생성은 `#203` 착수 시 보안·라이선스 승인 후 진행합니다.

## 착수 순서와 남은 확인

우선순위: **P0**는 MVP 필수 목표, **P1**은 여유가 있을 때 구현하는 확장, **P2**는 별도 검토 후보입니다.

1. **P0 (핵심 MVP)** — 청약홈 APT + 마이홈 임대 + **LH 3종 API(결측 보강·누락 주거 공고 보완)**를 통합 수집합니다. 순위·가점 및 자금 정책 기본값은 검수된 범위부터 열고 그 외는 미확인으로 처리합니다. 팀 카카오 앱·웹 플랫폼 도메인·Resend 운영 발신 도메인과 공공 시설 파일 라이선스를 확정합니다.
2. **P1 (후순위 확장)** — 모집공고 첨부문서 자동 분석(`#203`: **HWPX·텍스트 PDF P1 필수**, XLSX는 실제 데이터 확인 후 결정, HWP 5.x 보류, 이미지 PDF OCR 제외), 국가법령정보 API 개정 감지·관리자 검토 알림, 청약홈 오피스텔 확장(잔여세대는 MVP `#209`), 시설 운영상태·경로 장애 한도 관측을 진행합니다.
3. **P2 (향후 확장)** — 과거 경쟁률·당첨가점 참고값, 아파트 실거래가 시세 참고, 보유주택 공시가격 연동은 별도 검토합니다.
