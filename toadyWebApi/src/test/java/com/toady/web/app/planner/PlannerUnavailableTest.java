package com.toady.web.app.planner;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** planner 컨트롤러의 DB 장애 응답: JSON API는 503 JSON, 공개 HTML 페이지(produces=text/html)는 503 HTML 오류 화면. */
class PlannerUnavailableTest {
    @RestController
    static class Probe {
        @GetMapping(value = "/probe/html", produces = "text/html;charset=UTF-8")
        String html() {
            throw new DataAccessResourceFailureException("db down");
        }

        @GetMapping("/probe/json")
        String json() {
            throw new CannotCreateTransactionException("pool exhausted");
        }
    }

    final MockMvc mvc = MockMvcBuilders.standaloneSetup(new Probe())
            .setControllerAdvice(new PlannerExceptionHandler())
            .build();

    @Test
    void htmlPagesAnswerWithHtmlErrorPageOnDbFailure() throws Exception {
        mvc.perform(get("/probe/html").accept(MediaType.TEXT_HTML))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("잠시 문제가 생겼어요")));
    }

    @Test
    void jsonApisAnswerWithUnavailableJsonWhenTransactionCannotStart() throws Exception {
        mvc.perform(get("/probe/json").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.resultCode").value("UNAVAILABLE"));
    }
}
