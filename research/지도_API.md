- API key

    - 플랫폼 키 (REST API 키)

        - 웹에서 요청할때 쓰는 키

    - 어드민 키 (전체 사용 가능)

        - 앱의 관리자 권한을 인증하는 키

    - 인증키를 꼭 Header 의 Authrization 에 넣어줘야됨

        - 테스트할때는 어드민키만 입력

        - Authrization: "KakaoAK ee33c....." 이렇게 넣어야됨

- 카카오 맵 조회 순서도

    - API 정보 링크: `https://apis.map.kakao.com/web/guide/`

    1. 원하는 검색조건 설정

    2. [Spring] 카카오맵 API로 검색조건 넣어서 요청

    3. [Spring] 카카오맵 데이터 수신, 클라이언트에 전송

    4. [Client] 수신받은 카카오맵 데이터를 Kakao Maps Polyline 으로 표시

        - 예시 링크: `https://apis.map.kakao.com/web/sample/basicMap/`

