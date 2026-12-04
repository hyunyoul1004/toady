package com.toady.web.app.operation;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;

/** 숨김·안내 다시 읽기: 실패 간격 늘리기, 한 스레드만 읽기(나머지는 이전 값을 바로 받음), 컬럼 없음과 다른 오류 구분. */
class AnnouncementOverridesReloadTest {
    /** DB 대신 쓰는 JdbcTemplate. down이면 연결 실패, noLocation이면 LOCATION_ADDRESS 컬럼이 없는 예전 DB처럼 군다. */
    static class FakeJdbc extends JdbcTemplate {
        volatile boolean down;
        volatile boolean noLocation;
        volatile boolean hidden = true;
        volatile CountDownLatch entered;
        volatile CountDownLatch release;
        final AtomicInteger reads = new AtomicInteger();

        @Override
        public List<Map<String, Object>> queryForList(String sql) {
            if (down) throw new DataAccessResourceFailureException("connection refused");
            if (noLocation)
                throw new BadSqlGrammarException("probe", sql, new SQLException("Unknown column", "42S22", 1054));
            return List.of();
        }

        @Override
        public void query(String sql, RowCallbackHandler handler) {
            reads.incrementAndGet();
            if (entered != null) {
                entered.countDown();
                try {
                    release.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            if (down) throw new DataAccessResourceFailureException("connection refused");
            if (!hidden) return;
            try {
                ResultSet row = mock(ResultSet.class);
                String[] values = {"APT", "H1", "N1", "Y", null, "주소"};
                for (int i = 0; i < values.length; i++)
                    when(row.getString(i + 1)).thenReturn(values[i]);
                handler.processRow(row);
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    final FakeJdbc jdbc = new FakeJdbc();
    final AtomicLong now = new AtomicLong(1_000_000);
    final AnnouncementOverrides overrides = new AnnouncementOverrides(jdbc, now::get);

    @Test
    void failuresBackOffAndResetAfterSuccess() {
        assertTrue(overrides.hidden("APT", "H1", "N1"));
        jdbc.down = true;
        now.addAndGet(60_000);
        long[] expected = {5_000, 15_000, 30_000, 60_000, 60_000};
        for (long delay : expected) {
            assertTrue(overrides.hidden("APT", "H1", "N1"), "읽기에 실패해도 이전 값을 쓴다");
            assertEquals(delay, overrides.retryDelay());
            int reads = jdbc.reads.get();
            now.addAndGet(delay - 1);
            overrides.hidden("APT", "H1", "N1");
            assertEquals(reads, jdbc.reads.get(), "간격 안에서는 다시 읽지 않는다");
            now.addAndGet(1);
        }
        jdbc.down = false;
        jdbc.hidden = false;
        assertFalse(overrides.hidden("APT", "H1", "N1"));
        assertEquals(60_000, overrides.retryDelay(), "성공하면 1분 주기로 돌아간다");
        jdbc.down = true;
        now.addAndGet(60_000);
        overrides.hidden("APT", "H1", "N1");
        assertEquals(5_000, overrides.retryDelay(), "성공한 뒤 첫 실패는 다시 5초부터");
    }

    @Test
    void firstFailureDoesNotCountAsLoaded() {
        jdbc.down = true;
        assertFalse(overrides.hidden("APT", "H1", "N1"));
        assertEquals(5_000, overrides.retryDelay());
        // 한 번도 읽지 못한 동안은 실패가 이어져도 간격을 늘리지 않는다(숨김을 거르지 못하는 시간을 줄인다).
        for (int i = 0; i < 3; i++) {
            now.addAndGet(5_000);
            assertFalse(overrides.hidden("APT", "H1", "N1"));
            assertEquals(5_000, overrides.retryDelay());
        }
        jdbc.down = false;
        now.addAndGet(5_000);
        assertTrue(overrides.hidden("APT", "H1", "N1"), "5초 뒤 다시 읽어 숨김을 적용한다");
    }

    @Test
    void probeFailureOtherThanMissingColumnIsALoadFailure() {
        jdbc.noLocation = true;
        assertTrue(overrides.hidden("APT", "H1", "N1"), "컬럼이 없는 예전 DB는 주소 없이 읽는다");
        assertNull(overrides.get("APT", "H1", "N1").locationAddress());
        jdbc.noLocation = false;
        jdbc.down = true;
        now.addAndGet(60_000);
        int reads = jdbc.reads.get();
        overrides.hidden("APT", "H1", "N1");
        assertEquals(reads, jdbc.reads.get(), "연결 오류는 '컬럼 없음'으로 보고 본 읽기로 넘어가지 않는다");
        assertEquals(5_000, overrides.retryDelay());
    }

    @Test
    void otherCallersGetTheLastSnapshotWhileOneThreadReloads() throws Exception {
        assertTrue(overrides.hidden("APT", "H1", "N1"));
        now.addAndGet(60_000);
        jdbc.entered = new CountDownLatch(1);
        jdbc.release = new CountDownLatch(1);
        CompletableFuture<Boolean> loader = CompletableFuture.supplyAsync(() -> overrides.hidden("APT", "H1", "N1"));
        try {
            assertTrue(jdbc.entered.await(5, TimeUnit.SECONDS));
            int reads = jdbc.reads.get();
            // 다시 읽는 스레드가 DB에서 멈춘 동안 다른 호출은 기다리지 않고 이전 값을 받는다.
            Boolean other = CompletableFuture.supplyAsync(() -> overrides.hidden("APT", "H1", "N1"))
                    .get(1, TimeUnit.SECONDS);
            assertTrue(other);
            assertEquals(reads, jdbc.reads.get(), "동시에 두 번 읽지 않는다");
        } finally {
            jdbc.release.countDown();
        }
        assertTrue(loader.get(5, TimeUnit.SECONDS));
    }
}
