package com.toady.admin

import com.toady.admin.operations.OperationsService
import org.junit.jupiter.api.Test
import java.time.LocalDateTime
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** 자동 수집 멈춤 판단: 일정의 cron으로 예정 시각을 구해, 그 뒤 자동 성공이 없을 때만 확인 필요로 본다. */
class OperationsServiceTest {
    // 2026-12-04는 금요일이다.
    private val now = LocalDateTime.of(2026, 12, 4, 12, 0)
    private val longAgo = LocalDateTime.of(2026, 1, 1, 0, 0)

    @Test
    fun `just enabled schedule is not stale before its first run`() {
        // 매일 03:15 일정을 오늘 11:00에 켰다. 오늘 03:15 실행은 켜기 전이므로 놓친 것이 아니다.
        assertNull(OperationsService.missedRun("0 15 3 * * *", now.minusHours(1), null, now))
        // 03:20에 켠 직후(예정 시각 전)에도 마찬가지다.
        val early = LocalDateTime.of(2026, 12, 4, 3, 20)
        assertNull(OperationsService.missedRun("0 15 3 * * *", early.minusMinutes(5), null, early))
    }

    @Test
    fun `weekly schedule is not stale in the middle of the week`() {
        // 매주 월요일 04:00 일정이 월요일(11-30) 04:40에 성공했다. 금요일 정오에도 정상이다(예전 30시간 기준이면 오탐).
        val monday = LocalDateTime.of(2026, 11, 30, 4, 40)
        assertNull(OperationsService.missedRun("0 0 4 * * MON", longAgo, monday, now))
        // 지난주 월요일 성공뿐이면 이번 월요일 실행을 놓친 것이다.
        assertEquals(
            LocalDateTime.of(2026, 11, 30, 4, 0),
            OperationsService.missedRun("0 0 4 * * MON", longAgo, monday.minusDays(7), now),
        )
    }

    @Test
    fun `daily schedule that missed its run is stale`() {
        val yesterday = LocalDateTime.of(2026, 12, 3, 3, 40)
        assertEquals(
            LocalDateTime.of(2026, 12, 4, 3, 15),
            OperationsService.missedRun("0 15 3 * * *", longAgo, yesterday, now),
        )
        assertEquals(
            LocalDateTime.of(2026, 12, 4, 3, 15),
            OperationsService.missedRun("0 15 3 * * *", longAgo, null, now),
        )
        // 오늘 실행이 성공했으면 정상.
        assertNull(OperationsService.missedRun("0 15 3 * * *", longAgo, LocalDateTime.of(2026, 12, 4, 3, 50), now))
    }

    @Test
    fun `a run within the grace period is not judged yet`() {
        // 05:00에는 오늘 03:15 실행이 아직 유예 시간(6시간) 안이라 어제 실행만 본다.
        val morning = LocalDateTime.of(2026, 12, 4, 5, 0)
        assertNull(OperationsService.missedRun("0 15 3 * * *", longAgo, LocalDateTime.of(2026, 12, 3, 3, 30), morning))
    }

    @Test
    fun `several crons joined with a bar use the latest expected run`() {
        val cron = "0 0 * * * * | 0 */10 18-21 * * *"
        // 정오 기준 유예 6시간 전 = 06:00 정각 실행.
        assertEquals(LocalDateTime.of(2026, 12, 4, 6, 0), OperationsService.lastExpectedRun(cron, now.minusHours(6)))
        assertNull(OperationsService.missedRun(cron, longAgo, LocalDateTime.of(2026, 12, 4, 11, 5), now))
        assertEquals(
            LocalDateTime.of(2026, 12, 4, 6, 0),
            OperationsService.missedRun(cron, longAgo, LocalDateTime.of(2026, 12, 4, 5, 2), now),
        )
        // 저녁 시간대 10분 간격 cron이 더 늦은 예정 시각을 준다.
        assertEquals(
            LocalDateTime.of(2026, 12, 4, 21, 50),
            OperationsService.lastExpectedRun(cron, LocalDateTime.of(2026, 12, 4, 21, 55)),
        )
    }
}
