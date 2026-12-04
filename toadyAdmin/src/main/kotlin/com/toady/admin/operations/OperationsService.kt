package com.toady.admin.operations

import com.toady.admin.Kst
import com.toady.admin.jobs.JobKind
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowCallbackHandler
import org.springframework.scheduling.support.CronExpression
import org.springframework.stereotype.Service
import java.sql.Date
import java.sql.Timestamp
import java.time.LocalDateTime

/**
 * 공고 데이터·주변 시세 비교·웹 푸시 운영 상태. 모두 조회 전용이다.
 * 테이블이 아직 없는 환경에서도 화면이 열리도록 항목별로 실패를 따로 처리한다.
 * 읽는 테이블: TB_SCHEDULER_ADMIN_JOB(수집 이력), 공고·경쟁률 테이블, TB_PRICE_GAP(시세 비교), TB_PUSH_SUBSCRIPTION(푸시 구독).
 * 호출: AdminController의 운영 상태 화면(/admin/operations)과 대시보드.
 */
// @Service: 업무 로직 빈.
@Service
class OperationsService(
    private val jdbc: JdbcTemplate,
) {
    /** 공고 유형별 저장 건수와 마지막으로 새 행이 생긴 시각(REG_DT는 기존 행을 갱신해도 바뀌지 않는다). */
    data class Collection(
        val label: String,
        val total: Long?,
        val lastInserted: LocalDateTime?,
    )

    /**
     * 수집 작업 종류별 마지막 실행 결과. 수집이 멈췄는지는 이 이력으로 판단한다.
     * 마지막 실행이 실패·중단이면 이후 성공 여부와 관계없이 확인이 필요하다.
     * 자동 일정이 켜진 작업은 cron으로 계산한 '지났어야 할 실행 시각' 이후 자동 실행 성공이 없으면 멈춘 것으로 본다(missedAutoRun, missedRun 참고).
     * 멈춤 판단은 자동 실행(JOB_SOURCE='SCHEDULE') 이력만 본다. 최근에 수동으로 돌려 성공했어도 자동 일정이 죽어 있으면 드러나야 하기 때문이다.
     * autoScheduled는 자동 일정이 켜져 있는지(스케줄러에 연결하지 못하면 자동 실행 이력이 있는지)다.
     * 스케줄러에 연결하지 못해 cron을 모르면 자동 성공이 FALLBACK_DAYS일 넘게 없을 때만 멈춘 것으로 본다(autoOverdue).
     */
    data class LastRun(
        val kind: String,
        val status: String?,
        val finishedAt: LocalDateTime?,
        val lastSuccess: LocalDateTime?,
        val jobId: String? = null,
        val source: String? = null,
        val message: String? = null,
        val lastAutoSuccess: LocalDateTime? = null,
        val autoScheduled: Boolean = false,
        val missedAutoRun: LocalDateTime? = null,
        val autoOverdue: Boolean = false,
    ) {
        val kindLabel
            get() = JobKind.label(kind)

        val sourceLabel
            get() =
                when (source) {
                    "SCHEDULE" -> "자동"
                    "MANUAL" -> "수동"
                    else -> source ?: ""
                }

        val health
            get() =
                when {
                    status == "FAILED" -> {
                        "FAILED"
                    }

                    status == "INTERRUPTED" || status == "CANCELLED" -> {
                        "INTERRUPTED"
                    }

                    status in listOf("QUEUED", "RUNNING", "WAITING") -> {
                        "RUNNING"
                    }

                    autoScheduled && (missedAutoRun != null || autoOverdue) -> {
                        "STALE"
                    }

                    else -> {
                        "OK"
                    }
                }

        val healthLabel
            get() =
                when (health) {
                    "FAILED" -> "실패 · 확인 필요"
                    "INTERRUPTED" -> "중단됨"
                    "RUNNING" -> "실행 중"
                    "STALE" -> if (missedAutoRun != null) "예정된 자동 수집 이후 성공 기록 없음" else "자동 수집 ${FALLBACK_DAYS}일 넘게 성공 없음"
                    else -> "정상"
                }

        val stale
            get() = health == "FAILED" || health == "STALE"
    }

    /** 시세 비교 상태별 공고 수(READY·NO_LOCATION 등은 API가 정한 값). */
    data class GapStatus(
        val status: String,
        val count: Long,
        val latest: LocalDateTime?,
    ) {
        val label
            get() =
                when (status) {
                    "READY" -> "비교 가능"
                    "NO_LOCATION" -> "위치 미확인"
                    "NO_TRADES" -> "거래 부족"
                    "UNAVAILABLE" -> "제공처 실패·재시도"
                    "LAND_LEASE" -> "토지임대부(비교 제외)"
                    else -> status
                }
    }

    data class GapRow(
        val id: String,
        val status: String,
        val dong: String?,
        val area: Int?,
        val supply: Long?,
        val confidence: String?,
        val computedAt: LocalDateTime?,
    )

    /** 웹 푸시 구독 현황. topics는 구독자가 고른 생활권별 구독 수 상위 12개. */
    data class Push(
        val total: Long,
        val members: Long,
        val withAreas: Long,
        val successWeek: Long,
        val failingToday: Long,
        val lastDigest: LocalDateTime?,
        val topics: List<Pair<String, Long>>,
    )

    data class Report(
        val runs: List<LastRun>?,
        val collections: List<Collection>,
        val gaps: List<GapStatus>?,
        val recentGaps: List<GapRow>,
        val push: Push?,
    )

    /** 켜진 자동 일정 하나. cron은 '|'로 이은 여러 개일 수 있고, updatedAt은 스케줄러가 설정을 마지막으로 저장한 시각이다. */
    data class AutoSchedule(
        val kind: String,
        val cron: String,
        val updatedAt: LocalDateTime?,
    )

    /** schedules: 자동 일정이 켜진 작업들. 스케줄러에 연결하지 못해 모르면 null. */
    fun report(schedules: List<AutoSchedule>? = null): Report = Report(runs(schedules), collections(), gaps(), recentGaps(), push())

    /**
     * 작업 종류마다 가장 최근 실행 1건과 마지막 성공 시각(수동 포함)·마지막 자동 성공 시각을 붙인다.
     * 첫 쿼리는 '같은 종류 안에서 CREATED_AT이 가장 큰 행'만 고르는 상관 하위 쿼리다.
     */
    private fun runs(schedules: List<AutoSchedule>?): List<LastRun>? =
        try {
            val latest =
                jdbc
                    .query(
                        """
                        SELECT J.JOB_KIND, J.STATUS, J.FINISHED_AT, J.JOB_ID, J.JOB_SOURCE, J.MESSAGE FROM TB_SCHEDULER_ADMIN_JOB J
                        WHERE J.CREATED_AT = (SELECT MAX(X.CREATED_AT) FROM TB_SCHEDULER_ADMIN_JOB X WHERE X.JOB_KIND = J.JOB_KIND)

                        """.trimIndent(),
                    ) { r, _ ->
                        LastRun(
                            r.getString(1),
                            r.getString(2),
                            r.getTimestamp(3)?.toLocalDateTime(),
                            null,
                            r.getString(4),
                            r.getString(5),
                            r.getString(6),
                        )
                    }.associateBy { it.kind }
            val successes = HashMap<String, LocalDateTime>()
            val autoSuccesses = HashMap<String, LocalDateTime>()
            val autoKinds = HashSet<String>()
            jdbc.query(
                """
                SELECT JOB_KIND, MAX(CASE WHEN STATUS='SUCCEEDED' THEN FINISHED_AT END),
                       MAX(CASE WHEN STATUS='SUCCEEDED' AND JOB_SOURCE='SCHEDULE' THEN FINISHED_AT END),
                       SUM(CASE WHEN JOB_SOURCE='SCHEDULE' THEN 1 ELSE 0 END)
                FROM TB_SCHEDULER_ADMIN_JOB GROUP BY JOB_KIND
                """.trimIndent(),
                RowCallbackHandler { r ->
                    val kind = r.getString(1)
                    r.getTimestamp(2)?.let { successes[kind] = it.toLocalDateTime() }
                    r.getTimestamp(3)?.let { autoSuccesses[kind] = it.toLocalDateTime() }
                    if (r.getLong(4) > 0) autoKinds.add(kind)
                },
            )
            val now = Kst.now()
            val byKind = schedules?.associateBy { it.kind }
            val withSuccess = { r: LastRun ->
                val autoSuccess = autoSuccesses[r.kind]
                val schedule = byKind?.get(r.kind)
                r.copy(
                    lastSuccess = successes[r.kind],
                    lastAutoSuccess = autoSuccess,
                    autoScheduled = if (byKind != null) schedule != null else r.kind in autoKinds,
                    missedAutoRun = schedule?.let { missedRun(it.cron, it.updatedAt, autoSuccess, now) },
                    autoOverdue =
                        byKind == null &&
                            r.kind in autoKinds &&
                            (autoSuccess == null || autoSuccess.isBefore(now.minusDays(FALLBACK_DAYS))),
                )
            }
            // 작업 종류 순서(전체 → 공고 → 경쟁률 → 가점)대로 보여 준다.
            // 자동 일정은 켜져 있는데 실행 기록이 한 번도 없는 종류도 행을 만든다. 그래야 예정 시각이 지나도 돌지 않을 때 '멈춤'으로 드러난다.
            val row = { kind: String -> latest[kind] ?: if (byKind?.containsKey(kind) == true) LastRun(kind, null, null, null) else null }
            JobKind.entries.mapNotNull { k -> row(k.name)?.let(withSuccess) } +
                latest.values.filter { r -> JobKind.entries.none { it.name == r.kind } }.map(withSuccess)
        } catch (missing: DataAccessException) {
            null
        }

    /** 테이블별 행 수와 마지막 INSERT 시각. 없는 테이블은 값 없이 보인다. */
    private fun collections(): List<Collection> =
        TABLES.map { (label, table) ->
            try {
                jdbc
                    .query("SELECT COUNT(*), MAX(REG_DT) FROM $table") { r, _ ->
                        Collection(label, r.getLong(1), r.getTimestamp(2)?.toLocalDateTime())
                    }.first()
            } catch (missing: DataAccessException) {
                Collection(label, null, null)
            }
        }

    private fun gaps(): List<GapStatus>? =
        try {
            jdbc.query("SELECT STATUS, COUNT(*), MAX(COMPUTED_DT) FROM TB_PRICE_GAP GROUP BY STATUS ORDER BY STATUS") {
                r,
                _,
                ->
                GapStatus(r.getString(1), r.getLong(2), r.getTimestamp(3)?.toLocalDateTime())
            }
        } catch (missing: DataAccessException) {
            null
        }

    private fun recentGaps(): List<GapRow> =
        try {
            jdbc.query(
                "SELECT ANNOUNCEMENT_ID,STATUS,DONG,AREA,SUPPLY_MANWON,CONFIDENCE,COMPUTED_DT FROM TB_PRICE_GAP ORDER BY COMPUTED_DT DESC LIMIT 20",
            ) { r, _ ->
                GapRow(
                    r.getString(1),
                    r.getString(2),
                    r.getString(3),
                    r.getObject(4)?.let { (it as Number).toInt() },
                    r.getObject(5)?.let { (it as Number).toLong() },
                    r.getString(6),
                    r.getTimestamp(7)?.toLocalDateTime(),
                )
            }
        } catch (missing: DataAccessException) {
            emptyList()
        }

    private fun push(): Push? =
        try {
            val now = Kst.now()

            fun count(
                sql: String,
                vararg args: Any,
            ) = jdbc.queryForObject(sql, Long::class.java, *args) ?: 0L
            val topics = HashMap<String, Long>()
            jdbc.query(
                "SELECT AREA_SLUGS FROM TB_PUSH_SUBSCRIPTION WHERE AREA_SLUGS <> ''",
                RowCallbackHandler { r ->
                    r
                        .getString(1)
                        .split(',')
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .forEach { topics.merge(it, 1L, Long::plus) }
                },
            )
            Push(
                count("SELECT COUNT(*) FROM TB_PUSH_SUBSCRIPTION"),
                count("SELECT COUNT(*) FROM TB_PUSH_SUBSCRIPTION WHERE USER_SEQ IS NOT NULL"),
                count("SELECT COUNT(*) FROM TB_PUSH_SUBSCRIPTION WHERE AREA_SLUGS <> ''"),
                count(
                    "SELECT COUNT(*) FROM TB_PUSH_SUBSCRIPTION WHERE LAST_SUCCESS_DT >= ?",
                    Timestamp.valueOf(now.minusDays(7)),
                ),
                // 오늘 발송을 시도했는데 푸시 서비스가 받지 않은 구독(만료·차단 의심)
                count(
                    "SELECT COUNT(*) FROM TB_PUSH_SUBSCRIPTION WHERE LAST_ATTEMPT_DATE = ? AND (LAST_SUCCESS_DT IS NULL OR LAST_SUCCESS_DT < ?)",
                    Date.valueOf(now.toLocalDate()),
                    Timestamp.valueOf(now.toLocalDate().atStartOfDay()),
                ),
                jdbc
                    .queryForObject("SELECT MAX(LAST_DIGEST_DT) FROM TB_PUSH_SUBSCRIPTION", Timestamp::class.java)
                    ?.toLocalDateTime(),
                topics.entries
                    .sortedByDescending { it.value }
                    .take(12)
                    .map { it.key to it.value },
            )
        } catch (missing: DataAccessException) {
            null
        }

    companion object {
        /** 예정 시각이 지나고 이만큼은 기다린다. 실행 중이거나 오래 걸리는 수집을 멈춘 것으로 보지 않기 위해서다. */
        const val GRACE_HOURS = 6L

        /** 스케줄러에 연결하지 못해 cron을 모를 때, 자동 성공이 이 일수보다 오래 없으면 멈춘 것으로 본다(주 1회 일정도 오탐하지 않게). */
        const val FALLBACK_DAYS = 8L

        /** 이전 실행 시각을 찾을 때 거슬러 올라가 보는 구간. 짧은 구간부터 넓혀 자주 도는 cron도 반복이 많지 않게 한다. */
        private val LOOKBACK_HOURS = listOf(1L, 24L, 24L * 8, 24L * 32, 24L * 367, 24L * 366 * 5)

        /**
         * 자동 일정이 놓친 실행 시각. 없으면 null(정상).
         * 지금보다 GRACE_HOURS 이전에 예정됐던 가장 최근 실행 시각을 cron(여러 개면 '|'로 이은 것 모두)으로 구하고,
         * 그 뒤에 일정이 켜지거나 바뀌지 않았는데(updatedAt) 그 시각 이후 자동 실행 성공이 없으면 그 시각을 돌려준다.
         * 시각은 모두 한국시간 기준 LocalDateTime이다(스케줄러도 Asia/Seoul로 cron을 계산한다).
         */
        fun missedRun(
            cron: String,
            updatedAt: LocalDateTime?,
            lastAutoSuccess: LocalDateTime?,
            now: LocalDateTime,
        ): LocalDateTime? {
            val expected = lastExpectedRun(cron, now.minusHours(GRACE_HOURS)) ?: return null
            if (updatedAt != null && updatedAt.isAfter(expected)) return null
            // 타이머가 예정 시각보다 아주 조금 일찍 깨어나도 같은 실행으로 본다.
            if (lastAutoSuccess != null && !lastAutoSuccess.isBefore(expected.minusMinutes(1))) return null
            return expected
        }

        /** cron('|'로 여러 개 가능)이 at 이전(같은 시각 포함)에 마지막으로 실행됐어야 할 시각. 읽지 못하는 cron은 건너뛴다. */
        fun lastExpectedRun(
            cron: String,
            at: LocalDateTime,
        ): LocalDateTime? =
            cron
                .split('|')
                .map { it.trim() }
                .filter { CronExpression.isValidExpression(it) }
                .mapNotNull { previous(CronExpression.parse(it), at) }
                .maxOrNull()

        /** CronExpression에는 이전 시각 계산이 없어서, 구간 시작부터 next()로 at까지 따라간다. */
        private fun previous(
            expression: CronExpression,
            at: LocalDateTime,
        ): LocalDateTime? {
            for (hours in LOOKBACK_HOURS) {
                var fire: LocalDateTime = expression.next(at.minusHours(hours)) ?: continue
                if (fire.isAfter(at)) continue
                while (true) {
                    val following = expression.next(fire) ?: break
                    if (following.isAfter(at)) break
                    fire = following
                }
                return fire
            }
            return null
        }

        val TABLES =
            listOf(
                "APT" to "TB_APT_LTTOT_PBLANC_DETAIL",
                "오피스텔/도시형" to "TB_URBTY_OFCTL_LTTOT_PBLANC_DETAIL",
                "무순위·잔여세대" to "TB_REMNDR_LTTOT_PBLANC_DETAIL",
                "공공지원 민간임대" to "TB_PBL_PVT_RENT_LTTOT_PBLANC_DETAIL",
                "임의공급" to "TB_OPT_LTTOT_PBLANC_DETAIL",
                "APT 경쟁률" to "TB_APT_LTTOT_PBLANC_CMPET",
                "APT 당첨가점" to "TB_APT_LTTOT_PBLANC_SCORE",
            )
    }
}
