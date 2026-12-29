package kr.co.mycheongyak.common.dev;

/**
 * 어떤 실행 환경(Spring 프로필)에서 개발용 기능을 열어 둘지 한곳에 모아 둔 상수입니다.
 *
 * <h2>프로필이란?</h2>
 * 같은 프로그램을 "내 PC", "팀 공용 DB", "자동 테스트", "발표 시연", "운영"에서 다르게 동작시키기 위한
 * 이름표입니다. 실행할 때 {@code --spring.profiles.active=local}처럼 지정합니다.
 * 개발용 {@code gradlew bootRun}만 지정이 없으면 local을 씁니다(build.gradle). jar 실행은 "지정 없음" 그대로입니다.
 *
 * <table>
 *   <caption>이 프로젝트의 프로필</caption>
 *   <tr><th>프로필</th><th>용도</th><th>미구현 API(501)·회원 프로필</th><th>Swagger·검증 화면</th></tr>
 *   <tr><td>local</td><td>내 PC + Docker Compose DB</td><td>열림</td><td>열림</td></tr>
 *   <tr><td>shared-dev</td><td>팀 공용 Supabase DB</td><td>열림</td><td>열림</td></tr>
 *   <tr><td>development, test</td><td>개발 서버, 통합 테스트</td><td>열림</td><td>열림</td></tr>
 *   <tr><td>demo</td><td>발표 시연</td><td>닫힘(403)</td><td>계약의 {@code demo.operationIds}에 승인한 API만 표시(현재 공고 목록·상세, 비회원 답변, 자격 분석. 추천·자격 요약·가점·시설·도보와 가입·로그인은 켜져 있을 때 추가)</td></tr>
 *   <tr><td>(지정 없음)</td><td>운영과 같은 가장 엄격한 기본값</td><td>닫힘(403)</td><td>닫힘(403)</td></tr>
 * </table>
 * <p>가입·로그인은 프로필이 아니라 {@code my-cheongyak.auth.sign-in-enabled} 설정으로 엽니다. 개발·demo는 켜져 있고,
 * 지정 없음(운영)은 demo에서 동작을 검증한 뒤 {@code SIGN_IN_ENABLED=true}로 켭니다.
 * 비회원 임시 답변·자격 분석은 {@code my-cheongyak.guest.api-enabled}로 엽니다. 개발·demo는 켜져 있고 운영은 꺼져 있습니다.
 * 맞춤 추천·자격 요약·가점·주변 시설·도보 경로도 같은 설정을 따르지만, 운영에서는 설정을 켜도 열리지 않습니다(#378).
 * 관심 공고는 {@code my-cheongyak.alerts.api-enabled}로 엽니다. 개발·demo는 켜져 있고 운영은 꺼져 있습니다.
 * 이메일 확인·비밀번호 재설정은 {@code my-cheongyak.auth.email-enabled}로 따로 엽니다. 개발은 켜져 있고 demo·운영은 꺼져 있습니다.
 *
 * <h2>왜 문자열 상수로 한곳에 모았나요?</h2>
 * 예전에는 클래스마다 프로필 조건을 따로 적어서, 한 곳만 고치면 시연 환경에 미완성 API가 노출될 수
 * 있었습니다. 실제로 1차 감사의 Mutation 실험(M5)에서 "모든 프로필에서 개발 경로를 연다"는 결함을
 * 넣었을 때 어떤 테스트도 실패하지 않았습니다. 지금은 이 상수 하나를 Controller의 {@code @Profile}과
 * {@code ApiSecurity}가 함께 사용하고, {@code ScaffoldingProfileIntegrationTest}가 기본·demo 환경에서
 * 경로가 닫혀 있는지 검증합니다.
 *
 * <h2>식 읽는 법</h2>
 * {@code |}는 "또는", {@code &}는 "그리고", {@code !}는 "아님"입니다.
 * {@code local,demo}처럼 여러 프로필을 함께 켜도 {@code & !demo} 때문에 시연에서는 개발 기능이 닫힙니다.
 *
 * <p>변경 주의: 이 값은 보안 경계입니다. 팀원이 임의로 바꾸지 말고 공통 기반 담당자와 협의하세요.
 * 기능을 완성해 501을 제거하는 PR에서는 해당 Controller의 {@code @Profile} 제거 여부를 함께 검토합니다.
 */
public final class ScaffoldingProfiles {
    /** 미구현 API와 아직 공개하지 않은 회원·관리자 API를 여는 개발 환경. demo가 함께 켜지면 닫힙니다. */
    public static final String DEVELOPMENT = "(local | shared-dev | development | test) & !demo";
    /** Swagger와 API 검증 화면을 여는 환경. 개발 환경 + demo(demo는 승인한 API만 표시). */
    public static final String DOCUMENTATION = "(" + DEVELOPMENT + ") | demo";

    /** 비회원 추천·분석·시설 API를 열 수 있는 환경(#378). 실제 공개는 {@code my-cheongyak.guest.api-enabled}가 정합니다. */
    public static final String GUEST_ANALYSIS = "(" + DEVELOPMENT + ") | demo";

    private ScaffoldingProfiles() { }
}
