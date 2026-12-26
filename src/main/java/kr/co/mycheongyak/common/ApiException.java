package kr.co.mycheongyak.common;

/**
 * API 계약에 정해진 오류(상태 코드 + 오류 코드 + 사용자 메시지)를 표현하는 예외입니다.
 *
 * <h2>왜 필요한가요?</h2>
 * 오류 응답이 담당자마다 다르면(어떤 곳은 400에 {@code "BAD"}, 어떤 곳은 422에 {@code "invalid"})
 * 화면 개발자와 테스트가 오류를 일관되게 처리할 수 없습니다. OpenAPI 계약은 모든 오류를
 * {@code {"code": "...", "message": "..."}} 한 가지 모양으로 정했습니다. 이 클래스는 그 약속을
 * 코드로 고정합니다.
 *
 * <h2>어떻게 쓰나요? (정적 팩토리 메서드 패턴)</h2>
 * 생성자를 {@code private}으로 막고 {@link #invalidRequest()}, {@link #resourceNotFound()}처럼
 * 이름 있는 메서드로만 만들게 했습니다. 호출하는 쪽은 상태 코드 숫자나 오류 코드 문자열을 직접
 * 쓰지 않으므로 오타(예: {@code "RESOURCE_NOT_FOUN"})가 생길 수 없습니다.
 * <pre>
 *   서비스 코드:  throw ApiException.resourceNotFound();
 *   HTTP 응답:    404  {"code":"RESOURCE_NOT_FOUND","message":"요청한 공고 또는 공급 방식을 찾을 수 없습니다."}
 * </pre>
 *
 * <h2>던진 예외는 누가 응답으로 바꾸나요?</h2>
 * <ul>
 *   <li>Controller·Service에서 던지면 {@code common.web.ApiExceptionHandler}가 잡아 JSON 응답을 만듭니다.</li>
 *   <li>Security 필터처럼 Controller 밖에서는 {@code ApiErrorResponse}로 직접 응답을 씁니다.</li>
 * </ul>
 *
 * <h2>왜 RuntimeException을 상속하나요?</h2>
 * 체크 예외({@code Exception})를 쓰면 모든 메서드에 {@code throws}를 적어야 합니다. 이 예외는
 * "요청을 더 진행할 수 없음"을 알리는 용도이고 중간 계층이 복구할 일이 없으므로 언체크 예외로 둡니다.
 *
 * <h2>상태 코드를 숫자(int)로 들고 있는 이유</h2>
 * Spring Web의 {@code HttpStatus} 같은 웹 전용 타입에 의존하지 않으므로, 이 예외를 쓰는
 * {@code application}(서비스) 계층이 웹 프레임워크에 묶이지 않습니다. 계층 규칙은 {@code ArchitectureTest}가 검사합니다.
 *
 * <h2>팀원이 오류 코드를 추가할 때</h2>
 * 새 오류(예: 임시 답변의 {@code GUEST_DRAFT_NOT_FOUND}, 요청 제한 429)는 OpenAPI에 정의된 코드와
 * 메시지를 그대로 사용하는 새 정적 메서드를 추가합니다. 공통 클래스이므로 공통 기반 담당자의 리뷰를 받으세요.
 */
public final class ApiException extends RuntimeException {
    private final int status;
    private final String code;

