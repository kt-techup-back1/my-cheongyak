## 요약 (26.12.08 14:20 갱신)

- 결국 모집공고 게시글 파일이나 웹페이지를 파싱하여 데이터를 얻어야함
  - 면적, 가격, 가점요소 등
  - 한국부동산원_청약홈 분양정보 조회 서비스
    - 확인된 공고 전부 pdf 형식을 어떻게든 구할 수 있는것으로 파악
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

- 가점조건, 면적, 금액등 정보가 나오지 않음

- 분양 공고 게시글 존재 여부 정도만 알 수 있음

- PBLANC_URL 로 공고 정보 링크는 나옴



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

