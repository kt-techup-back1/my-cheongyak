package kr.co.mycheongyak.common.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.common.web.ApiErrorResponse;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * 비회원 임시 답변·자격 분석처럼 <b>개인 데이터를 다루는 경로</b>에만 적용되는 보안 필터입니다.
 *
 * <h2>왜 필요한가요? (CSRF와 Origin)</h2>
 * 비회원 답변은 로그인 대신 브라우저 쿠키로 주인을 구분할 예정입니다. 브라우저는 다른 사이트에서 보낸 요청에도
 * 우리 사이트 쿠키를 자동으로 붙일 수 있어서, 악성 사이트가 사용자 몰래 "답변 삭제" 요청을 보낼 수 있습니다.
 * 이런 공격을 CSRF(사이트 간 요청 위조)라고 합니다.
 * 브라우저는 요청을 보낼 때 "어느 사이트에서 보냈는지"를 {@code Origin} 헤더에 붙이고, 웹페이지 스크립트는 이 값을
 * 마음대로 바꿀 수 없습니다. 그래서 쓰기 요청(POST·PUT·DELETE)의 Origin이 우리 서비스 주소와
 * <b>정확히 한 번, 정확히 같은 값</b>일 때만 통과시킵니다. 보안 요구사항(03_보안요구사항.md)에서 정한 방식입니다.
 *
 * <h2>처리 순서</h2>
 * <ol>
 *   <li>모든 응답에 {@code Cache-Control: no-store}를 붙입니다. 공용 PC의 브라우저 캐시나 중간 서버에
 *       개인 답변이 저장되지 않게 하기 위해서이며, 이후 오류 응답에도 그대로 유지됩니다.</li>
 *   <li>개발 환경에서 지원하지 않는 HTTP 메서드(예: PATCH)는 405와 허용 메서드 목록({@code Allow})으로 응답합니다.</li>
 *   <li>쓰기 메서드면 Origin을 검사하고, 다르면 {@code 403 REQUEST_ORIGIN_REJECTED}로 즉시 끝냅니다.</li>
 *   <li>Origin이 정확히 맞은 요청만 Spring Security 기본 CSRF 토큰 검사를 건너뛰게 표시합니다.</li>
 *   <li>다음 필터로 넘깁니다. 이후 {@code ApiSecurity}의 경로 허용 규칙(환경별 허용)이 적용됩니다.</li>
 * </ol>
 *
 * <h2>실패 사례로 배우기</h2>
 * {@code Origin: null}은 sandbox iframe, 로컬 파일 등 출처를 알 수 없는 곳에서 보내는 값입니다. 설정값이 실수로
 * {@code "null"}이면 이런 요청이 통과할 수 있었기 때문에, 설정이 {@code "null"}이거나 비어 있으면 항상 거절합니다
 * (Mutation 실험 M8로 확인, {@code PersonalRequestFilterTest}가 검증).
 *
 * <p>{@code OncePerRequestFilter}: 같은 요청이 내부 전달(예: /error)로 다시 들어와도 한 번만 실행되도록 보장하는 Spring 기본 클래스입니다.
 */
final class PersonalRequestFilter extends OncePerRequestFilter {
    private static final Set<String> CHECK_ORIGIN = Set.of("POST", "PUT", "DELETE");
    private static final String GUEST_ALLOW = "GET, HEAD, POST, PUT, DELETE, OPTIONS";
    private static final String ELIGIBILITY_ALLOW = "POST, OPTIONS";
    private static final Set<String> GUEST_METHODS = Set.of(GUEST_ALLOW.split(", "));
    private static final Set<String> ELIGIBILITY_METHODS = Set.of(ELIGIBILITY_ALLOW.split(", "));
    private final RequestMatcher personal;
    private final RequestMatcher guest;
    private final boolean development;
    private final String origin;
    private final ApiErrorResponse errors;

    /**
     * @param personal 이 필터를 적용할 개인 경로 묶음(임시 답변 + 자격 분석)
     * @param guest 임시 답변 경로(허용 메서드 목록이 자격 분석과 다르므로 따로 받음)
     * @param development 개발 프로필 여부. 405 안내는 개발 환경에서만 합니다
     * @param origin 허용할 정확한 서비스 출처(예: {@code http://localhost:8080})
     * @param errors JSON 오류 응답 작성기
     */
    PersonalRequestFilter(RequestMatcher personal, RequestMatcher guest, boolean development,
                          String origin, ApiErrorResponse errors) {
        this.personal = personal;
        this.guest = guest;
        this.development = development;
        this.origin = origin;
        this.errors = errors;
    }

    /** 개인 경로가 아니면 이 필터를 건너뜁니다(공고 상세 같은 공개 경로에는 적용하지 않음). */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !personal.matches(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        // 1. 개인 데이터 응답은 어디에도 저장되지 않게 합니다.
        response.setHeader("Cache-Control", "no-store");
        boolean guestPath = guest.matches(request);
        Set<String> methods = guestPath ? GUEST_METHODS : ELIGIBILITY_METHODS;
        // 2. 개발 환경에서는 잘못된 메서드를 405로 친절하게 알려 줍니다. (그 밖의 환경은 뒤의 인가 규칙에서 403)
        if (development && !methods.contains(request.getMethod())) {
            response.setHeader("Allow", guestPath ? GUEST_ALLOW : ELIGIBILITY_ALLOW);
            response.sendError(HttpServletResponse.SC_METHOD_NOT_ALLOWED);
            return;
        }
        // 3. 데이터를 바꾸는 요청만 Origin을 검사합니다.
        if (CHECK_ORIGIN.contains(request.getMethod())) {
            // 설정이 비었거나 "null"이면 무조건 거절, Origin 헤더는 정확히 1개이며 설정값과 같아야 합니다.
            // (Origin 헤더를 두 번 보내는 우회 시도도 List 비교로 막습니다.)
            if (origin.isBlank() || "null".equals(origin)
                    || !Collections.list(request.getHeaders("Origin")).equals(List.of(origin))) {
                ApiException rejected = ApiException.invalidOrigin();
                errors.write(response, rejected.status(), rejected.error());
                return;
            }
            // 4. The contract uses exact Origin checks for personal writes. Only this validated
            // request can proceed without the default token check.
            // (번역) 개인 쓰기 요청은 계약상 "정확한 Origin 검사"로 CSRF를 막습니다. 검증을 통과한 이 요청만
            // 기본 CSRF 토큰 검사를 건너뜁니다. 공고 상세 같은 다른 경로의 POST는 여전히 CSRF 검사로 403이 됩니다.
            CsrfFilter.skipRequest(request);
        }
        // 5. 다음 검문소로 넘깁니다.
        chain.doFilter(request, response);
    }
}
