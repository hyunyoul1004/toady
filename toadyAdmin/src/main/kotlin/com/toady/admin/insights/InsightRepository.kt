package com.toady.admin.insights

import com.querydsl.core.types.dsl.Wildcard
import com.querydsl.jpa.JPAExpressions
import com.querydsl.jpa.impl.JPAQueryFactory
import com.toady.admin.entity.QCommentEntity
import com.toady.admin.entity.QPageViewEntity
import com.toady.admin.entity.QSearchStatEntity
import com.toady.admin.entity.QUsageEventEntity
import com.toady.admin.entity.QUserEntity
import com.toady.admin.entity.QUserReportEntity
import com.toady.admin.metrics.ExclusionService
import org.springframework.stereotype.Repository
import java.time.LocalDate
import java.time.LocalDateTime

/** 유입·커뮤니티 지표 집계(읽기 전용). 공유·유입 수는 지표 제외 브라우저를 뺀다. */
@Repository
class InsightRepository(
    private val query: JPAQueryFactory,
    private val exclusions: ExclusionService,
) {
    /** 이야기 한 줄(공고 키와 원글 여부·작성자·시각만). */
    data class StoryRow(
        val type: String,
        val house: String,
        val notice: String,
        val seq: Long,
        val parent: Long?,
        val user: Long,
        val at: LocalDateTime?,
    )

    private val stat = QSearchStatEntity.searchStatEntity
    private val usage = QUsageEventEntity.usageEventEntity
    private val view = QPageViewEntity.pageViewEntity
    private val comment = QCommentEntity.commentEntity
    private val report = QUserReportEntity.userReportEntity

    /** since 이후 많이 찾은 검색어 상위 limit개. onlyEmpty면 결과가 0건이었던 검색만. */
    fun terms(
        since: LocalDate,
        onlyEmpty: Boolean,
        limit: Long,
    ): List<Pair<String, Long>> {
        val hits = stat.hits.sumLong()
        return query
            .select(stat.term, hits)
            .from(stat)
            .where(stat.statDate.goe(since), if (onlyEmpty) stat.emptyYn.eq("Y") else null)
            .groupBy(stat.term)
            .orderBy(hits.desc(), stat.term.asc())
            .limit(limit)
            .fetch()
            // SUM 결과 형은 DB·Hibernate에 따라 Integer나 Long이라 Number로 받는다.
            .map { it.get(stat.term)!! to (it.get(1, Number::class.java)?.toLong() ?: 0L) }
    }

    /** since 이후 많이 공유한 대상(공고 ID 또는 tool/…) 상위 limit개. */
    fun shares(
        since: LocalDate,
        limit: Long,
    ): List<Pair<String, Long>> =
        query
            .select(usage.subjectId, Wildcard.count)
            .from(usage)
            .where(usage.actionName.eq("share"), usage.visitDate.goe(since), exclusions.notExcluded(usage.visitorId))
            .groupBy(usage.subjectId)
            .orderBy(Wildcard.count.desc())
            .limit(limit)
            .fetch()
            .map { it.get(usage.subjectId)!! to (it.get(Wildcard.count) ?: 0L) }

    fun shareTotal(since: LocalDate): Long =
        query
            .select(Wildcard.count)
            .from(usage)
            .where(usage.actionName.eq("share"), usage.visitDate.goe(since), exclusions.notExcluded(usage.visitorId))
            .fetchOne() ?: 0L

    /** since 이후 유입 사이트별 세션 수 상위 limit개. */
    fun inflow(
        since: LocalDate,
        limit: Long,
    ): List<Pair<String, Long>> {
        val sessions = view.sessionId.countDistinct()
        return query
            .select(view.referrerHost, sessions)
            .from(view)
            .where(view.visitDate.goe(since), view.referrerHost.isNotNull, exclusions.notExcluded(view.visitorId))
            .groupBy(view.referrerHost)
            .orderBy(sessions.desc())
            .limit(limit)
            .fetch()
            .map { it.get(view.referrerHost)!! to (it.get(sessions) ?: 0L) }
    }

    /** from 이후 보이는 이야기. excludeTest면 테스트 계정(이메일이 .test로 끝남)이 쓴 글을 뺀다. */
    fun stories(
        from: LocalDateTime,
        excludeTest: Boolean,
    ): List<StoryRow> {
        val tester = QUserEntity("tester")
        return query
            .select(
                comment.announcementType,
                comment.houseManageNo,
                comment.pblancNo,
                comment.commentSeq,
                comment.parentCommentSeq,
                comment.createUserSeq,
                comment.regDt,
            ).from(comment)
            .where(
                comment.deleted.isFalse,
                comment.regDt.goe(from),
                if (excludeTest) {
                    comment.createUserSeq.notIn(JPAExpressions.select(tester.userSeq).from(tester).where(tester.userEmail.like("%.test")))
                } else {
                    null
                },
            ).fetch()
            .map {
                StoryRow(
                    it.get(comment.announcementType)!!,
                    it.get(comment.houseManageNo)!!,
                    it.get(comment.pblancNo)!!,
                    it.get(comment.commentSeq)!!,
                    it.get(comment.parentCommentSeq),
                    it.get(comment.createUserSeq)!!,
                    it.get(comment.regDt),
                )
            }
    }

    /** from 이후 이야기별 신고 수(이야기 번호 → 수). */
    fun commentReports(from: LocalDateTime): Map<Long, Long> =
        query
            .select(report.targetSeq, Wildcard.count)
            .from(report)
            .where(report.targetType.eq("COMMENT"), report.regDt.goe(from))
            .groupBy(report.targetSeq)
            .fetch()
            .associate { it.get(report.targetSeq)!! to (it.get(Wildcard.count) ?: 0L) }
}
