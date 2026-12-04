package com.toady.web.core.security;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.toady.web.core.security.jwt.JwtProvider;
import com.toady.web.core.security.jwt.filter.JwtAuthenticationFilter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.transaction.CannotCreateTransactionException;

/** 토큰 확인 중 DB가 응답하지 않으면 로그아웃(401)이나 기본 500이 아니라 503 JSON으로 답한다. */
class JwtFilterUnavailableTest {
    private MockHttpServletResponse run(RuntimeException failure) throws Exception {
        JwtProvider provider = mock(JwtProvider.class);
        when(provider.getAuthentication(any(HttpServletRequest.class))).thenThrow(failure);
        FilterChain chain = mock(FilterChain.class);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/me/notices");
        request.addHeader("Authorization", "Bearer token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        new JwtAuthenticationFilter(provider).doFilter(request, response, chain);
        verifyNoInteractions(chain);
        return response;
    }

    @Test
    void transactionThatCannotStartAnswers503() throws Exception {
        MockHttpServletResponse response =
                run(new CannotCreateTransactionException("Could not open JPA EntityManager for transaction"));
        assertEquals(503, response.getStatus());
        assertTrue(response.getContentAsString().contains("UNAVAILABLE"), response.getContentAsString());
    }

    @Test
    void dataAccessFailureAnswers503() throws Exception {
        assertEquals(503, run(new DataAccessResourceFailureException("db down")).getStatus());
    }
}
