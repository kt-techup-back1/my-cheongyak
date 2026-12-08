## 요약 (26.12.08 17:50 갱신)

- 결국 모집공고 게시글 파일이나 웹페이지를 파싱하여 데이터를 얻어야함
  - 가점 **계산 규칙**(무주택·부양가족·통장)은 API에 없음 → 법령·공고문 기반 자체 계산
  - 면적·분양가는 분양정보 주택형별 API로 일부 확보 가능
  - 과거 당첨가점·경쟁률은 경쟁률/당첨가점 조회 서비스로 참고 가능 (P1)
  - 한국부동산원_청약홈 분양정보 조회 서비스
    - 확인된 공고 전부 pdf 형식을 어떻게든 구할 수 있는것으로 파악
  - LH: 공공임대는 마이홈 우선. LH 공고 API는 PoC에서 HTTP 403/코드 30. 공지 상세·공급정보는 목록/공고문 API와 연쇄 호출 구조
- 해결할 문제
  - **중복 다운로드 방지**
    - 파일이 저장된 공고번호를 따로 보관
    - **수정사항이 있을때 확인이 어려워짐**
      - 공고에 수정일이 나와있지는 않음
      - LH 의 경우 [정정공고] 라고 나오기는 함
  - **pdf 파일에서 정보 추출**
    - 이건 AI 를 쓰는게 좋아보임
  - **사용할 AI 선정**
    - 무슨 AI 를 써야하는기 결정 필요

## 한국부동산원_청약홈 분양정보 조회 서비스

