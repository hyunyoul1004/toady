package com.toady.admin.metrics

import com.querydsl.core.types.dsl.BooleanExpression
import com.querydsl.core.types.dsl.StringPath
import com.querydsl.jpa.JPAExpressions
import com.querydsl.jpa.impl.JPAQueryFactory
import com.toady.admin.Kst
import com.toady.admin.entity.ExcludedVisitorEntity
import com.toady.admin.entity.QExcludedVisitorEntity
import com.toady.admin.persistence.QuerydslRepository
import com.toady.admin.persistence.TableCheck
import jakarta.persistence.EntityManager
import org.slf4j.LoggerFactory
import org.springframework.dao.DataAccessException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Repository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDateTime

/**
 * 지표에서 뺄 운영자 브라우저(database.sql 20번). 방문자는 브라우저 저장소의 무작위 ID로 세므로(IP 미저장)
 * 운영자가 쓰는 브라우저마다 관리자 화면에서 한 번 등록하면 과거 기록까지 지표에서 빠진다.
 * 테이블이 없으면 제외 없이 모든 방문을 센다.
 * 테이블: TB_ANALYTICS_EXCLUDED_VISITOR. 호출: 지표를 세는 저장소(notExcluded), AdminController(등록·해제 화면).
 */
// @Service: 업무 로직 빈.
@Service
class ExclusionService(
    private val repository: ExclusionRepository,
    private val tables: TableCheck,
) {
    data class Excluded(
        val visitorId: String,
        val label: String,
        val registeredAt: LocalDateTime?,
    )

    /**
     * 지표 쿼리에 붙일 조건: 방문자 ID가 제외 목록에 없다. 테이블이 없으면 null(QueryDSL where는 null 조건을 건너뛴다).
     * visitor는 조회하는 테이블의 방문자 ID 경로(예: QPageViewEntity.pageViewEntity.visitorId).
     */
    fun notExcluded(visitor: StringPath): BooleanExpression? =
        if (available()) visitor.notIn(JPAExpressions.select(EXCLUDED.visitorId).from(EXCLUDED)) else null

    /** 네이티브 SQL(QueryDSL로 쓸 수 없는 FROM 절 하위 쿼리)에 붙일 같은 조건. 테이블이 없으면 빈 문자열. */
    fun clause(column: String = "VISITOR_ID"): String =
        if (available()) " AND $column NOT IN (SELECT VISITOR_ID FROM TB_ANALYTICS_EXCLUDED_VISITOR)" else ""

    /** 테이블이 있는지 확인한다(행은 읽지 않는다). */
    fun available(): Boolean = tables.exists(EXCLUDED)

    fun list(): List<Excluded> =
        try {
            repository.all().map { Excluded(it.visitorId, it.label, it.regDt) }
        } catch (missing: DataAccessException) {
            emptyList()
        }

    /**
     * 등록 결과: ADDED · EXISTS · INVALID · UNAVAILABLE(테이블 없음).
     * 방문자 ID는 관리자가 사이트의 /my-visitor-id 화면에서 복사해 붙여 넣으므로 앞뒤 공백을 지우고 UUID 형식만 받는다.
     */
    fun add(
        visitorId: String,
        label: String,
        admin: String,
    ): String {
        val id = normalize(visitorId) ?: return "INVALID"
        val name = label.trim().ifEmpty { "운영자 브라우저" }.take(50)
        return try {
            if (repository.exists(id)) return "EXISTS"
            repository.insert(ExcludedVisitorEntity(id, name, Kst.now()))
            log.info("지표 제외 브라우저 등록: label={}, admin={}", name, admin)
            "ADDED"
        } catch (duplicate: DataIntegrityViolationException) {
            // 확인과 저장 사이에 다른 요청이 같은 브라우저를 먼저 등록한 경우.
            "EXISTS"
        } catch (missing: DataAccessException) {
            "UNAVAILABLE"
        }
    }

    /** 제외 해제. 지운 행이 하나면 true. */
    fun remove(
        visitorId: String,
        admin: String,
    ): Boolean =
        try {
            (repository.delete(visitorId) == 1L).also {
                if (it) log.info("지표 제외 브라우저 해제: admin={}", admin)
            }
        } catch (missing: DataAccessException) {
            false
        }

    companion object {
        private val EXCLUDED = QExcludedVisitorEntity.excludedVisitorEntity

        /** 붙여 넣은 방문자 ID를 소문자 UUID로 맞춘다. 형식이 아니면 null. 웹(pageViews.js)이 crypto.randomUUID()로 만든 값과 같은 모양이다. */
        fun normalize(visitorId: String): String? = visitorId.trim().takeIf { UUID.matches(it) }?.lowercase()

        private val UUID = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
        private val log = LoggerFactory.getLogger(ExclusionService::class.java)
    }
}

/** TB_ANALYTICS_EXCLUDED_VISITOR 조회·등록·해제. */
@Repository
class ExclusionRepository(
    query: JPAQueryFactory,
    em: EntityManager,
) : QuerydslRepository(query, em) {
    private val excluded = QExcludedVisitorEntity.excludedVisitorEntity

    fun all(): List<ExcludedVisitorEntity> = query.selectFrom(excluded).orderBy(excluded.regDt.desc()).fetch()

    fun exists(visitorId: String): Boolean =
        query
            .selectOne()
            .from(excluded)
            .where(excluded.visitorId.eq(visitorId))
            .fetchFirst() != null

    @Transactional
    fun delete(visitorId: String): Long = query.delete(excluded).where(excluded.visitorId.eq(visitorId)).execute()
}
