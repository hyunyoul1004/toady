package com.toady.web.app.community;

import static org.junit.jupiter.api.Assertions.*;

import com.toady.web.app.operation.Sanctions;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

/** 쪽지·이야기 쓰기 정지 끝 시각 문구: 기한 없음(관리자가 2099-12-31로 저장), 다음 해, 올해. */
class DmSuspensionTextTest {
    static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 4, 10, 0);

    @Test
    void indefiniteSuspensionShowsContactInsteadOfFakeDate() {
        String text = DmService.suspendedMessage(LocalDateTime.of(2099, 12, 31, 23, 59), NOW);
        assertEquals("운영 정책 위반으로 쪽지를 보낼 수 없는 계정이에요. 문의는 dukkeoba@gmail.com으로 보내 주세요.", text);
        assertFalse(text.contains("12월 31일"), text);
        assertTrue(Sanctions.indefinite(null));
    }

    @Test
    void nextYearEndShowsTheYear() {
        assertEquals(
                "운영 정책 위반으로 2027년 1월 3일 09:30까지 쪽지를 보낼 수 없어요.",
                DmService.suspendedMessage(LocalDateTime.of(2027, 1, 3, 9, 30), NOW));
    }

    @Test
    void sameYearEndOmitsTheYear() {
        assertEquals(
                "운영 정책 위반으로 12월 11일 10:00까지 쪽지를 보낼 수 없어요.",
                DmService.suspendedMessage(LocalDateTime.of(2026, 12, 11, 10, 0), NOW));
        assertEquals("12월 11일 10:00", Sanctions.untilText(LocalDateTime.of(2026, 12, 11, 10, 0), NOW));
    }
}
