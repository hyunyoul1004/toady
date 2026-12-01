package com.toady.web.core.security;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * REST 인증 오류는 JSON으로 응답한다. 브라우저의 HTTP Basic 로그인 창을 요청하지 않는다.
 * SecurityConfig의 authenticationEntryPoint(401)·accessDeniedHandler(403)에서 부른다.
 * 응답 모양은 ResData({data, resultCode, resultMessage})와 맞췄다.
 */
public final class ApiSecurityError {
    public static final String AUTH_REQUIRED_CODE = "AUTH_REQUIRED";
    public static final String AUTH_REQUIRED_MESSAGE = "로그인이 필요하거나 로그인 정보가 만료되었습니다.";
    public static final String FORBIDDEN_MESSAGE = "접근 권한이 없어요.";
    public static final String UNAVAILABLE_MESSAGE = "일시적인 오류가 생겼어요. 잠시 후 다시 시도해 주세요.";

    private ApiSecurityError() {}

    /** 로그인이 필요한 주소에 토큰 없이(또는 만료된 토큰으로) 왔을 때. */
    public static void unauthorized(HttpServletResponse response) throws IOException {
        write(response, 401, AUTH_REQUIRED_CODE, AUTH_REQUIRED_MESSAGE);
    }

    /** 로그인은 했지만 권한이 모자랄 때. */
    public static void forbidden(HttpServletResponse response) throws IOException {
        write(response, 403, "FORBIDDEN", FORBIDDEN_MESSAGE);
    }

    /** 로그인 확인 중 DB가 잠깐 응답하지 않을 때. 로그아웃(401)으로 처리하지 않고 다시 시도하게 한다. */
    public static void unavailable(HttpServletResponse response) throws IOException {
        write(response, 503, "UNAVAILABLE", UNAVAILABLE_MESSAGE);
    }

    /** 지금 요청에 로그인 정보가 없거나 손님(anonymous)인지. @Secured 거부를 401/403으로 나눌 때 쓴다. */
    public static boolean anonymous() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication == null
                || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken;
    }

    private static void write(HttpServletResponse response, int status, String code, String message)
            throws IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        // 값은 이 클래스 내부의 상수이며, 사용자 입력을 JSON 문자열에 연결하지 않는다.
        response.getWriter()
                .write("{\"data\":null,\"resultCode\":\"" + code + "\",\"resultMessage\":\"" + message + "\"}");
    }
}
