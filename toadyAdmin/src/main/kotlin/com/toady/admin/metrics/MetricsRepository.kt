package com.toady.admin.metrics

import com.querydsl.core.types.dsl.Wildcard
import com.querydsl.jpa.impl.JPAQueryFactory
import com.toady.admin.entity.QCommentEntity
import com.toady.admin.entity.QFavoriteEntity
import com.toady.admin.entity.QMemberVisitDayEntity
import com.toady.admin.entity.QPageViewEntity
import com.toady.admin.entity.QPushSubscriptionEntity
import com.toady.admin.entity.QUsageEventEntity
import com.toady.admin.entity.QUserEntity
import com.toady.admin.entity.UserEntity
import jakarta.persistence.EntityManager
import org.springframework.stereotype.Repository
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * 방문·행동 지표 집계(읽기 전용). 방문 기록(TB_PAGE_VIEW·TB_USAGE_EVENT)은 모두 지표 제외 브라우저를 뺀다.
 * DB에서는 '방문자·날짜' 같은 작은 행이나 묶음 수만 읽고, 재방문·흐름 판정은 MetricsService가 메모리에서 한다.
 */
@Repository
class MetricsRepository(
    private val query: JPAQueryFactory,
    private val em: EntityManager,
    private val exclusions: ExclusionService,
) {
    /** 날짜별 숫자 두 개(예: 방문자·조회 수). */
    data class DayCounts(
        val date: LocalDate,
        val first: Long,
        val second: Long,
    )

    /** 묶음 하나의 횟수와 사람 수(예: 공고별 열람 수·연 사람 수). */
    data class KeyCounts(
        val key: String,
        val count: Long,
        val people: Long,
    )

    /** 행동 기록 한 줄. */
    data class Action(
        val visitor: String,
        val action: String,
        val subject: String,
        val date: LocalDate,
    )

    private val view = QPageViewEntity.pageViewEntity
    private val usage = QUsageEventEntity.usageEventEntity
    private val user = QUserEntity.userEntity
    private val comment = QCommentEntity.commentEntity
    private val favorite = QFavoriteEntity.favoriteEntity
    private val push = QPushSubscriptionEntity.pushSubscriptionEntity
    private val memberDay = QMemberVisitDayEntity.memberVisitDayEntity

    private fun viewNotExcluded() = exclusions.notExcluded(view.visitorId)

    private fun usageNotExcluded() = exclusions.notExcluded(usage.visitorId)

    fun visitorsOn(day: LocalDate): Long =
        query
            .select(view.visitorId.countDistinct())
            .from(view)
            .where(view.visitDate.eq(day), viewNotExcluded())
            .fetchOne() ?: 0L

    fun pageViewsOn(day: LocalDate): Long =
        query
            .select(Wildcard.count)
            .from(view)
            .where(view.visitDate.eq(day), viewNotExcluded())
            .fetchOne() ?: 0L

    /** [from, to) 사이에 가입한 회원 수(to가 없으면 from 이후 전부). */
    fun signups(
        from: LocalDateTime,
        to: LocalDateTime? = null,
    ): Long =
        query
            .select(Wildcard.count)
            .from(user)
            .where(user.createDt.goe(from), to?.let(user.createDt::lt))
            .fetchOne() ?: 0L

    /** 인증을 마치고 탈퇴하지 않은 회원 수. */
    fun activeMembers(): Long =
        query
            .select(Wildcard.count)
            .from(user)
            .where(user.emailCertified.isTrue, user.withdrawn.isFalse)
            .fetchOne() ?: 0L

    fun commentsSince(from: LocalDateTime): Long =
        query
            .select(Wildcard.count)
            .from(comment)
            .where(comment.deleted.isFalse, comment.regDt.goe(from))
            .fetchOne() ?: 0L

    fun favoriteTotal(): Long = query.select(Wildcard.count).from(favorite).fetchOne() ?: 0L

    // count(*)로 센다. 구독 키(ENDPOINT_HASH)는 관리자 계정에 읽기 권한이 없다.
    fun pushTotal(): Long = query.select(Wildcard.count).from(push).fetchOne() ?: 0L

    /** 날짜별 방문자 수와 페이지뷰. */
    fun dailyVisitors(
        from: LocalDate,
        to: LocalDate,
    ): List<DayCounts> {
        val visitors = view.visitorId.countDistinct()
        return query
            .select(view.visitDate, visitors, Wildcard.count)
            .from(view)
            .where(view.visitDate.between(from, to), viewNotExcluded())
            .groupBy(view.visitDate)
            .fetch()
            .map { DayCounts(it.get(view.visitDate)!!, it.get(visitors) ?: 0L, it.get(Wildcard.count) ?: 0L) }
    }

    /** 날짜별 페이지뷰와 세션 수. */
    fun dailyTraffic(
        from: LocalDate,
        to: LocalDate,
    ): List<DayCounts> {
        val sessions = view.sessionId.countDistinct()
        return query
            .select(view.visitDate, Wildcard.count, sessions)
            .from(view)
            .where(view.visitDate.between(from, to), viewNotExcluded())
            .groupBy(view.visitDate)
            .fetch()
            .map { DayCounts(it.get(view.visitDate)!!, it.get(Wildcard.count) ?: 0L, it.get(sessions) ?: 0L) }
    }

    /** 방문자별 방문 날짜(중복 없이). */
    fun visitorDays(
        from: LocalDate,
        to: LocalDate,
    ): List<Pair<String, LocalDate>> =
        query
            .select(view.visitorId, view.visitDate)
            .distinct()
            .from(view)
            .where(view.visitDate.between(from, to), viewNotExcluded())
            .fetch()
            .map { it.get(view.visitorId)!! to it.get(view.visitDate)!! }

    /** 행동별로 그 행동을 한 방문자(중복 없이). */
    fun actors(
        from: LocalDate,
        to: LocalDate,
        actions: Collection<String>,
    ): List<Pair<String, String>> =
        query
            .select(usage.visitorId, usage.actionName)
            .distinct()
            .from(usage)
            .where(usage.visitDate.between(from, to), usage.actionName.`in`(actions), usageNotExcluded())
            .fetch()
            .map { it.get(usage.visitorId)!! to it.get(usage.actionName)!! }

    /** 방문자별로 행동(들)을 처음 한 날. */
    fun firstActionDay(
        from: LocalDate,
        to: LocalDate,
        actions: Collection<String>,
    ): Map<String, LocalDate> {
        val first = usage.visitDate.min()
        return query
            .select(usage.visitorId, first)
            .from(usage)
            .where(usage.visitDate.between(from, to), usage.actionName.`in`(actions), usageNotExcluded())
            .groupBy(usage.visitorId)
            .fetch()
            .associate { it.get(usage.visitorId)!! to it.get(first)!! }
    }

    /** 방문자·대상별로 행동을 처음 한 날(예: 공고를 관심 저장한 날). */
    fun firstActionPerSubject(
        from: LocalDate,
        to: LocalDate,
        action: String,
    ): List<Action> {
        val first = usage.visitDate.min()
        return query
            .select(usage.visitorId, usage.subjectId, first)
            .from(usage)
            .where(usage.actionName.eq(action), usage.visitDate.between(from, to), usageNotExcluded())
            .groupBy(usage.visitorId, usage.subjectId)
            .fetch()
            .map { Action(it.get(usage.visitorId)!!, action, it.get(usage.subjectId)!!, it.get(first)!!) }
    }

    /** 행동 기록(방문자·행동·대상·날짜). */
    fun actions(
        from: LocalDate,
        to: LocalDate,
        actions: Collection<String>,
    ): List<Action> =
        query
            .select(usage.visitorId, usage.actionName, usage.subjectId, usage.visitDate)
            .from(usage)
            .where(usage.visitDate.between(from, to), usage.actionName.`in`(actions), usageNotExcluded())
            .fetch()
            .map { Action(it.get(usage.visitorId)!!, it.get(usage.actionName)!!, it.get(usage.subjectId)!!, it.get(usage.visitDate)!!) }

    /** 회원별 방문 날짜(database.sql 29번). */
    fun memberDays(
        from: LocalDate,
        to: LocalDate,
    ): List<Pair<Long, LocalDate>> =
        query
            .select(memberDay.userSeq, memberDay.visitDate)
            .from(memberDay)
            .where(memberDay.visitDate.between(from, to))
            .fetch()
            .map { it.get(memberDay.userSeq)!! to it.get(memberDay.visitDate)!! }

    /** since 이후 많이 연 공고 상세(사람 수, 같으면 열람 수 순). 도구 화면(tool/…)은 뺀다. */
    fun topDetails(
        since: LocalDate,
        limit: Long,
    ): List<KeyCounts> {
        val people = usage.visitorId.countDistinct()
        return query
            .select(usage.subjectId, Wildcard.count, people)
            .from(usage)
            .where(usage.actionName.eq("detail_view"), usage.subjectId.startsWith("tool/").not(), usage.visitDate.goe(since), usageNotExcluded())
            .groupBy(usage.subjectId)
            .orderBy(people.desc(), Wildcard.count.desc())
            .limit(limit)
            .fetch()
            .map { KeyCounts(it.get(usage.subjectId)!!, it.get(Wildcard.count) ?: 0L, it.get(people) ?: 0L) }
    }

    /** since 이후 행동 하나의 대상별 횟수·사람 수(subjects가 있으면 그 대상만). 횟수가 많은 순. */
    fun subjectCounts(
        action: String,
        since: LocalDate,
        subjects: Collection<String>? = null,
    ): List<KeyCounts> {
        val people = usage.visitorId.countDistinct()
        return query
            .select(usage.subjectId, Wildcard.count, people)
            .from(usage)
            .where(usage.actionName.eq(action), subjects?.let(usage.subjectId::`in`), usage.visitDate.goe(since), usageNotExcluded())
            .groupBy(usage.subjectId)
            .orderBy(Wildcard.count.desc())
            .fetch()
            .map { KeyCounts(it.get(usage.subjectId)!!, it.get(Wildcard.count) ?: 0L, it.get(people) ?: 0L) }
    }

    /** since 이후 행동·대상별 횟수. */
    fun actionSubjectCounts(
        since: LocalDate,
        actions: Collection<String>,
    ): List<Triple<String, String, Long>> =
        query
            .select(usage.actionName, usage.subjectId, Wildcard.count)
            .from(usage)
            .where(usage.visitDate.goe(since), usage.actionName.`in`(actions), usageNotExcluded())
            .groupBy(usage.actionName, usage.subjectId)
            .fetch()
            .map { Triple(it.get(usage.actionName)!!, it.get(usage.subjectId)!!, it.get(Wildcard.count) ?: 0L) }

    /** since 이후 화면별 페이지뷰·사람 수 상위 limit개. */
    fun topPages(
        since: LocalDate,
        limit: Long,
    ): List<KeyCounts> {
        val people = view.visitorId.countDistinct()
        return query
            .select(view.pagePath, Wildcard.count, people)
            .from(view)
            .where(view.visitDate.goe(since), viewNotExcluded())
            .groupBy(view.pagePath)
            .orderBy(Wildcard.count.desc())
            .limit(limit)
            .fetch()
            .map { KeyCounts(it.get(view.pagePath)!!, it.get(Wildcard.count) ?: 0L, it.get(people) ?: 0L) }
    }

    fun sessions(
        from: LocalDate,
        to: LocalDate,
    ): Long =
        query
            .select(view.sessionId.countDistinct())
            .from(view)
            .where(view.visitDate.between(from, to), viewNotExcluded())
            .fetchOne() ?: 0L

    /** 유입 사이트별 세션 수(유입처가 있는 세션만). */
    fun sessionsByReferrer(
        from: LocalDate,
        to: LocalDate,
    ): List<Pair<String, Long>> {
        val sessions = view.sessionId.countDistinct()
        return query
            .select(view.referrerHost, sessions)
            .from(view)
            .where(view.visitDate.between(from, to), view.referrerHost.isNotNull, viewNotExcluded())
            .groupBy(view.referrerHost)
            .fetch()
            .map { it.get(view.referrerHost)!! to (it.get(sessions) ?: 0L) }
    }

    /**
     * 세션마다 첫 조회 화면과 유입처(세션 번호, 화면 경로, 유입 사이트).
     * 세션별 첫 조회 시각을 묶은 결과(FROM 절 하위 쿼리)에 다시 조인해야 해서 JPQL·QueryDSL로는 쓸 수 없어 네이티브 SQL로 둔다.
     * 바깥 조인에도 날짜 범위를 줘야 (VISIT_DATE, SESSION_ID) 인덱스를 타고 전 기간을 훑지 않는다.
     */
    fun sessionEntries(
        from: LocalDate,
        to: LocalDate,
    ): List<Triple<String, String, String?>> {
        @Suppress("UNCHECKED_CAST")
        val rows =
            em
                .createNativeQuery(
                    "SELECT f.SESSION_ID, p.PAGE_PATH, f.HOST FROM (SELECT SESSION_ID, MIN(REG_DT) AS FIRST_AT, MAX(REFERRER_HOST) AS HOST FROM TB_PAGE_VIEW " +
                        "WHERE VISIT_DATE BETWEEN ?1 AND ?2${exclusions.clause()} GROUP BY SESSION_ID) f " +
                        "JOIN TB_PAGE_VIEW p ON p.VISIT_DATE BETWEEN ?1 AND ?2 AND p.SESSION_ID = f.SESSION_ID AND p.REG_DT = f.FIRST_AT",
                ).setParameter(1, from)
                .setParameter(2, to)
                .resultList as List<Array<Any?>>
        return rows.map { Triple(it[0].toString(), it[1].toString(), it[2]?.toString()) }
    }

    /** 최근 가입 회원 몇 명(회원 번호 역순). */
    fun recentUsers(limit: Long): List<UserEntity> =
        query
            .selectFrom(user)
            .orderBy(user.userSeq.desc())
            .limit(limit)
            .fetch()
}