- Base: `https://api.odcloud.kr/api`
- 포털: [data.go.kr/15098547](https://www.data.go.kr/data/15098547/openapi.do)
- 기관 기술문서: [reb.or.kr 자료실](https://www.reb.or.kr/reb/na/ntt/selectNttInfo.do?mi=10251&bbsId=1268&nttSn=79889)
- 공통 요청: `serviceKey`, `page`, `perPage`, `returnType`(기본 JSON), 조건은 `cond[필드::연산자]`
- 상세 5개 + 주택형별(Mdl) 5개 = 총 10개 오퍼레이션
- 상세 ↔ 주택형별은 `HOUSE_MANAGE_NO` + `PBLANC_NO` 로 연결
- 공공지원 민간임대·임의공급의 `RCRIT_PBLANC_DE` 조건은 `YYYYMMDD`, 그 외는 `YYYY-MM-DD`

| 오퍼레이션 | 설명 |
|---|---|
| `/ApplyhomeInfoDetailSvc/v1/getAPTLttotPblancDetail` | APT(민간사전청약·신혼희망타운 포함) 상세 |
| `/ApplyhomeInfoDetailSvc/v1/getAPTLttotPblancMdl` | APT 주택형별 |
| `/ApplyhomeInfoDetailSvc/v1/getUrbtyOfctlLttotPblancDetail` | 오피스텔/도시형/민간임대/생활숙박시설 상세 |
| `/ApplyhomeInfoDetailSvc/v1/getUrbtyOfctlLttotPblancMdl` | 오피스텔/도시형/민간임대/생활숙박시설 주택형별 |
| `/ApplyhomeInfoDetailSvc/v1/getRemndrLttotPblancDetail` | APT 잔여세대(무순위·불법행위 재공급) 상세 |
| `/ApplyhomeInfoDetailSvc/v1/getRemndrLttotPblancMdl` | APT 잔여세대 주택형별 |
| `/ApplyhomeInfoDetailSvc/v1/getPblPvtRentLttotPblancDetail` | 공공지원 민간임대 상세 |
| `/ApplyhomeInfoDetailSvc/v1/getPblPvtRentLttotPblancMdl` | 공공지원 민간임대 주택형별 |
| `/ApplyhomeInfoDetailSvc/v1/getOPTLttotPblancDetail` | 임의공급 상세 |
| `/ApplyhomeInfoDetailSvc/v1/getOPTLttotPblancMdl` | 임의공급 주택형별 |

### getAPTLttotPblancDetail — APT 분양정보 상세

<details>

<summary><h3><strong>수신 데이터 key값</strong></h3></summary>

| key | 의미 |
|-----|------|
| `HOUSE_MANAGE_NO` | 주택관리번호 |
| `PBLANC_NO` | 공고번호 |
| `HOUSE_NM` | 주택명 |
| `HOUSE_SECD` | 주택구분코드 (`01` APT, `09` 민간사전청약, `10` 신혼희망타운) |
| `HOUSE_SECD_NM` | 주택구분코드명 |
| `HOUSE_DTL_SECD` | 주택상세구분코드 (`01` 민영, `03` 국민) |
| `HOUSE_DTL_SECD_NM` | 주택상세구분코드명 |
| `RENT_SECD` | 분양구분코드 (`0` 분양주택, `1` 분양전환 가능임대) |
| `RENT_SECD_NM` | 분양구분코드명 |
| `SUBSCRPT_AREA_CODE` | 공급지역코드 |
| `SUBSCRPT_AREA_CODE_NM` | 공급지역명 |
| `HSSPLY_ZIP` | 공급위치 우편번호 |
| `HSSPLY_ADRES` | 공급위치 |
| `TOT_SUPLY_HSHLDCO` | 공급규모 |
| `RCRIT_PBLANC_DE` | 모집공고일 |
| `NSPRC_NM` | 신문사 |
| `RCEPT_BGNDE` | 청약접수시작일 (YYYY-MM-DD) |
| `RCEPT_ENDDE` | 청약접수종료일 (YYYY-MM-DD) |
| `SPSPLY_RCEPT_BGNDE` | 특별공급 접수시작일 (YYYY-MM-DD) |
| `SPSPLY_RCEPT_ENDDE` | 특별공급 접수종료일 (YYYY-MM-DD) |
| `GNRL_RNK1_CRSPAREA_RCPTDE` | 1순위 해당지역 접수시작일 (YYYY-MM-DD) |
| `GNRL_RNK1_CRSPAREA_ENDDE` | 1순위 해당지역 접수종료일 (YYYY-MM-DD) |
| `GNRL_RNK1_ETC_GG_RCPTDE` | 1순위 경기지역 접수시작일 (YYYY-MM-DD) |
| `GNRL_RNK1_ETC_GG_ENDDE` | 1순위 경기지역 접수종료일 (YYYY-MM-DD) |
| `GNRL_RNK1_ETC_AREA_RCPTDE` | 1순위 기타지역 접수시작일 (YYYY-MM-DD) |
| `GNRL_RNK1_ETC_AREA_ENDDE` | 1순위 기타지역 접수종료일 (YYYY-MM-DD) |
| `GNRL_RNK2_CRSPAREA_RCPTDE` | 2순위 해당지역 접수시작일 (YYYY-MM-DD) |
| `GNRL_RNK2_CRSPAREA_ENDDE` | 2순위 해당지역 접수종료일 (YYYY-MM-DD) |
| `GNRL_RNK2_ETC_GG_RCPTDE` | 2순위 경기지역 접수시작일 (YYYY-MM-DD) |
| `GNRL_RNK2_ETC_GG_ENDDE` | 2순위 경기지역 접수종료일 (YYYY-MM-DD) |
| `GNRL_RNK2_ETC_AREA_RCPTDE` | 2순위 기타지역 접수시작일 (YYYY-MM-DD) |
| `GNRL_RNK2_ETC_AREA_ENDDE` | 2순위 기타지역 접수종료일 (YYYY-MM-DD) |
| `PRZWNER_PRESNATN_DE` | 당첨자발표일 (YYYY-MM-DD) |
| `CNTRCT_CNCLS_BGNDE` | 계약시작일 (YYYY-MM-DD) |
| `CNTRCT_CNCLS_ENDDE` | 계약종료일 (YYYY-MM-DD) |
| `HMPG_ADRES` | 홈페이지주소 |
| `CNSTRCT_ENTRPS_NM` | 건설업체명(시공사) |
| `MDHS_TELNO` | 문의처 |
| `BSNS_MBY_NM` | 사업주체명(시행사) |
| `MVN_PREARNGE_YM` | 입주예정월 |
| `SPECLT_RDN_EARTH_AT` | 투기과열지구 |
| `MDAT_TRGET_AREA_SECD` | 조정대상지역 (`Y` 과열지역, `N` 미대상주택) |
| `PARCPRC_ULS_AT` | 분양가상한제 |
| `IMPRMN_BSNS_AT` | 정비사업 |
| `PUBLIC_HOUSE_EARTH_AT` | 공공주택지구 |
| `LRSCL_BLDLND_AT` | 대규모 택지개발지구 |
| `NPLN_PRVOPR_PUBLIC_HOUSE_AT` | 수도권 내 민영 공공주택지구 |
| `PUBLIC_HOUSE_SPCLW_APPLC_AT` | 공공주택 특별법 적용 여부 |
| `PBLANC_URL` | 분양정보 URL |

</details>

### getAPTLttotPblancMdl — APT 주택형별

- 특별공급-청년(`YGMN_HSHLDCO`)·신생아(`NWBB_HSHLDCO`)는 공공주택일 때만 해당
  - 상세의 `HOUSE_DTL_SECD='03'` 이고 `PUBLIC_HOUSE_SPCLW_APPLC_AT='Y'` 인 경우

<details>

<summary><h3><strong>수신 데이터 key값</strong></h3></summary>

| key | 의미 |
|-----|------|
| `HOUSE_MANAGE_NO` | 주택관리번호 |
| `PBLANC_NO` | 공고번호 |
| `MODEL_NO` | 모델번호 |
| `HOUSE_TY` | 주택형 |
| `SUPLY_AR` | 공급면적 |
| `SUPLY_HSHLDCO` | 일반공급세대수 |
| `SPSPLY_HSHLDCO` | 특별공급세대수 |
| `MNYCH_HSHLDCO` | 특별공급-다자녀가구 세대수 |
| `NWWDS_HSHLDCO` | 특별공급-신혼부부 세대수 |
| `LFE_FRST_HSHLDCO` | 특별공급-생애최초 세대수 |
| `OLD_PARNTS_SUPORT_HSHLDCO` | 특별공급-노부모부양 세대수 |
| `INSTT_RECOMEND_HSHLDCO` | 특별공급-기관추천 세대수 |
| `ETC_HSHLDCO` | 특별공급-기타 세대수 |
| `TRANSR_INSTT_ENFSN_HSHLDCO` | 특별공급-이전기관 세대수 |
| `YGMN_HSHLDCO` | 특별공급-청년 세대수 |
| `NWBB_HSHLDCO` | 특별공급-신생아 세대수 |
| `LTTOT_TOP_AMOUNT` | 공급금액(분양최고금액) (단위:만원) |

</details>

### getUrbtyOfctlLttotPblancDetail — 오피스텔/도시형/민간임대/생활숙박시설 상세

<details>

<summary><h3><strong>수신 데이터 key값</strong></h3></summary>

| key | 의미 |
|-----|------|
| `HOUSE_MANAGE_NO` | 주택관리번호 |
| `PBLANC_NO` | 공고번호 |
| `HOUSE_NM` | 주택명 |
| `HOUSE_SECD` | 주택구분코드 (`02` 도시형/오피스텔/생활숙박시설/민간임대) |
| `HOUSE_SECD_NM` | 주택구분코드명 |
| `HOUSE_DTL_SECD` | 주택상세구분코드 (`01` 도시형생활주택, `02` 오피스텔, `03` 민간임대, `04` 생활형숙박시설) |
| `HOUSE_DTL_SECD_NM` | 주택상세구분코드명 |
| `SEARCH_HOUSE_SECD` | 주택구분 (`0201` 도시형생활주택, `0202` 오피스텔, `0203` 민간임대, `0204` 생활형숙박시설, `0303` 공공지원민간임대) |
| `SUBSCRPT_AREA_CODE` | 공급지역코드 |
| `SUBSCRPT_AREA_CODE_NM` | 공급지역명 |
| `HSSPLY_ZIP` | 공급위치 우편번호 |
| `HSSPLY_ADRES` | 공급위치 |
| `TOT_SUPLY_HSHLDCO` | 공급규모 |
| `RCRIT_PBLANC_DE` | 모집공고일 (YYYY-MM-DD) |
| `NSPRC_NM` | 신문사 |
| `SUBSCRPT_RCEPT_BGNDE` | 청약접수시작일 |
| `SUBSCRPT_RCEPT_ENDDE` | 청약접수종료일 |
| `PRZWNER_PRESNATN_DE` | 당첨자발표일 |
| `CNTRCT_CNCLS_BGNDE` | 계약시작일 |
| `CNTRCT_CNCLS_ENDDE` | 계약종료일 |
| `HMPG_ADRES` | 홈페이지주소 |
| `BSNS_MBY_NM` | 사업주체명(시행사) |
| `MDHS_TELNO` | 문의처 |
| `MVN_PREARNGE_YM` | 입주예정월 |
| `PBLANC_URL` | 모집공고 URL |

</details>

### getUrbtyOfctlLttotPblancMdl — 오피스텔/도시형/민간임대/생활숙박시설 주택형별

<details>

<summary><h3><strong>수신 데이터 key값</strong></h3></summary>

| key | 의미 |
|-----|------|
| `HOUSE_MANAGE_NO` | 주택관리번호 |
| `PBLANC_NO` | 공고번호 |
| `MODEL_NO` | 모델번호 |
| `GP` | 군 |
| `TP` | 타입 |
| `EXCLUSE_AR` | 전용면적 |
| `SUPLY_HSHLDCO` | 공급세대수 |
| `SUPLY_AMOUNT` | 공급금액(분양최고금액) (단위:만원) |
| `SUBSCRPT_REQST_AMOUNT` | 청약신청금 (단위:만원) |

</details>

### getRemndrLttotPblancDetail — APT 잔여세대 상세

<details>

<summary><h3><strong>수신 데이터 key값</strong></h3></summary>

| key | 의미 |
|-----|------|
| `HOUSE_MANAGE_NO` | 주택관리번호 |
| `PBLANC_NO` | 공고번호 |
| `HOUSE_NM` | 주택명 |
| `HOUSE_SECD` | 주택구분코드 (`04` 무순위, `06` 불법행위 재공급) |
| `HOUSE_SECD_NM` | 주택구분코드명 |
| `SUBSCRPT_AREA_CODE` | 공급지역코드 |
| `SUBSCRPT_AREA_CODE_NM` | 공급지역명 |
| `HSSPLY_ZIP` | 공급위치 우편번호 |
| `HSSPLY_ADRES` | 공급위치 |
| `TOT_SUPLY_HSHLDCO` | 공급규모 |
| `RCRIT_PBLANC_DE` | 모집공고일 (YYYY-MM-DD) |
| `NSPRC_NM` | 신문사 |
| `SUBSCRPT_RCEPT_BGNDE` | 청약접수시작일 |
| `SUBSCRPT_RCEPT_ENDDE` | 청약접수종료일 |
| `SPSPLY_RCEPT_BGNDE` | 특별공급접수시작일 |
| `SPSPLY_RCEPT_ENDDE` | 특별공급접수종료일 |
| `GNRL_RCEPT_BGNDE` | 일반공급접수 시작일 |
| `GNRL_RCEPT_ENDDE` | 일반공급접수 종료일 |
| `PRZWNER_PRESNATN_DE` | 당첨자발표일 |
| `CNTRCT_CNCLS_BGNDE` | 계약시작일 |
| `CNTRCT_CNCLS_ENDDE` | 계약종료일 |
| `HMPG_ADRES` | 홈페이지주소 |
| `BSNS_MBY_NM` | 사업주체명(시행사) |
| `MDHS_TELNO` | 문의처 |
| `MVN_PREARNGE_YM` | 입주예정월 |
| `PBLANC_URL` | 모집공고 URL |

</details>

### getRemndrLttotPblancMdl — APT 잔여세대 주택형별

<details>

<summary><h3><strong>수신 데이터 key값</strong></h3></summary>

| key | 의미 |
|-----|------|
| `HOUSE_MANAGE_NO` | 주택관리번호 |
| `PBLANC_NO` | 공고번호 |
| `MODEL_NO` | 모델번호 |
| `HOUSE_TY` | 모델타입 |
| `SUPLY_AR` | 공급면적 |
| `SUPLY_HSHLDCO` | 일반공급세대수 |
| `SPSPLY_HSHLDCO` | 특별공급세대수 |
| `LTTOT_TOP_AMOUNT` | 공급금액(분양최고금액) (단위:만원) |

</details>

### getPblPvtRentLttotPblancDetail — 공공지원 민간임대 상세

<details>

<summary><h3><strong>수신 데이터 key값</strong></h3></summary>

| key | 의미 |
|-----|------|
| `HOUSE_MANAGE_NO` | 주택관리번호 |
| `PBLANC_NO` | 공고번호 |
| `HOUSE_NM` | 주택명 |
| `HOUSE_SECD` | 주택구분코드 (`03` 공공지원민간임대) |
| `HOUSE_SECD_NM` | 주택구분코드명 |
| `HOUSE_DETAIL_SECD` | 주택상세구분코드 (`03` 공공지원민간임대) |
| `HOUSE_DETAIL_SECD_NM` | 주택상세구분코드명 |
| `SEARCH_HOUSE_SECD` | 주택구분 (`0303` 공공지원민간임대) |
| `SUBSCRPT_AREA_CODE` | 공급지역코드 |
| `SUBSCRPT_AREA_CODE_NM` | 공급지역명 |
| `RCRIT_PBLANC_DE` | 모집공고일 (YYYYMMDD) |
| `NSPRC_NM` | 신문사 |
| `SUBSCRPT_RCEPT_BGNDE` | 청약접수시작일 |
| `SUBSCRPT_RCEPT_ENDDE` | 청약접수종료일 |
| `PRZWNER_PRESNATN_DE` | 당첨자발표일 |
| `HSSPLY_ZIP` | 공급위치 우편번호 |
| `HSSPLY_ADRES` | 공급위치 |
| `TOT_SUPLY_HSHLDCO` | 공급규모 |
| `CNTRCT_CNCLS_BGNDE` | 계약시작일 |
| `CNTRCT_CNCLS_ENDDE` | 계약종료일 |
| `HMPG_ADRES` | 홈페이지주소 |
| `BSNS_MBY_NM` | 사업주체명(시행사) |
| `MDHS_TELNO` | 문의처 |
| `MVN_PREARNGE_YM` | 입주예정월 (YYYYMM) |
| `PBLANC_URL` | 분양정보 URL |

</details>

### getPblPvtRentLttotPblancMdl — 공공지원 민간임대 주택형별

<details>

<summary><h3><strong>수신 데이터 key값</strong></h3></summary>

| key | 의미 |
|-----|------|
| `HOUSE_MANAGE_NO` | 주택관리번호 |
| `PBLANC_NO` | 공고번호 |
| `MODEL_NO` | 모델번호 |
| `GP` | 군 |
| `TP` | 타입 |
| `EXCLUSE_AR` | 전용면적 |
| `SUPLY_AR` | 공급면적 |
| `CNTRCT_AR` | 계약면적 |
| `SUPLY_HSHLDCO` | 공급세대수 |
| `GNSPLY_HSHLDCO` | 일반공급 세대수 |
| `SPSPLY_YGMN_HSHLDCO` | 특별공급 청년 세대수 |
| `SPSPLY_NEW_MRRG_HSHLDCO` | 특별공급 신혼 세대수 |
| `SPSPLY_AGED_HSHLDCO` | 특별공급 고령자 세대수 |
| `SUPLY_AMOUNT` | 공급금액(분양최고금액) (단위:만원) |
| `SUBSCRPT_REQST_AMOUNT` | 청약신청금 (단위:만원) |

</details>

### getOPTLttotPblancDetail — 임의공급 상세

<details>

<summary><h3><strong>수신 데이터 key값</strong></h3></summary>

| key | 의미 |
|-----|------|
| `HOUSE_MANAGE_NO` | 주택관리번호 |
| `PBLANC_NO` | 공고번호 |
| `HOUSE_NM` | 주택명 |
| `HOUSE_SECD` | 주택구분코드 |
| `HOUSE_SECD_NM` | 주택구분코드명 |
| `SUBSCRPT_AREA_CODE` | 공급지역코드 |
| `SUBSCRPT_AREA_CODE_NM` | 공급지역명 |
| `HSSPLY_ZIP` | 공급위치 우편번호 |
| `HSSPLY_ADRES` | 공급위치 |
| `TOT_SUPLY_HSHLDCO` | 공급규모 |
| `RCRIT_PBLANC_DE` | 모집공고일 (YYYYMMDD) |
| `SUBSCRPT_RCEPT_BGNDE` | 청약접수 시작일 |
| `SUBSCRPT_RCEPT_ENDDE` | 청약접수 종료일 |
| `SPSPLY_RCEPT_BGNDE` | 특별공급접수 시작일 |
| `SPSPLY_RCEPT_ENDDE` | 특별공급접수 종료일 |
| `GNRL_RCEPT_BGNDE` | 일반공급접수 시작일 |
| `GNRL_RCEPT_ENDDE` | 일반공급접수 종료일 |
| `PRZWNER_PRESNATN_DE` | 당첨자발표일 |
| `CNTRCT_CNCLS_BGNDE` | 계약시작일 |
| `CNTRCT_CNCLS_ENDDE` | 계약종료일 |
| `HMPG_ADRES` | 홈페이지주소 |
| `BSNS_MBY_NM` | 사업주체명(시행사) |
| `MDHS_TELNO` | 문의처 |
| `MVN_PREARNGE_YM` | 입주예정월 |
| `PBLANC_URL` | 분양정보 URL |

</details>

### getOPTLttotPblancMdl — 임의공급 주택형별

<details>

<summary><h3><strong>수신 데이터 key값</strong></h3></summary>

| key | 의미 |
|-----|------|
| `HOUSE_MANAGE_NO` | 주택관리번호 |
| `PBLANC_NO` | 공고번호 |
| `MODEL_NO` | 모델번호 |
| `HOUSE_TY` | 주택형 |
| `SUPLY_HSHLDCO` | 일반공급세대수 |
| `LTTOT_TOP_AMOUNT` | 공급금액(분양최고금액) (단위:만원) |

</details>

- 상세 API만으로는 가점조건이 나오지 않음. 면적·분양가(만원)는 주택형별(Mdl) API로 확보 가능
- 상세로는 공고 존재·일정·주소·`PBLANC_URL` 정도를 알 수 있음
- 접수일 필드명이 API마다 다름 (`RCEPT_*` vs `SUBSCRPT_RCEPT_*`, 잔여/임의는 `GNRL_RCEPT_*` 등)



## 한국부동산원_청약홈 청약접수 경쟁률 및 특별공급 신청현황 조회 서비스

- Base: `https://api.odcloud.kr/api`
- 포털: [data.go.kr/15098905](https://www.data.go.kr/data/15098905/openapi.do)
- 기관 기술문서: [reb.or.kr 자료실](https://www.reb.or.kr/reb/na/ntt/selectNttInfo.do?mi=10251&bbsId=1268&nttSn=82345)
- 공통 요청: `serviceKey`, `page`, `perPage`, `returnType`(기본 JSON), 조건은 `cond[필드::연산자]`
- 분양정보 상세의 `HOUSE_MANAGE_NO` + `PBLANC_NO` (+ 필요 시 `MODEL_NO`)로 연결
- 접수건수·경쟁률은 은행 전산 상황에 따라 변동될 수 있음 (포털 안내)
- PoC 실측: HTTP 200. `CMPET_RATE`에 `(△1)` 같은 문자열, 가점에 `-` 결측 관측 → 숫자 강제 변환·0 치환 금지

| 오퍼레이션 | 설명 |
|---|---|
| `/ApplyhomeInfoCmpetRtSvc/v1/getAPTLttotPblancCmpet` | APT 경쟁률 (순위·거주지역별) |
| `/ApplyhomeInfoCmpetRtSvc/v1/getAptLttotPblancScore` | APT 당첨가점 (최저·최고·평균) |
| `/ApplyhomeInfoCmpetRtSvc/v1/getAPTSpsplyReqstStus` | APT 특별공급 신청현황 |
| `/ApplyhomeInfoCmpetRtSvc/v1/getUrbtyOfctlLttotPblancCmpet` | 오피스텔/도시형/민간임대/생활숙박 경쟁률 |
| `/ApplyhomeInfoCmpetRtSvc/v1/getPblPvtRentLttotPblancCmpet` | 공공지원 민간임대 경쟁률 |
| `/ApplyhomeInfoCmpetRtSvc/v1/getCancResplLttotPblancCmpet` | 취소후재공급 경쟁률 |
| `/ApplyhomeInfoCmpetRtSvc/v1/getRemndrLttotPblancCmpet` | 잔여세대 경쟁률 |
| `/ApplyhomeInfoCmpetRtSvc/v1/getOPTLttotPblancCmpet` | 임의공급 경쟁률 |

### getAPTLttotPblancCmpet — APT 경쟁률

- 조건: `HOUSE_MANAGE_NO`, `PBLANC_NO`, `RESIDE_SECD` (`01` 해당지역, `02` 기타지역, `03` 기타경기)

<details>

<summary><h3><strong>수신 데이터 key값</strong></h3></summary>

| key | 의미 |
|-----|------|
| `HOUSE_MANAGE_NO` | 주택관리번호 |
| `PBLANC_NO` | 공고번호 |
| `MODEL_NO` | 모델번호 |
| `HOUSE_TY` | 주택형 |
| `SUPLY_HSHLDCO` | 공급세대수 |
| `SUBSCRPT_RANK_CODE` | 순위 |
| `RESIDE_SECD` | 거주코드 (`01` 해당지역, `02` 기타지역, `03` 기타경기) |
| `RESIDE_SENM` | 거주지역 |
| `REQ_CNT` | 접수건수 |
| `CMPET_RATE` | 경쟁률 |

</details>

### getAptLttotPblancScore — APT 당첨가점

- 조건: `HOUSE_MANAGE_NO`, `PBLANC_NO`, `RESIDE_SECD`
- **과거(또는 해당 공고) 당첨자의 가점 통계**이지, 개인 가점 계산 API가 아님

<details>

<summary><h3><strong>수신 데이터 key값</strong></h3></summary>

| key | 의미 |
|-----|------|
| `HOUSE_MANAGE_NO` | 주택관리번호 |
| `PBLANC_NO` | 공고번호 |
| `MODEL_NO` | 모델번호 |
| `HOUSE_TY` | 주택형 |
| `RESIDE_SECD` | 거주코드 (`01` 해당지역, `02` 기타지역, `03` 기타경기) |
| `RESIDE_SENM` | 거주지역 |
| `LWET_SCORE` | 최저당첨가점 |
| `TOP_SCORE` | 최고당첨가점 |
| `AVRG_SCORE` | 평균당첨가점 |

</details>

#### 프로젝트 적합성 (FR-06 vs P1)

| 요구 | 필요한 것 | 이 API로 가능한가 |
|---|---|---|
| FR-06 순위·가점 분석 | 사용자 무주택·부양가족·통장 기간 → **항목별 점수·총점·근거·개선 안내** | **불가.** 항목 배점표·개인 입력 기반 계산이 없음 |
| P1 과거 유사 공고 당첨 가점·경쟁률 비교 | 공고·주택형·거주지역별 최저/최고/평균 가점, 경쟁률 | **가능.** 참고 비교용으로 충분 |

- FR-06 가점은 [주택공급에 관한 규칙 별표 1](https://www.law.go.kr/법령/주택공급에관한규칙) + 사용자 프로필로 **자체 계산**해야 함 (`06_청약규칙.md`)
- 이 API는 “내 가점이 몇 점인가”가 아니라 “그 공고에서 당첨된 사람들의 가점 분포”를 줌
- 미집계·미발표 공고는 0행이거나 `LWET_SCORE`/`TOP_SCORE`/`AVRG_SCORE`가 `-`
- 미래 당첨 확률 보장·예측용으로 쓰면 안 됨 (기획서도 경쟁률을 당첨 확률로 쓰지 않음)

### getAPTSpsplyReqstStus — APT 특별공급 신청현황

<details>

<summary><h3><strong>수신 데이터 key값</strong></h3></summary>

| key | 의미 |
|-----|------|
| `HOUSE_MANAGE_NO` | 주택관리번호 |
| `PBLANC_NO` | 공고번호 |
| `HOUSE_TY` | 주택형 |
| `SPSPLY_HSHLDCO` | 공급세대수 |
| `MNYCH_HSHLDCO` | 다자녀 배정세대수 |
| `NWWDS_NMTW_HSHLDCO` | 신혼부부 배정세대수 |
| `LFE_FRST_HSHLDCO` | 생애최초 배정세대수 |
| `YGMN_HSHLDCO` | 청년 배정세대수 |
| `OLD_PARNTS_SUPORT_HSHLDCO` | 노부모 배정세대수 |
| `NWBB_NWBBSHR_HSHLDCO` | 신생아 배정세대수 |
| `INSTT_RECOMEND_HSHLDCO` | 기관추천 배정세대수 |
| `TRANSR_INSTT_ENFSN_HSHLDCO` | 이전기관 배정세대수 |
| `CRSPAREA_MNYCH_CNT` | 해당지역 다자녀 접수건수 |
| `CTPRVN_MNYCH_CNT` | 기타경기 다자녀 접수건수 |
| `ETC_AREA_MNYCH_CNT` | 기타지역 다자녀 접수건수 |
| `CRSPAREA_NWWDS_NMTW_CNT` | 해당지역 신혼부부 접수건수 |
| `CTPRVN_NWWDS_NMTW_CNT` | 기타경기 신혼부부 접수건수 |
| `ETC_AREA_NWWDS_NMTW_CNT` | 기타지역 신혼부부 접수건수 |
| `CRSPAREA_LFE_FRST_CNT` | 해당지역 생애최초 접수건수 |
| `CTPRVN_LFE_FRST_CNT` | 기타경기 생애최초 접수건수 |
| `ETC_AREA_LFE_FRST_CNT` | 기타지역 생애최초 접수건수 |
| `CRSPAREA_YGMN_CNT` | 해당지역 청년 접수건수 |
| `CTPRVN_YGMN_CNT` | 기타경기 청년 접수건수 |
| `ETC_AREA_YGMN_CNT` | 기타지역 청년 접수건수 |
| `CRSPAREA_OPS_CNT` | 해당지역 노부모 접수건수 |
| `CTPRVN_OPS_CNT` | 기타경기 노부모 접수건수 |
| `ETC_AREA_OPS_CNT` | 기타지역 노부모 접수건수 |
| `CRSPAREA_NWBB_NWBBSHR_CNT` | 해당지역 신생아 접수건수 |
| `CTPRVN_NWBB_NWBBSHR_CNT` | 기타경기 신생아 접수건수 |
| `ETC_AREA_NWBB_NWBBSHR_CNT` | 기타지역 신생아 접수건수 |
| `INSTT_RECOMEND_DCSN_CNT` | 기관추천 접수건수 |
| `INSTT_RECOMEND_PREPAR_CNT` | 기관추천 예비자 접수건수 |
| `TRANSR_INSTT_ENFSN_CNT` | 이전기관 접수건수 |
| `SUBSCRPT_RESULT_NM` | 청약결과 |

</details>

### getUrbtyOfctlLttotPblancCmpet — 오피스텔/도시형/민간임대/생활숙박 경쟁률

<details>

<summary><h3><strong>수신 데이터 key값</strong></h3></summary>

| key | 의미 |
|-----|------|
| `HOUSE_MANAGE_NO` | 주택관리번호 |
| `PBLANC_NO` | 공고번호 |
| `MODEL_NO` | 모델번호 |
| `HOUSE_TY` | 주택형 |
| `SUPLY_HSHLDCO` | 공급세대수 |
| `RESIDNT_PRIOR_AT` | 거주자 우선여부 |
| `RESIDNT_PRIOR_SENM` | 공급구분명 |
| `REQ_CNT` | 접수건수 |
| `CMPET_RATE` | 경쟁률 |

</details>

### getPblPvtRentLttotPblancCmpet — 공공지원 민간임대 경쟁률

- 조건: `HOUSE_MANAGE_NO`, `PBLANC_NO`, `SPSPLY_KND_CODE` (`00` 일반, `SY` 청년, `SN` 신혼, `SO` 고령자)

<details>

<summary><h3><strong>수신 데이터 key값</strong></h3></summary>

| key | 의미 |
|-----|------|
| `HOUSE_MANAGE_NO` | 주택관리번호 |
| `PBLANC_NO` | 공고번호 |
| `MODEL_NO` | 모델번호 |
| `HOUSE_TY` | 주택형 |
| `SUPLY_HSHLDCO` | 공급세대수 |
| `SPSPLY_KND_CODE` | 공급유형코드 |
| `SPSPLY_KND_NM` | 공급유형 |
| `SPSPLY_KND_HSHLDCO` | 배정세대수(공급유형별) |
| `REQ_CNT` | 접수건수 |
| `CMPET_RATE` | 경쟁률 |

</details>

### getCancResplLttotPblancCmpet — 취소후재공급 경쟁률

<details>

<summary><h3><strong>수신 데이터 key값</strong></h3></summary>

| key | 의미 |
|-----|------|
| `HOUSE_MANAGE_NO` | 주택관리번호 |
| `PBLANC_NO` | 공고번호 |
| `MODEL_NO` | 모델번호 |
| `HOUSE_TY` | 주택형 |
| `SUPLY_HSHLDCO` | 공급세대수 |
| `NORMAL_HSHLDCO` | 일반공급 배정세대수 |**
| `MNYCH_HSHLDCO` | 다자녀가구 배정세대수 |
| `NWWDS_HSHLDCO` | 신혼부부 배정세대수 |
| `LFE_FRST_HSHLDCO` | 생애최초 배정세대수 |
| `OLD_PARNTS_SUPORT_HSHLDCO` | 노부모부양 배정세대수 |
| `INSTT_RECOMEND_HSHLDCO` | 기관추천 배정세대수 |
| `NORMAL_REQ_CNT` | 일반공급 접수건수 |
| `MNYCH_REQ_CNT` | 다자녀가구 접수건수 |
| `NWWDS_REQ_CNT` | 신혼부부 접수건수 |
| `LFE_FRST_REQ_CNT` | 생애최초 접수건수 |
| `OLD_PARNTS_SUPORT_REQ_CNT` | 노부모부양 접수건수 |
| `INSTT_RECOMEND_REQ_CNT` | 기관추천 접수건수 |
| `NORMAL_CMPET_RATE` | 일반공급 경쟁률 |
| `MNYCH_CMPET_RATE` | 다자녀가구 경쟁률 |
| `NWWDS_CMPET_RATE` | 신혼부부 경쟁률 |
| `LFE_FRST_CMPET_RATE` | 생애최초 경쟁률 |
| `OLD_PARNTS_SUPORT_CMPET_RATE` | 노부모부양 경쟁률 |
| `INSTT_RECOMEND_CMPET_RATE` | 기관추천 경쟁률 |

</details>

### getRemndrLttotPblancCmpet — 잔여세대 경쟁률

- 조건: `HOUSE_MANAGE_NO`, `PBLANC_NO`, `REMNDR_HSHLD_PBLANC_TYCD` (`01` 사후, `02` 사전)

<details>

<summary><h3><strong>수신 데이터 key값</strong></h3></summary>

| key | 의미 |
|-----|------|
| `HOUSE_MANAGE_NO` | 주택관리번호 |
| `PBLANC_NO` | 공고번호 |
| `REMNDR_HSHLD_PBLANC_TYCD` | 사전/사후 구분 |
| `HOUSE_TY` | 주택형 |
| `SUPLY_HSHLDCO` | 공급세대수 |
| `REQ_CNT` | 접수건수 |
| `CMPET_RATE` | 경쟁률 |

</details>

### getOPTLttotPblancCmpet — 임의공급 경쟁률

<details>

<summary><h3><strong>수신 데이터 key값</strong></h3></summary>

| key | 의미 |
|-----|------|
| `HOUSE_MANAGE_NO` | 주택관리번호 |
| `PBLANC_NO` | 공고번호 |
| `HOUSE_TY` | 주택형 |
| `SUPLY_HSHLDCO` | 공급세대수 |
| `REQ_CNT` | 접수건수 |
| `CMPET_RATE` | 경쟁률 |

</details>

## 한국토지주택공사 청약센터 공지사항별 상세정보 조회

- 포털: [data.go.kr/15058449](https://www.data.go.kr/data/15058449/openapi.do)
- 요청: `GET https://apis.data.go.kr/B552555/lhNoticeDtlInfo1/getNoticeDtlInfo1`
- 승인: 개발·운영 자동승인, 개발 트래픽 10,000/일, 무료, 이용허락 제한 없음
- 형식: JSON
- **선행 API 필요**: [청약센터 공지사항 목록](https://www.data.go.kr/data/15058222/openapi.do) `getNoticeInfo1` 응답의 `CCR_CNNT_SYS_DS_CD`, `BBS_SN`
- 모집공고 목록/주택형 API가 아니라 **LH 청약센터 게시판 공지** 상세(제목·본문 등)

### 요청 파라미터

| key | 필수 | 의미 |
|-----|------|------|
| `serviceKey` | 필 | 인증키 (URL Encode) |
| `CCR_CNNT_SYS_DS_CD` | 필 | 고객센터연계시스템구분코드 (목록 응답값) |
| `BBS_SN` | 필 | 공지 번호 (목록 응답값, 예: `90000001`) |

### 수신 데이터 key값

<details>

<summary><h3><strong>수신 데이터 key값</strong></h3></summary>

| key | 의미 |
|-----|------|
| `SS_CODE` | 결과코드 (`Y` 등) |
| `RS_DTTM` | 출력일시 |
| `AIS_TP_CD_NM` | 유형 (예: 국민임대) |
| `BBS_TL` | 제목 |
| `DEP_NM` | 담당부서 |
| `BBS_WOU_DTTM` | 등록일 |
| `INQ_CNT` | 조회수 |
| `BBS_DTL_CTS` | 공지 내용 |

</details>

- 포털 설명에는 “상세내용, 첨부파일 목록”이라고 하나, 공개 응답 표에는 첨부 필드가 없음 → 실응답 중첩/별도 키가 있는지 호출 검증 필요
- 목록 API는 `LINK_URL`로 청약센터 웹 상세도 제공

#### 프로젝트 적합성

| 용도 | 판단 |
|---|---|
| FR-03 공고 수집(분양·임대 모집공고) | **부적합.** 공지사항이지 모집공고·주택형 데이터 아님 |
| 추첨 결과·제도 안내 등 공지 모니터링 | 보조로 가능. 목록→상세 2단 호출 |
| 마이홈/청약홈 대체 | **불가** |

- PoC에서 LH 계열 API는 승인 키에도 HTTP 403/본문 코드 30이 난 적 있음 → 이 API도 동일 권한 이슈 가능. 인증키로 실호출 확인 필요

## 한국토지주택공사 분양임대공고별 공급정보 조회 서비스

- 포털: [data.go.kr/15056765](https://www.data.go.kr/data/15056765/openapi.do)
- 요청: `GET https://apis.data.go.kr/B552555/lhLeaseNoticeSplInfo1/getLeaseNoticeSplInfo1`
- 승인: 개발·운영 자동승인, 개발 트래픽 10,000/일, 무료, 이용허락 제한 없음
- 형식: JSON
- **선행 API 필요**: [분양임대공고문 조회](https://www.data.go.kr/data/15058530/openapi.do) `lhLeaseNoticeInfo1`에서 `PAN_ID`, `SPL_INF_TP_CD`, `CCR_CNNT_SYS_DS_CD`, `UPP_AIS_TP_CD`, (선택) `AIS_TP_CD`
  - 포털 목록 응답 표에는 `DTL_URL` 위주. 실제 JSON/`DTL_URL` 쿼리에 `PAN_ID`·연계코드가 실리는지 PoC·가이드로 확인 (기존 PoC: `DTL_URL`의 `PAN_ID` 10/10 웹 원문 연결)
- 특정 공고의 **공급정보(주택형/필지/상가호 목록)** 조회. 유형 예: 토지, 공공분양·공공임대, 신혼희망타운, 국민·영구·행복주택, 매입·전세임대, 상가 등

### 요청 파라미터

| key | 필수 | 의미 |
|-----|------|------|
| `ServiceKey` | 필 | 인증키 |
| `SPL_INF_TP_CD` | 필 | 공급정보구분코드 (공고문 응답값, 예: `010`) |
| `CCR_CNNT_SYS_DS_CD` | 필 | 고객센터연계시스템구분코드 (예: `01`) |
| `PAN_ID` | 필 | 공고아이디 |
| `UPP_AIS_TP_CD` | 필 | 상위매물유형코드 (공고문: `01` 토지, `05` 분양주택, `06` 임대주택, `13` 주거복지, `22` 상가, `39` 신혼희망타운) |
| `AIS_TP_CD` | 옵 | 매물유형코드 |

### 수신 데이터 key값 (포털 샘플 = 토지 공급 예시)

<details>

<summary><h3><strong>수신 데이터 key값</strong></h3></summary>

| key | 의미 |
|-----|------|
| `SS_CODE` | 결과코드 |
| `RS_DTTM` | 출력일시 |
| `LND_US_DS_CD_NM` | 공급용도 |
| `LGDN_DTL_ADR` | 소재지 |
| `LNO` | 지번 |
| `AR` | 면적 |
| `SPL_XPC_AMT` | 예정가격 |

</details>

- **중요**: 포털에 공개된 출력 표는 토지 샘플. 임대·분양 주택형은 `SPL_INF_TP_CD`별로 응답 스키마가 달라질 수 있음 (세대수·보증금 등). 활용가이드(`OpenAPI활용가이드_...공급정보조회_20260202.docx`)·실측으로 유형별 키 확정 필요
- 응답 래퍼에 `dsSch` / `resHeader` 같은 중첩 구조가 관측된 사례 있음 → 평탄한 `data[]`가 아닐 수 있음
- 사전청약 전용은 별도 API: [15124601](https://www.data.go.kr/data/15124601/openapi.do)

#### 프로젝트 적합성

| 용도 | 판단 |
|---|---|
| LH 공고의 주택형·필지·가격 보완 | **조건부 적합.** 공고문 목록과 연쇄 호출 후 유형별 필드 매핑 필요 |
| 공공임대 MVP 주원천 | **마이홈 우선.** LH는 원문 링크·보완용 (기존 조사 S4) |
| 단독으로 공고 수집 | **불가.** `PAN_ID` 등 선행 조회 필수 |
| 자격·가점 규칙 | **없음** |

- PoC: LH 공고문 API HTTP 403/코드 30 → 공급정보도 같은 차단 가능. 키·활용신청 범위를 확인한 뒤 샘플 호출 권장
- 공고 원문 PDF/첨부는 이 API가 아니라 `lhLeaseNoticeDtlInfo1`(공고 상세) 쪽이 후보

## 한국부동산원_청약홈_APT 분양정보

- key 값이 한글이라는 점만 다름

- 금액, 가점등의 정보는 별도로 확인해야됨

## 경기도_신규_민간아파트 분양 가격 현황

- 면적대의 가격 통계 나옴

`<row>
<SUM_YY>2016</SUM_YY>
<SUM_MT>6</SUM_MT>
<SIDO_NM>경기</SIDO_NM>
<SCALE_DIV_NM>전용면적 85제곱미터초과 102제곱미터이하</SCALE_DIV_NM>
<LOTOUT_PC>3334</LOTOUT_PC>
</row>`

