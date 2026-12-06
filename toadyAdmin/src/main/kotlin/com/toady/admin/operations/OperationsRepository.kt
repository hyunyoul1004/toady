package com.toady.admin.operations

import com.querydsl.core.types.dsl.CaseBuilder
import com.querydsl.core.types.dsl.DateTimePath
import com.querydsl.core.types.dsl.EntityPathBase
import com.querydsl.core.types.dsl.Expressions
import com.querydsl.core.types.dsl.Wildcard
import com.querydsl.jpa.JPAExpressions
import com.querydsl.jpa.impl.JPAQueryFactory
import com.toady.admin.entity.PriceGapEntity
import com.toady.admin.entity.QAptCompetitionEntity
import com.toady.admin.entity.QAptDetailEntity
import com.toady.admin.entity.QAptScoreEntity
import com.toady.admin.entity.QOptionalDetailEntity
import com.toady.admin.entity.QPriceGapEntity
import com.toady.admin.entity.QPublicRentalDetailEntity
import com.toady.admin.entity.QPushSubscriptionEntity
import com.toady.admin.entity.QRemainingDetailEntity
import com.toady.admin.entity.QSchedulerJobEntity
import com.toady.admin.entity.QUrbanDetailEntity
import com.toady.admin.entity.SchedulerJobEntity
import org.springframework.stereotype.Repository
import java.time.LocalDate
import java.time.LocalDateTime

