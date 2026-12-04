# API 검증 결과

2026-11-25 KST. **청약홈·마이홈·카카오·네이버의 정상 API 응답과 공공 파일을 실제로 확보했습니다.** 인증 전에는 청약홈 공고·주택형, 마이홈, LH에서 HTTP 401을 확인했고, 승인 키 입력 후 청약홈·마이홈·카카오가 성공했습니다. LH 공고 API와 실거래가는 HTTP 403과 본문 코드 30을 반환했습니다.

**A** 실제 데이터 수신 및 검증 · **B** 공식 문서 확인 및 정상 호출 대기 · **C** 사용 조건 또는 데이터 범위 제한 · **D** 추가 승인 · **E** 해당 사용 방식 불가 · **F** 해당 근거를 현재 확인할 수 없음.

| 우선 | 소스 | 상태 | 확인한 사실과 남은 확인 |
|---|---|---|---|
| P0 | 청약홈 APT 상세·주택형 API | A · 운영 D | HTTP 200. 최근 2페이지 100건, 상세 1건, 공고 표본 5건의 모델 20행. 2020년 2월 조회 가능, 2019년까지 조회 결과 0행. 취소·정정 추적 미확인. [API](https://www.data.go.kr/data/15098547/openapi.do) |
| P0 | 청약홈 공고·주택형 파일 | A | 2,594/13,210행 CP949. 최신 공고 2025-11-27. 조회/가격 계산/키 연결 검증. [공고](https://www.data.go.kr/data/15101046/fileData.do) · [주택형](https://www.data.go.kr/data/15101047/fileData.do) |
| P0 | 마이홈 공공임대 API | A | HTTP 200 / 본문 00. 7페이지 347행(공고 ID 117개). LH 336행, 경상북도개발공사 11행, SH 0행. 주소·단지명 공란과 가격 0 각각 109행. 정정 공고 확인. [API](https://www.data.go.kr/data/15108420/openapi.do) |
| P0 | 마이홈 포털 링크 자료 | C | 포털의 다운로드 대상은 마이홈 공고 검색 화면으로 연결됨. 외부 링크를 실제 확인. 일괄 적재용 모집공고 CSV로 사용하기 어려움. [포털 레코드](https://www.data.go.kr/data/15088707/fileData.do) · [마이홈 공고 검색](https://www.myhome.go.kr/hws/portal/sch/selectRsdtRcritNtcView.do) |
| P0 | 카카오 주소 변환 | A · 장기 저장 C | HTTP 200 표본 30건. 단일 국내 좌표 후보 25건, 도로명 10/10, 지번 9/10, 택지 6/10. 별도 5건 공공 위치 비교 0~102m 차이. [명세](https://developers.kakao.com/docs/ko/kakaomap/rest-api) · [운영정책](https://developers.kakao.com/terms/ko/site-policies) |
| P0 | VWorld 주소 변환 | B · 장기 저장 C | 공식 기관 예제로 주소→좌표 경로와 키를 확인. 계정 할당량, 상업 활용과 장기 저장 권한, 응답 정확도 미확인. [기관 예제](https://github.com/V-world/V-world_API_sample) · [오픈 API](https://www.vworld.kr/v4po_openapi_s001.do) |
| P0 | 학교 위치 | A · 운영 저장 조건 C | 포털 공개 다운로드 데이터의 총건수 12,004와 수신 합계가 일치. 운영 저장·재배포에는 표준 데이터 이용허락 안내와 제공처 조건 확인. [학교](https://www.data.go.kr/data/15021148/standard.do) |
| P0 | 전국 도시철도 | F | 국문 상세에서 기준 2026-06-18 파일 표시. 제공처 `data.kric.go.kr` 이름 해석 실패로 XLSX 원본과 전국 집계를 미확보. [표준데이터](https://www.data.go.kr/data/15013205/standard.do) |
| P0 | 서울시 지하철 좌표 | A | 대체 CSV 784행을 실제 다운로드하고 좌표 확인. 경기 소재 역도 표본에서 나왔으나 주소/시도 없음. 공개 이용 시 서울특별시 출처 표시. [공공데이터포털](https://www.data.go.kr/data/15171250/fileData.do) · [실제 배포 페이지](https://t-data.seoul.go.kr/dataprovide/trafficdataviewfile.do?data_id=36) |
| P1 | 상권 CSV / API | 파일 A · API B | 전국 ZIP 다운로드. 서울·경기 2개 파일 전수 분석. 편의점·카페·헬스장 실재 분류 확인. 상권 API 정상 호출 미실행. [CSV](https://www.data.go.kr/data/15083033/fileData.do) · [API](https://www.data.go.kr/data/15012005/openapi.do) |
| P1 | 병의원·약국 | HIRA 파일 A · 병의원 API B | HIRA 분기 ZIP 중 병원·약국 현황 CSV 2개 전수. 출처표시 제1유형. 국립중앙의료원 API는 호출 대기. [HIRA](https://www.data.go.kr/data/15051059/fileData.do) · [국립중앙의료원](https://www.data.go.kr/data/15000736/openapi.do) |
| P1 | 버스·공원 | A | TAGO 연 1회 수집 CSV와 전국 도시공원 표준 JSON 실제 확보. 버스는 연계 지자체 범위, 공원은 중복 및 오래된 행 확인. [버스](https://www.data.go.kr/data/15067528/fileData.do) · [공원](https://www.data.go.kr/data/15012890/standard.do) |
| P1 | 대형마트 | 경기 표본 A · 전역 C | 경기데이터드림 무키 공개 조회에서 총 838건 표기, 실제 5행 수신. 정상영업·대형마트 1행, 5좌표 모두 범위 통과. 전국 표준 다운로드는 실패했고 서울 이외까지 일반화할 수 없음. [전국](https://www.data.go.kr/data/15045013/standard.do) · [서울 강북구](https://www.data.go.kr/data/15147296/fileData.do) · [경기도](https://www.data.go.kr/data/15058931/openapi.do) · [경기 실제 API](https://openapi.gg.go.kr/LargeScaleStore?Type=json&pIndex=1&pSize=5) |
| P1 | 어린이집 | 통계 A · 위치 C | 복지부 CSV는 연도별 전국 유형 집계. 기관별 위치·폐원 상태가 없어 위치 검색에 사용 불가. 서울 위치 자료에 위·경도 및 운영상태가 있으나 공공데이터포털 파일 메타에 제4유형·제3자 권리 조건이 표시됩니다. 서울 데이터 허브와 어린이집정보공개포털은 별도 활용 조건 확인 후보입니다. [실제 통계 파일](https://www.data.go.kr/data/15128034/fileData.do) · [개별 시설 후보](https://www.data.go.kr/data/15101467/fileData.do) |
| P1 | 카카오 도보 / TMAP | 카카오 A · TMAP B · 장기 재사용 C/E | 카카오 HTTP 200 5/5, 도보 거리와 예상시간 수신. TMAP 키 없음. 카카오 좌표·경로 저장은 확인 필요. TMAP의 24시간 이상 재사용 방식은 E. [카카오](https://developers.kakao.com/docs/ko/kakaomap/rest-api) · [TMAP](https://tmap-skopenapi.readme.io/reference/보행자-경로안내) · [TMAP 약관](https://tmapapi.tmapmobility.com/terms.html) |
| P1 | LH 공고 / 건설임대 단지 | API D · 원문·파일 A | 승인 키 공고 호출 HTTP 403 / 코드 30. 마이홈에서 받은 LH 원문 10개에 접속해 모두 HTTP 200과 공고 제목 일치 확인. 두 API 사이 원시행 비교는 차단 상태. 건설임대 단지 6,217행은 별도 보완 파일. [공고](https://www.data.go.kr/data/15058530/openapi.do) · [단지](https://www.data.go.kr/data/15080989/fileData.do) |
| P1 | SH 공개 공고 / 독립 API | 링크 C · API F | SH 공고 웹 링크 제공 가능성. 마이홈 347행에서 SH 공급기관은 0행. SH 독립 공고 API는 미확인. [서울주거포털](https://housing.seoul.go.kr/site/main/sh/publicLease/list) |
| P2 | 경쟁률·당첨 가점 | A · 운영 D | HTTP 200 실제 경쟁률 5행·가점 5행 확보 후, 각각 응답의 공고 키로 재조회해 10/8행 수신. 초기 조회의 미접수/미집계 공고는 0행. 특수문자와 빈 가점 처리 필요. [청약홈 경쟁률·가점](https://www.data.go.kr/data/15098905/openapi.do) |
| P2 | 아파트 실거래가 | D | HTTP 403 / 코드 30. 공식 XML 경로 `/1613000/RTMSDataSvcAptTrade/getRTMSDataSvcAptTrade`. 시군구 코드와 계약월 필요. 실제 행 미측정. [API](https://www.data.go.kr/data/15126469/openapi.do) |
| P2 | 공급 자격·주거금융 | C · 개별 승인액 F | 공급 유형별 규정과 공고 원문, 공시 금리와 통계로 체크리스트 및 가정 계산 가능. 일괄 규칙 데이터와 개인별 대출 승인 결과는 미확보. [법령](https://www.law.go.kr/법령/주택공급에관한규칙) · [HF 금리](https://www.hf.go.kr/ko/sub01/sub01_01_04.do) · [HF 통계](https://houstat.hf.go.kr/research/portal/intro/useIntroPage.do) |

| 추가 | NAVER API HUB 지역 검색 | A · 재사용 C | 수정한 HUB 키 쌍으로 3개 검색어 모두 HTTP 200, 결과 11개에 정상 경위도. API 요청당 결과 상한 5개. 영구 POI 수집에는 권한·범위 확인 필요. [지역 검색](https://api.ncloud-docs.com/docs/naver-api-hub-search-local) |
| 추가 | NAVER Cloud Maps Geocoding | A · 재사용 C | 동일 주소 표본 30건 모두 HTTP 200, 단일 좌표 후보 27건. 도로명 10/10, 지번 10/10, 택지 7/10. [Geocoding](https://api.ncloud-docs.com/docs/application-maps-geocoding) |

## 실제 응답 기록

| 실제 호출 | HTTP 및 본문 | 실제 값 발췌 |
|---|---|---|
| 청약홈 공고 | 200 JSON | 공고번호 2026000598, 고창 데시앙 2블록, 공고일 2026-11-20 |
| 청약홈 주택형 | 200 JSON | 같은 공고 모델 01, 최고금액 문자열 42440 |
| 마이홈 | 200 JSON / 00 | pblancId 21607, houseSn 1, LH 행복주택, 보증금 13192000·월세 68150 |
| LH API | 403 JSON / 30 | 데이터 0행. 최초 무키 요청은 401 / SERVICE_KEY_IS_NULL(20) |
| 실거래가 API | 403 XML / 30 | 데이터 0행 |
| 경쟁률 및 가점 | 200 JSON | 경쟁률 '(△1)' 및 가점 '-'가 실제 값으로 돌아옴 |
| 카카오 주소 | 200 JSON | 응답의 문서 수를 검증. 30개 공고 주소 중 단일 좌표 후보 25개 |
| 카카오 도보 | 200 JSON / OK | 반환 구조는 route.properties에 거리(미터)·예상시간(초), 5쌍 모두 값 존재 |
| 경기도 대규모점포 | 200 JSON / INFO-000 | 업태 대형마트, 정상영업, WGS84 위치 제공 표본 확보 |

카카오의 좌표·경로 응답 원문은 저장하지 않았습니다. 수치 집계와 상태는 `data/processed/live_summary.json`, 청약홈·마이홈 수신 행과 요약은 `apt_live.json`, `myhome_live.json`, `followup_summary.json`에 있습니다. 지도사의 장기 이용 조건 확인은 별도로 남았습니다. 네이버 Maps의 Geocoding은 addresses 배열을 반환하며 x/y는 문자열입니다. API HUB 지역 검색은 items 배열과 mapx/mapy 문자열, 주소, 분류를 반환했습니다. 세 질의의 수신 건수는 5, 1, 5입니다. [네이버 인증 및 지도 API](https://api.ncloud-docs.com/docs/application-maps-overview)

## 비용과 지속 사용

청약홈·마이홈·LH의 개발 API는 요금 무료로 표시됩니다. 신청 가능 트래픽과 운영 승인은 [키 발급 가이드](API_키_발급_가이드.md)에 있습니다. 임대 공고는 `pageNo/numOfRows`, 청약홈은 `page/perPage`, LH는 `PAGE/PG_SZ`가 문서에 있습니다. 실제 같은 행 반복·전체 순서와 응답 상한은 후속 호출에서 확인합니다.

카카오 첫 활성화 앱에는 주소 100,000건/일과 도보 1,000건/일이 표기됩니다. 유료 표에는 주소 0.5원/건, 도보 10원/건이 표시됩니다. 200개 공고에 시설 4종과 후보 3개를 전부 조회하면 2,400회로 도보 일간 무료 표기량을 넘습니다. 과금 적용량과 월간 한도는 콘솔에서 확인해야 합니다. TMAP 경로안내는 약관상 일 1,000건 무료 체험 표기이며 별도 유료 플랜의 실제 단가를 확인해야 합니다. [카카오 쿼터](https://developers.kakao.com/docs/ko/getting-started/quota) · [TMAP 약관](https://tmapapi.tmapmobility.com/terms.html)

장기 시설 DB는 이용 조건이 확인된 공공 좌표와 원천 식별자를 우선합니다. 카카오 장소 검색의 축적형 자체 POI DB 사용은 E로 분류합니다. 주소 좌표나 도보 응답의 장기 보관은 각각 권한을 확인할 때까지 유보합니다. [카카오 운영정책](https://developers.kakao.com/terms/ko/site-policies) · [카카오 공식 개발자 포럼](https://devtalk.kakao.com/t/api/148194)

네이버 Maps Geocoding 요금표는 대표 계정 기준 월 300만 건 무료, 표기 단가는 0.5원/건(부가세 별도)입니다. HUB 지역 검색 명세는 일 25,000회 및 결과 최대 5개를 표시합니다. 실제 계정별 적용량과 검색·좌표 결과 재사용 권한은 확인이 남았습니다. [Maps 요금](https://www.ncloud.com/charge/price/ko) · [HUB 지역 검색](https://api.ncloud-docs.com/docs/naver-api-hub-search-local)
