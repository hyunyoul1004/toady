package com.toady.admin.comments

import com.querydsl.core.types.dsl.BooleanExpression
import com.querydsl.core.types.dsl.Wildcard
import com.querydsl.jpa.impl.JPAQueryFactory
import com.toady.admin.entity.CommentAdminHideEntity
import com.toady.admin.entity.CommentEntity
import com.toady.admin.entity.QCommentAdminHideEntity
import com.toady.admin.entity.QCommentEntity
import com.toady.admin.entity.QCommentOfficialEntity
import com.toady.admin.entity.QUserEntity
import com.toady.admin.persistence.QuerydslRepository
import com.toady.admin.persistence.containsText
import jakarta.persistence.EntityManager
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDateTime

/**
 * 공고 이야기(TB_LTTOT_PBLANC_COMMENT)와 관리자 숨김 기록(TB_COMMENT_ADMIN_HIDE)·운영팀 글 표시(TB_COMMENT_OFFICIAL) 조회와 변경.
 * 이야기는 숨김 컬럼(DELETE_YN·UPDATE_DT)만 바꾼다(관리자 DB 계정 권한). 숨김·복구 흐름은 CommentService의 트랜잭션 안에서 부른다.
 */
@Repository
class CommentRepository(
    query: JPAQueryFactory,
    em: EntityManager,
) : QuerydslRepository(query, em) {
    /** 목록 한 줄의 원본: 이야기와 작성자 닉네임(탈퇴 등으로 회원이 없으면 null). */
    data class CommentRow(
        val comment: CommentEntity,
        val author: String?,
    )

    private val c = QCommentEntity.commentEntity
    private val u = QUserEntity.userEntity
    private val hide = QCommentAdminHideEntity.commentAdminHideEntity
    private val official = QCommentOfficialEntity.commentOfficialEntity

    /** 공고 키 조건. 유형은 DB 값(APT·PUBLIC_RENTAL)으로 넘긴다. */
    fun inAnnouncement(
        type: String,
        house: String,
        notice: String,
    ): BooleanExpression =
        c.announcementType
            .eq(type)
            .and(c.houseManageNo.eq(house))
            .and(c.pblancNo.eq(notice))

    /**
     * 조건에 맞는 전체 수와 한 페이지(최신순). 작성자 닉네임은 회원 테이블을 왼쪽 조인해 함께 읽는다.
     * hidden: true면 숨긴 것만, false면 보이는 것만, null이면 모두.
     */
    fun search(
        announcement: BooleanExpression?,
        authorSeq: Long?,
        hidden: Boolean?,
        keyword: String?,
        offset: Long,
        limit: Long,
    ): Pair<Long, List<CommentRow>> {
        val conditions: Array<BooleanExpression?> =
            arrayOf(
                announcement,
                authorSeq?.let(c.createUserSeq::eq),
                hidden?.let(c.deleted::eq),
                keyword?.let { c.content.containsText(it).or(u.userNicName.containsText(it)) },
            )
        val total =
            query
                .select(Wildcard.count)
                .from(c)
                .leftJoin(u)
                .on(u.userSeq.eq(c.createUserSeq))
                .where(*conditions)
                .fetchOne() ?: 0L
        val rows =
            query
                .select(c, u.userNicName)
                .from(c)
                .leftJoin(u)
                .on(u.userSeq.eq(c.createUserSeq))
                .where(*conditions)
                .orderBy(c.commentSeq.desc())
                .offset(offset)
                .limit(limit)
                .fetch()
                .map { CommentRow(it.get(c)!!, it.get(u.userNicName)) }
        return total to rows
    }

    fun find(seq: Long): CommentEntity? = query.selectFrom(c).where(c.commentSeq.eq(seq)).fetchFirst()

    /** 숨길 대상: 이 이야기와 그 답글 중 아직 보이는 것. */
    fun visibleWithReplies(seq: Long): List<Long> =
        query
            .select(c.commentSeq)
            .from(c)
            .where(c.commentSeq.eq(seq).or(c.parentCommentSeq.eq(seq)), c.deleted.isFalse)
            .fetch()
            .filterNotNull()

    /** 한 회원이 쓴 보이는 이야기 번호(오래된 것부터, 최대 limit개). */
    fun visibleBy(
        userSeq: Long,
        limit: Long,
    ): List<Long> =
        query
            .select(c.commentSeq)
            .from(c)
            .where(c.createUserSeq.eq(userSeq), c.deleted.isFalse)
            .orderBy(c.commentSeq.asc())
            .limit(limit)
            .fetch()
            .filterNotNull()

    /** 숨김(DELETE_YN) 표시를 바꾼다. 이미 그 상태인 이야기는 건너뛴다. 바뀐 행 수. */
    @Transactional
    fun setDeleted(
        seqs: Collection<Long>,
        deleted: Boolean,
        now: LocalDateTime,
    ): Long =
        if (seqs.isEmpty()) {
            0L
        } else {
            query
                .update(c)
                .set(c.deleted, deleted)
                .set(c.updateDt, now)
                .where(c.commentSeq.`in`(seqs), c.deleted.ne(deleted))
                .execute()
        }

    /** 관리자 숨김 기록이 있는 이야기 번호. */
    fun adminHidden(seqs: Collection<Long>): Set<Long> =
        if (seqs.isEmpty()) {
            emptySet()
        } else {
            query
                .select(hide.commentSeq)
                .from(hide)
                .where(hide.commentSeq.`in`(seqs))
                .fetch()
                .filterNotNull()
                .toSet()
        }

    /** 관리자가 숨긴 시각(기록이 없으면 null). */
    fun hiddenAt(seq: Long): LocalDateTime? =
        query
            .select(hide.regDt)
            .from(hide)
            .where(hide.commentSeq.eq(seq))
            .fetchFirst()

    /** 원글과 같은 시각에 관리자가 함께 숨긴 답글 번호. */
    fun repliesHiddenAt(
        parentSeq: Long,
        at: LocalDateTime,
    ): List<Long> =
        query
            .select(c.commentSeq)
            .from(c)
            .join(hide)
            .on(hide.commentSeq.eq(c.commentSeq))
            .where(c.parentCommentSeq.eq(parentSeq), c.deleted.isTrue, hide.regDt.eq(at))
            .fetch()
            .filterNotNull()

    /**
     * 관리자 숨김 기록을 남긴다(이미 기록이 있는 이야기는 그대로 둔다). 남긴 건수.
     * 새 트랜잭션(REQUIRES_NEW)으로 연다: 기록 저장이 실패해도 그 실패가 이 트랜잭션에서 끝나, 숨김 트랜잭션까지 되돌리지 않게 하기 위해서다.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun recordHides(
        seqs: Collection<Long>,
        admin: String,
        at: LocalDateTime,
    ): Int {
        val recorded = adminHidden(seqs)
        val missing = seqs.filter { it !in recorded }
        missing.forEach { insert(CommentAdminHideEntity(it, admin, at)) }
        return missing.size
    }

    @Transactional
    fun deleteHideRecords(seqs: Collection<Long>): Long =
        if (seqs.isEmpty()) 0L else query.delete(hide).where(hide.commentSeq.`in`(seqs)).execute()

    /** 공고에 있는 보이는 원글인지(운영팀 답글을 달 수 있는지). */
    fun visibleRootIn(
        seq: Long,
        announcement: BooleanExpression,
    ): Boolean =
        query
            .selectOne()
            .from(c)
            .where(c.commentSeq.eq(seq), c.parentCommentSeq.isNull, c.deleted.isFalse, announcement)
            .fetchFirst() != null

    /** 운영팀 원글 고정·해제. 이미 같은 상태면 바꾸지 않는다. 바뀐 행 수. */
    @Transactional
    fun setPinned(
        seq: Long,
        pinned: Boolean,
    ): Long =
        query
            .update(official)
            .set(official.pinned, pinned)
            .where(official.commentSeq.eq(seq), official.pinned.ne(pinned))
            .execute()

    /** 공고의 운영팀 글 번호와 고정 여부. */
    fun officialIn(announcement: BooleanExpression): Map<Long, Boolean> =
        query
            .select(official.commentSeq, official.pinned)
            .from(official)
            .join(c)
            .on(c.commentSeq.eq(official.commentSeq))
            .where(announcement)
            .fetch()
            .associate { it.get(official.commentSeq)!! to (it.get(official.pinned) ?: false) }
}
