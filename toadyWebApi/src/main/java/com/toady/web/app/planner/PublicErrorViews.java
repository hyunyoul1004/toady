package com.toady.web.app.planner;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.springframework.boot.autoconfigure.web.servlet.error.ErrorViewResolver;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.View;

/**
 * 브라우저(HTML 요청)가 받는 오류 화면. Spring 기본 'Whitelabel Error Page' 대신 공개 페이지와 같은 모양(PublicHtml.errorPage)을 준다.
 * BasicErrorController가 Accept: text/html 요청에만 이 화면을 쓰고, 앱의 API 요청(JSON)은 지금처럼 JSON 오류를 받는다.
 * 오류 내용(예외 메시지·경로)은 화면에 싣지 않는다.
 */
@Component
public class PublicErrorViews implements ErrorViewResolver {

    @Override
    public ModelAndView resolveErrorView(HttpServletRequest request, HttpStatus status, Map<String, Object> model) {
        ResponseEntity<String> page = page(status);
        View view = new View() {
            @Override
            public String getContentType() {
                return "text/html;charset=UTF-8";
            }

            @Override
            public void render(Map<String, ?> ignored, HttpServletRequest req, HttpServletResponse response)
                    throws Exception {
                response.setStatus(status.value());
                response.setContentType(getContentType());
                response.setHeader("Cache-Control", "no-store");
                response.getOutputStream().write(page.getBody().getBytes(StandardCharsets.UTF_8));
            }
        };
        ModelAndView errorView = new ModelAndView(view);
        errorView.setStatus(status);
        return errorView;
    }

    /** 상태별 문구. 404는 없는 주소, 그 밖의 4xx는 요청 문제, 5xx는 서버 쪽 일시 문제로 안내한다. */
    static ResponseEntity<String> page(HttpStatus status) {
        if (status == HttpStatus.NOT_FOUND)
            return PublicHtml.errorPage(
                    404,
                    "페이지를 찾을 수 없음 · TOADY",
                    "찾을 수 없는 페이지예요",
                    "주소가 바뀌었거나 없어진 페이지예요. 아래에서 청약 정보를 다시 찾아보세요.",
                    "/this-week",
                    "이번 주 청약 보기");
        if (status.is4xxClientError())
            return PublicHtml.errorPage(
                    status.value(),
                    "요청을 처리하지 못함 · TOADY",
                    "요청을 처리하지 못했어요",
                    "주소나 요청 내용이 올바르지 않아요. 처음 화면에서 다시 시작해 주세요.",
                    "/this-week",
                    "이번 주 청약 보기");
        return PublicHtml.errorPage(
                status.value(),
                "잠시 문제가 생겼어요 · TOADY",
                "잠시 문제가 생겼어요",
                "서비스를 업데이트하는 중이거나 연결이 잠시 끊겼어요. 1~2분 뒤 다시 시도해 주세요.",
                "/this-week",
                "이번 주 청약 보기");
    }
}