/** 운영 상태 화면의 집계(수집 이력·수집 테이블·시세 비교·푸시 구독). 모두 읽기 전용이다. */
@Repository
class OperationsRepository(
    private val query: JPAQueryFactory,
) {
    /** 작업 종류 하나의 성공 기록 요약. */
    data class JobSummary(
        val kind: String,
        val lastSuccess: LocalDateTime?,
        val lastAutoSuccess: LocalDateTime?,
        val autoRuns: Long,
    )

    /** 수집 테이블 하나: 화면 이름, 테이블, 처음 저장 시각 컬럼. */
    class CollectionTable(
        val label: String,
        val table: EntityPathBase<*>,
        val regDt: DateTimePath<LocalDateTime>,
    )

    private val job = QSchedulerJobEntity.schedulerJobEntity
    private val gap = QPriceGapEntity.priceGapEntity
    private val push = QPushSubscriptionEntity.pushSubscriptionEntity

    /** 작업 종류마다 가장 최근에 만든 실행 1건('같은 종류 안에서 CREATED_AT이 가장 큰 행'을 고르는 상관 하위 쿼리). */
    fun latestJobs(): List<SchedulerJobEntity> {
        val other = QSchedulerJobEntity("other")
        return query
            .selectFrom(job)
            .where(job.createdAt.eq(JPAExpressions.select(other.createdAt.max()).from(other).where(other.jobKind.eq(job.jobKind))))
            .fetch()
    }

    /** 작업 종류별 마지막 성공(수동 포함)·마지막 자동 성공 시각과 자동 실행 수. */
    fun jobSummaries(): List<JobSummary> {
        val succeeded = job.status.eq("SUCCEEDED")
        val auto = job.jobSource.eq("SCHEDULE")
        val lastSuccess =
            CaseBuilder()
                .`when`(succeeded)
                .then(job.finishedAt)
                .otherwise(Expressions.nullExpression(LocalDateTime::class.java))
                .max()
        val lastAutoSuccess =
            CaseBuilder()
                .`when`(succeeded.and(auto))
                .then(job.finishedAt)
                .otherwise(Expressions.nullExpression(LocalDateTime::class.java))
                .max()
        val autoRuns =
            CaseBuilder()
                .`when`(auto)
                .then(1L)
                .otherwise(0L)
                .sumLong()
        return query
            .select(job.jobKind, lastSuccess, lastAutoSuccess, autoRuns)
            .from(job)
            .groupBy(job.jobKind)
            .fetch()
            .map {
                JobSummary(
                    it.get(job.jobKind)!!,
                    it.get(lastSuccess),
                    it.get(lastAutoSuccess),
                    // SUM 결과 형은 DB·Hibernate에 따라 달라 Number로 받는다.
                    it.get(3, Number::class.java)?.toLong() ?: 0L,
                )
            }
    }

    /** 테이블의 행 수와 마지막으로 새 행이 생긴 시각. */
    fun countAndLatest(table: CollectionTable): Pair<Long, LocalDateTime?> {
        val latest = table.regDt.max()
        val row =
            query
                .select(Wildcard.count, latest)
                .from(table.table)
                .fetchOne()
        return (row?.get(Wildcard.count) ?: 0L) to row?.get(latest)
    }

    /** 시세 비교 상태별 공고 수와 마지막 계산 시각. */
    fun gapStatuses(): List<Triple<String, Long, LocalDateTime?>> {
        val latest = gap.computedDt.max()
        return query
            .select(gap.status, Wildcard.count, latest)
            .from(gap)
            .groupBy(gap.status)
            .orderBy(gap.status.asc())
            .fetch()
            .map { Triple(it.get(gap.status)!!, it.get(Wildcard.count) ?: 0L, it.get(latest)) }
    }

    fun recentGaps(limit: Long): List<PriceGapEntity> =
        query
            .selectFrom(gap)
            .orderBy(gap.computedDt.desc())
            .limit(limit)
            .fetch()

    /** 생활권을 고른 구독의 생활권 목록(쉼표로 이은 값). 구독 키·주소는 읽지 않는다(권한 없음). */
    fun pushAreaSlugs(): List<String> =
        query
            .select(push.areaSlugs)
            .from(push)
            .where(push.areaSlugs.ne(""))
            .fetch()
            .filterNotNull()

    fun pushTotal(): Long = pushCount(null)

    fun pushMembers(): Long = pushCount(push.userSeq.isNotNull)

    fun pushWithAreas(): Long = pushCount(push.areaSlugs.ne(""))

    fun pushSucceededSince(since: LocalDateTime): Long = pushCount(push.lastSuccessDt.goe(since))

    /** 오늘 발송을 시도했는데 푸시 서비스가 받지 않은 구독(만료·차단 의심). */
    fun pushFailingOn(day: LocalDate): Long =
        pushCount(push.lastAttemptDate.eq(day).and(push.lastSuccessDt.isNull.or(push.lastSuccessDt.lt(day.atStartOfDay()))))

    fun lastDigest(): LocalDateTime? =
        query
            .select(push.lastDigestDt.max())
            .from(push)
            .fetchOne()

    // 구독 수는 count(*)로 센다. count(엔티티)는 키(ENDPOINT_HASH)를 세는데 관리자 계정은 그 컬럼을 읽을 권한이 없다.
    private fun pushCount(condition: com.querydsl.core.types.Predicate?): Long =
        query
            .select(Wildcard.count)
            .from(push)
            .where(condition)
            .fetchOne() ?: 0L

    companion object {
        /** 운영 상태 화면에 보이는 수집 테이블. */
        val TABLES =
            listOf(
                QAptDetailEntity.aptDetailEntity.let { CollectionTable("APT", it, it.regDt) },
                QUrbanDetailEntity.urbanDetailEntity.let { CollectionTable("오피스텔/도시형", it, it.regDt) },
                QRemainingDetailEntity.remainingDetailEntity.let { CollectionTable("무순위·잔여세대", it, it.regDt) },
                QPublicRentalDetailEntity.publicRentalDetailEntity.let { CollectionTable("공공지원 민간임대", it, it.regDt) },
                QOptionalDetailEntity.optionalDetailEntity.let { CollectionTable("임의공급", it, it.regDt) },
                QAptCompetitionEntity.aptCompetitionEntity.let { CollectionTable("APT 경쟁률", it, it.regDt) },
                QAptScoreEntity.aptScoreEntity.let { CollectionTable("APT 당첨가점", it, it.regDt) },
            )
    }
}
