# 마이청약 데이터 API PoC

2026-11-25 기준. 공고·주택형·시설 파일을 검증하고 제한된 API 요청을 재실행하기 위한 Python 조사 폴더입니다.

## 결과 읽는 순서

1. [회의 공유용 최종 보고서](reports/회의_공유용_최종_보고서.md)
2. [API 검증 결과](reports/API_검증_결과.md) · [데이터 품질 분석](reports/데이터_품질_분석.md)
3. [기능별 구현 가능성](reports/기능별_구현_가능성.md) · [데이터 필드 명세서](reports/데이터_필드_명세서.md)
4. [API 키 발급 가이드](reports/API_키_발급_가이드.md)

## Windows PowerShell에서 재실행

Python 3.10 이상과 표준 라이브러리를 사용합니다.

```powershell
Set-Location './research/data-api-poc'
$env:PYTHONUTF8 = '1'
python -m unittest discover -s tests
python -m scripts.download
python -m scripts.analyze --as-of 2026-11-25 --radius 500
```

저장소 루트에서 이 명령을 시작합니다. 다운로드는 실행 시점의 제공본을
받습니다. 실행 후 원본은 `data/raw`, 파일별 SHA-256과 크기는
`data/processed/files.json`에 생성됩니다. `school.json`과 `parks.json`은
포털 다운로드 화면의 JSON 행을 모은 파일입니다. 앱 키 없이 실행됩니다.

```powershell
python -m scripts.download bus.csv parks.json health.zip lh_complex.csv childcare.csv
python -m scripts.download shops.zip
python -m scripts.analyze --as-of 2026-11-25 --radius 500
```

상가 ZIP은 약 349MB입니다. 분석은 서울·경기 두 CSV를 스트리밍합니다. `quality.json`은 데이터별 모든 필드·관측 타입·빈값·키·좌표 통계, `poc.json`은 실제 공고 필터와 주변 시설 결과, `address_sample.json`은 공고 주소 후보 30건입니다.

## 실호출

처음에는 `.env.example`을 `.env`로 복사합니다. 키 발급과 승인 방법은 [발급 가이드](reports/API_키_발급_가이드.md)를 따릅니다.

```powershell
python -m scripts.live --as-of 2026-11-25 --unauthenticated-errors
python -m scripts.live --as-of 2026-11-25 --geo --walk
```

`--unauthenticated-errors`는 공공 키가 없을 때 네 가지 대표 API의 인증 오류를 1회씩 확인합니다. 키가 있으면 청약홈 2페이지·상세 1건·주택형·과거 1회, 최근 임대 2페이지, LH 임대 최대 2페이지와 제목으로 최대 10건 추가 비교, 경쟁률·가점 및 실거래 표본을 요청합니다. 주소·도보 스위치를 켜면 발급된 지도 키로만 추가 요청합니다. 지도 응답의 좌표·경로는 파일로 남기지 않습니다. 도보 거리와 시간은 표준 출력에서만 확인하며 비교 결과의 영구 보관은 제공처 약관을 확인합니다. `live_summary.json`에는 응답 성공 여부, 허용되는 공공 데이터의 제한된 표본과 지도 검증 상태가 기록됩니다.

공개 파일 라이선스와 출처는 보고서에 기록했습니다. 출처표시가 필요한 서울시·HIRA 파일을 활용할 때 보고서의 제공기관과 링크를 함께 표시합니다. `.env`, 다운로드 파일 및 가공 결과는 Git에서 제외합니다.

### 추가 확인 명령

    python -m scripts.followup --as-of 2026-11-25
    python -m scripts.naver_hub
    python -m scripts.naver_maps --limit 30
    python -m scripts.report_fields

followup은 공고 100건과 표본 주택형, 마이홈 페이지, 청약홈 경쟁률·가점, 승인 상태, 마이홈에서 연결한 LH 공식 웹 상세 10건을 검사합니다. 네이버 두 스크립트는 각각 발급 제품에 맞는 키 쌍을 사용합니다. 산출물에는 지도사의 원본 응답을 저장하지 않았습니다.
