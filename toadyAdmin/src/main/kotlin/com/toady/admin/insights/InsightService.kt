package com.toady.admin.insights

import com.toady.admin.Kst
import com.toady.admin.announcements.AnnouncementService
import org.springframework.dao.DataAccessException
import org.springframework.stereotype.Service

/**
 * 유입·커뮤니티 지표(3단계): 검색어(결과 0건 포함), 공유와 메신저 유입, 단지별 이야기 활성도.
 * 검색어는 방문자와 연결하지 않은 일별 건수(database.sql 27번 TB_SEARCH_STAT)만 읽는다.
 * 공유·메신저 유입은 대시보드 지표처럼 운영자 브라우저(ExclusionService)를 뺀다.
 * 읽는 테이블: TB_SEARCH_STAT, TB_USAGE_EVENT(share), TB_PAGE_VIEW(유입 사이트), TB_LTTOT_PBLANC_COMMENT, TB_USER_REPORT. 읽기 전용.
 * 호출: AdminController의 유입·커뮤니티 화면(/admin/insights).
 */
// @Service: 업무 로직 빈.
@Service
class InsightService(
    private val repository: InsightRepository,
    private val announcements: AnnouncementService,
) {
    data class Term(
        val term: String,
        val hits: Long,
    )

    data class Shared(
        val id: String,
        val name: String?,
        val shares: Long,
    ) {
        val adminPath
            get() = if (id.startsWith("tool/")) null else "/admin/announcements/$id"
    }

    data class Inflow(
        val host: String,
        val sessions: Long,
    )

    data class Story(
        val id: String,
        val name: String?,
        val roots: Long,
        val replies: Long,
        val writers: Long,
        val firstReplyMinutes: Long?,
        val reports: Long,
    ) {
        val adminPath
            get() = "/admin/announcements/$id"
    }

    /** 화면 전체 값. 테이블이 없는 항목은 null이라 화면에서 '준비 안 됨'으로 보인다. */
    data class Report(
        val days: Int,
        val terms: List<Term>?,
        val emptyTerms: List<Term>?,
        val shares: List<Shared>?,
        val shareTotal: Long?,
        val inflow: List<Inflow>?,
        val stories: List<Story>,
        val storyTotals: Story?,
        val excludeTest: Boolean,
    )

    /**
     * 최근 days일 지표를 모은다. 항목마다 따로 try로 감싸 하나가 실패해도 나머지는 보인다.
     * 메신저 유입은 DB에서 상위 50개 사이트를 받은 뒤 isMessenger(MESSENGERS 목록, 하위 도메인 포함)에 맞는 것만 남긴다. 검색 엔진은 넣지 않는다.
     */
    fun report(
        days: Int,
        excludeTest: Boolean,
    ): Report {
        val since = Kst.today().minusDays(days.toLong() - 1)
        val terms =
            try {
                repository.terms(since, false, 20).map { Term(it.first, it.second) }
            } catch (missing: DataAccessException) {
                null
            }
        val empty =
            try {
                repository.terms(since, true, 20).map { Term(it.first, it.second) }
            } catch (missing: DataAccessException) {
                null
            }
        val shareRows =
            try {
                repository.shares(since, 20)
            } catch (missing: DataAccessException) {
                null
            }
        val names =
            shareRows
                ?.map { it.first }
                ?.filter { !it.startsWith("tool/") }
                ?.takeIf { it.isNotEmpty() }
                ?.let { announcements.names(it) } ?: emptyMap()
        val shares = shareRows?.map { (id, count) -> Shared(id, names[id] ?: TOOLS[id], count) }
        val shareTotal =
            try {
                repository.shareTotal(since)
            } catch (missing: DataAccessException) {
                null
            }
        val inflow =
            try {
                repository.inflow(since, 50).map { Inflow(it.first, it.second) }.filter { isMessenger(it.host) }
            } catch (missing: DataAccessException) {
                null
            }
        val (stories, totals) = stories(since, excludeTest)
        return Report(days, terms, empty, shares, shareTotal, inflow, stories.take(20), totals, excludeTest)
    }

    /**
     * 단지별 이야기: 원글·답글 수, 글쓴이 수, 원글에 첫 답글이 달리기까지 걸린 시간(중앙값, 분), 신고 수.
     * 합계는 단지별 값을 다시 모으지 않고 전체 글에서 따로 센다(여러 단지에 쓴 사람은 한 번, 첫 답글 중앙값은 모든 원글 기준).
     */
    private fun stories(
        since: java.time.LocalDate,
        excludeTest: Boolean,
    ): Pair<List<Story>, Story?> {
        // 테스트 계정(이메일이 .test로 끝남)이 쓴 글은 excludeTest일 때 뺀다. 중앙값은 정렬한 목록의 가운데 값으로 구한다.
        data class Row(
            val id: String,
            val seq: Long,
            val parent: Long?,
            val user: Long,
            val at: java.time.LocalDateTime?,
        )
        val from = since.atStartOfDay()
        val rows =
            try {
                repository.stories(from, excludeTest).map {
                    Row("${it.type.lowercase().replace('_', '-')}/${it.house}/${it.notice}", it.seq, it.parent, it.user, it.at)
                }
            } catch (missing: DataAccessException) {
                return emptyList<Story>() to null
            }
        val reports =
            try {
                repository.commentReports(from)
            } catch (missing: DataAccessException) {
                emptyMap()
            }
        val byId = rows.groupBy { it.id }
        val names = announcements.names(byId.keys.toList())
        val allFirstReplies = ArrayList<Long>()
        val median = { values: List<Long> -> values.takeIf { it.isNotEmpty() }?.sorted()?.let { it[it.size / 2] } }
        val stories =
            byId
                .map { (id, list) ->
                    val roots = list.filter { it.parent == null }
                    val bySeq = list.associateBy { it.seq }
                    val firstReply =
                        list
                            .filter { it.parent != null }
                            .groupBy { it.parent }
                            .mapNotNull { (parent, replies) ->
                                val root = bySeq[parent] ?: return@mapNotNull null
                                val first = replies.mapNotNull { it.at }.minOrNull() ?: return@mapNotNull null
                                root.at?.let {
                                    java.time.Duration
                                        .between(it, first)
                                        .toMinutes()
                                        .coerceAtLeast(0)
                                }
                            }
                    allFirstReplies += firstReply
                    Story(
                        id,
                        names[id],
                        roots.size.toLong(),
                        (list.size - roots.size).toLong(),
                        list
                            .map { it.user }
                            .distinct()
                            .size
                            .toLong(),
                        median(firstReply),
                        list.sumOf { reports[it.seq] ?: 0L },
                    )
                }.sortedByDescending { it.roots + it.replies }
        val totals =
            if (stories.isEmpty()) {
                null
            } else {
                Story(
                    "",
                    null,
                    stories.sumOf { it.roots },
                    stories.sumOf { it.replies },
                    rows
                        .map { it.user }
                        .distinct()
                        .size
                        .toLong(),
                    median(allFirstReplies),
                    stories.sumOf { it.reports },
                )
            }
        return stories to totals
    }

    // MESSENGERS: 공유 유입으로 볼 사이트. TOOLS: 공고가 아닌 공유 대상(도구 화면)의 표시 이름.
    companion object {
        // 네이버·다음은 검색 유입이 대부분이라 도메인 전체가 아니라 블로그·카페 하위 도메인만 넣는다(검색은 대시보드 '유입 경로'에서 본다).
        val MESSENGERS =
            listOf(
                "kakao.com",
                "kakaocdn.net",
                "band.us",
                "line.me",
                "facebook.com",
                "instagram.com",
                "t.co",
                "x.com",
                "twitter.com",
                "threads.net",
                "threads.com",
                "blog.naver.com",
                "cafe.naver.com",
                "band.naver.com",
                "cafe.daum.net",
            )

        /** 메신저·SNS 유입인지. 부분 문자열이 아니라 도메인·하위 도메인으로만 판별한다(search.naver.com·search.daum.net 같은 검색은 빠진다). */
        fun isMessenger(host: String): Boolean = host.lowercase().let { h -> MESSENGERS.any { h == it || h.endsWith(".$it") } }

        val TOOLS = mapOf("tool/score" to "가점 계산기", "tool/match" to "맞춤 청약", "tool/weekly" to "이번 주 청약")
    }
}