    private ApiException(int status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    /** 400 · 경로 ID·쿼리·본문의 형식이나 값이 계약과 다를 때 사용합니다. 어떤 값이 틀렸는지는 노출하지 않습니다. */
    public static ApiException invalidRequest() {
        return new ApiException(400, "INVALID_REQUEST", "요청 형식 또는 값이 올바르지 않습니다.");
    }

    /**
     * 403 · 개인 데이터 변경 요청의 {@code Origin} 헤더가 서비스 주소와 정확히 같지 않을 때 사용합니다.
     * 다른 사이트가 사용자의 쿠키를 이용해 요청을 보내는 공격(CSRF)을 막기 위한 오류입니다.
     */
    public static ApiException invalidOrigin() {
        return new ApiException(403, "REQUEST_ORIGIN_REJECTED", "허용되지 않은 요청 출처입니다.");
    }

    /**
     * 404 · 형식은 맞지만 해당 공고·공급이 없거나, 다른 공고에 속한 공급·주택형을 섞어 요청했을 때 사용합니다.
     * "다른 공고 소속"도 404로 응답해 존재 여부를 추측하기 어렵게 합니다.
     */
    public static ApiException resourceNotFound() {
        return new ApiException(404, "RESOURCE_NOT_FOUND", "요청한 공고 또는 공급 방식을 찾을 수 없습니다.");
    }

    public static ApiException notificationNotFound() {
        return new ApiException(404, "RESOURCE_NOT_FOUND", "요청한 알림을 찾을 수 없습니다.");
    }

    /**
     * 501 · 스캐폴딩 단계에서 아직 팀원이 구현하지 않은 API가 반환합니다.
     * 기능을 완성하는 PR에서 이 호출을 실제 구현으로 바꾸고 관련 501 테스트 기대값도 함께 갱신합니다.
     */
    /** 비회원 초안이 없거나, 쿠키가 무효하거나, 만료된 경우. 세 경우를 구분해 알려 주지 않습니다. */
    public static ApiException guestDraftNotFound() {
        return new ApiException(404, "GUEST_DRAFT_NOT_FOUND", "임시 입력을 찾을 수 없습니다.");
    }

    public static ApiException guestDraftExists() {
        return new ApiException(409, "GUEST_DRAFT_EXISTS", "이미 유효한 임시 입력이 있습니다.");
    }

    /**
     * 401 · 회원 전용 API에 Access 토큰이 없거나 무효·만료·종료된 세션입니다. 원인을 구분해 알려 주지 않습니다
     * (03 보안 요구사항 "회원 인증 계약").
     */
    public static ApiException authenticationRequired() {
        return new ApiException(401, "AUTHENTICATION_REQUIRED", "로그인이 필요합니다.");
    }

    /** 403 · 로그인은 했지만 역할(예: ADMIN 전용) 또는 권한이 부족합니다. Origin 거절(REQUEST_ORIGIN_REJECTED)과 다른 코드입니다. */
    public static ApiException accessDenied() {
        return new ApiException(403, "ACCESS_DENIED", "접근 권한이 없습니다.");
    }

    /** 409 · 현재 자원 상태와 충돌합니다. 예: 프로필 revision이 다르거나 이미 진행 중인 수집이 있습니다. */
    public static ApiException stateConflict() {
        return new ApiException(409, "STATE_CONFLICT", "현재 상태와 충돌하는 요청입니다.");
    }

    /** 409 · 기존 프로필의 덮어쓰기에 동의하지 않았습니다. */
    public static ApiException profileExists() {
        return new ApiException(409, "PROFILE_EXISTS", "기존 프로필이 있습니다. 덮어쓸지 선택해 주세요.");
    }

    /** 409 · 이미 가입된 이메일입니다. */
    public static ApiException emailExists() {
        return new ApiException(409, "EMAIL_EXISTS", "이미 가입된 이메일입니다.");
    }

    /** 409 · 가입 주소가 없는 회원이 이메일 알림 채널을 켰습니다. */
    public static ApiException emailNotVerified() {
        return new ApiException(409, "EMAIL_NOT_VERIFIED", "이메일 주소가 없어 이메일 알림을 켤 수 없습니다.");
    }

    /** 503 · 필수 외부 연동이 준비되지 않았거나 일시적으로 실패했습니다. 공급자의 오류 원문은 담지 않습니다. */
    public static ApiException dependencyUnavailable() {
        return new ApiException(503, "DEPENDENCY_UNAVAILABLE", "외부 서비스를 지금 사용할 수 없습니다. 잠시 후 다시 시도해 주세요.");
    }

    public static ApiException notImplemented() {
        return new ApiException(501, "NOT_IMPLEMENTED", "아직 구현되지 않은 기능입니다.");
    }

    /** 응답에 사용할 HTTP 상태 코드(예: 404)입니다. */
    public int status() {
        return status;
    }

    /** 응답 본문으로 직렬화할 {@code {code, message}} 값을 만듭니다. 내부 원인(스택, SQL)은 포함하지 않습니다. */
    public ApiError error() {
        return new ApiError(code, getMessage());
    }

    /**
     * 모든 오류 응답 본문의 모양입니다. {@code record}는 값을 담기만 하는 불변 객체를 짧게 선언하는 Java 문법으로,
     * 생성자·getter({@code code()}, {@code message()})·{@code equals}를 컴파일러가 자동으로 만들어 줍니다.
     */
    public record ApiError(String code, String message) { }
}
