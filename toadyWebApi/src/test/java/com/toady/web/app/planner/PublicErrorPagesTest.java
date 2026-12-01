package com.toady.web.app.planner;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

/** 브라우저가 받는 오류 화면: 공개 페이지와 같은 모양(로고·메뉴·하단), 상태 코드 유지, 검색 제외, 오류 내용 미노출. */
class PublicErrorPagesTest {
    @Test
    void notFoundUsesPublicLayoutAndKeepsStatus() {
        var page = PublicErrorViews.page(HttpStatus.NOT_FOUND);
        assertEquals(404, page.getStatusCode().value());
        String html = page.getBody();
        assertTrue(html.contains("<meta name='robots' content='noindex'>"), html);
        assertTrue(html.contains("찾을 수 없는 페이지예요"));
        assertTrue(html.contains("class='site'") && html.contains("class='site-foot'"), "공개 페이지 머리·꼬리를 쓴다");
        assertTrue(html.contains("href='/'"), "첫 화면으로 가는 길을 준다");
    }

    @Test
    void serverErrorsShowRetryGuideWithoutDetails() {
        var page = PublicErrorViews.page(HttpStatus.INTERNAL_SERVER_ERROR);
        assertEquals(500, page.getStatusCode().value());
        assertTrue(page.getBody().contains("잠시 문제가 생겼어요"));
        assertFalse(page.getBody().contains("Exception"));
        assertEquals(
                400,
                PublicErrorViews.page(HttpStatus.BAD_REQUEST).getStatusCode().value());
    }

    @Test
    void errorPageEscapesText() {
        String html =
                PublicHtml.errorPage(404, "<t>", "<h>", "<m>", "/x'y", "<b>").getBody();
        assertFalse(html.contains("<h>") || html.contains("<m>") || html.contains("<b>"), html);
    }
}
