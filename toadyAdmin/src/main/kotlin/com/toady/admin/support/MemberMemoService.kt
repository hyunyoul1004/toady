package com.toady.admin.support

import com.querydsl.jpa.impl.JPAQueryFactory
import com.toady.admin.Kst
import com.toady.admin.entity.MemberMemoEntity
import com.toady.admin.entity.QMemberMemoEntity
import com.toady.admin.persistence.QuerydslRepository
import com.toady.admin.persistence.TableCheck
import jakarta.persistence.EntityManager
import org.springframework.dao.DataAccessException
import org.springframework.stereotype.Repository
import org.springframework.stereotype.Service
import java.time.LocalDateTime

/** 회원 메모(문의 대응 기록, database.sql 27번 TB_MEMBER_MEMO). 관리자만 보며 탈퇴하면 지운다. */
// @Service: 업무 로직 빈. 생성자 매개변수(저장소)는 스프링이 넣어 준다.
@Service
class MemberMemoService(
    private val repository: MemberMemoRepository,
    private val tables: TableCheck,
) {
    data class Memo(
        val seq: Long,
        val memo: String,
        val admin: String,
        val at: LocalDateTime?,
    )

    /** 테이블이 있는지 확인한다(행은 읽지 않는다). 없으면 화면에서 메모 칸을 숨긴다. */
    fun available(): Boolean = tables.exists(QMemberMemoEntity.memberMemoEntity)

    /** 회원 한 명의 최근 메모 50개. 테이블이 없으면 빈 목록. */
    fun list(userSeq: Long): List<Memo> =
        try {
            repository.recent(userSeq, 50).map { Memo(it.memoSeq ?: 0, it.memo, it.adminName, it.regDt) }
        } catch (missing: DataAccessException) {
            emptyList()
        }

    /** 메모 추가. 500자로 자르고 2자 미만이면 저장하지 않는다. */
    fun add(
        userSeq: Long,
        memo: String,
        admin: String,
    ): Boolean {
        val text = memo.trim().take(500)
        if (text.length < 2) return false
        return try {
            repository.insert(MemberMemoEntity(null, userSeq, text, admin.take(100), Kst.now()))
            true
        } catch (missing: DataAccessException) {
            false
        }
    }
}

/** TB_MEMBER_MEMO 조회. 추가는 공통 insert를 쓴다. */
@Repository
class MemberMemoRepository(
    query: JPAQueryFactory,
    em: EntityManager,
) : QuerydslRepository(query, em) {
    private val memo = QMemberMemoEntity.memberMemoEntity

    fun recent(
        userSeq: Long,
        limit: Long,
    ): List<MemberMemoEntity> =
        query
            .selectFrom(memo)
            .where(memo.userSeq.eq(userSeq))
            .orderBy(memo.memoSeq.desc())
            .limit(limit)
            .fetch()
}
