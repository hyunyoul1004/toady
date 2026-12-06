package com.toady.admin.members

import com.querydsl.core.types.dsl.BooleanExpression
import com.querydsl.core.types.dsl.Wildcard
import com.querydsl.jpa.JPAExpressions
import com.querydsl.jpa.impl.JPAQueryFactory
import com.toady.admin.entity.FavoriteEntity
import com.toady.admin.entity.QCommentEntity
import com.toady.admin.entity.QFavoriteEntity
import com.toady.admin.entity.QPushSubscriptionEntity
import com.toady.admin.entity.QUserEntity
import com.toady.admin.entity.QUserSanctionEntity
import com.toady.admin.entity.UserEntity
import com.toady.admin.entity.UserSanctionEntity
import com.toady.admin.persistence.QuerydslRepository
import com.toady.admin.persistence.containsText
import jakarta.persistence.EntityManager
import jakarta.persistence.LockModeType
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDateTime

/**
 * 회원(TB_USER)·관심 공고·푸시 구독·제재 조회와 변경.
 * 관리자 DB 계정은 TB_USER에서 잠금(LOCK_YN·LOCK_DT·UPDATE_DT)과 닉네임만 바꿀 수 있어, 변경은 그 컬럼만 고르는 update 문으로 한다.
 */
@Repository
class MemberRepository(
    query: JPAQueryFactory,
    em: EntityManager,
) : QuerydslRepository(query, em) {
    /** 목록 한 줄의 원본: 회원과 관심 공고 수·보이는 이야기 수. */
    data class MemberRow(
        val user: UserEntity,
        val favorites: Long,
        val comments: Long,
    )

    private val user = QUserEntity.userEntity
    private val favorite = QFavoriteEntity.favoriteEntity
    private val comment = QCommentEntity.commentEntity
    private val push = QPushSubscriptionEntity.pushSubscriptionEntity
    private val sanction = QUserSanctionEntity.userSanctionEntity

    /**
     * filter: all · certified · unverified · locked · withdrawn. 검색어는 이메일·닉네임 부분 일치.
     * 관심 공고 수·이야기 수는 회원마다 하위 쿼리로 센다(한 페이지 30명이라 부담이 적다).
     */
    fun search(
        keyword: String?,
        filter: String?,
        seq: Long?,
        offset: Long,
        limit: Long,
    ): Pair<Long, List<MemberRow>> {
        val conditions: Array<BooleanExpression?> =
            arrayOf(
                seq?.let(user.userSeq::eq),
                keyword?.let { user.userEmail.containsText(it).or(user.userNicName.containsText(it)) },
                when (filter) {
                    "certified" -> {
                        user.emailCertified.isTrue
                            .and(user.withdrawn.isFalse)
                            .and(user.locked.isFalse)
                    }

                    "unverified" -> {
                        user.emailCertified.isFalse.and(user.withdrawn.isFalse)
                    }

                    "locked" -> {
                        user.locked.isTrue
                    }

                    "withdrawn" -> {
                        user.withdrawn.isTrue
                    }

                    else -> {
                        null
                    }
                },
            )
        val total =
            query
                .select(Wildcard.count)
                .from(user)
                .where(*conditions)
                .fetchOne() ?: 0L
        val favorites =
            JPAExpressions
                .select(Wildcard.count)
                .from(favorite)
                .where(favorite.userSeq.eq(user.userSeq))
        val comments =
            JPAExpressions
                .select(Wildcard.count)
                .from(comment)
                .where(comment.createUserSeq.eq(user.userSeq), comment.deleted.isFalse)
        val rows =
            query
                .select(user, favorites, comments)
                .from(user)
                .where(*conditions)
                .orderBy(user.userSeq.desc())
                .offset(offset)
                .limit(limit)
                .fetch()
                .map { MemberRow(it.get(user)!!, it.get(favorites) ?: 0L, it.get(comments) ?: 0L) }
        return total to rows
    }

    fun find(seq: Long): UserEntity? = query.selectFrom(user).where(user.userSeq.eq(seq)).fetchFirst()

    /** 관심 공고(최근 저장순). 회원의 비공개 메모는 읽지 않는다. */
    fun favorites(seq: Long): List<FavoriteEntity> =
        query
            .selectFrom(favorite)
            .where(favorite.userSeq.eq(seq))
            .orderBy(favorite.regDt.desc())
            .fetch()

    fun pushSubscriptions(seq: Long): Long =
        query
            .select(Wildcard.count)
            .from(push)
            .where(push.userSeq.eq(seq))
            .fetchOne() ?: 0L

    /** 잠그거나 푼다. 탈퇴 회원과 이미 같은 상태인 회원은 바꾸지 않는다. 바뀐 행 수. */
    @Transactional
    fun setLocked(
        seq: Long,
        locked: Boolean,
        now: LocalDateTime,
    ): Long =
        query
            .update(user)
            .set(user.locked, locked)
            .set(user.lockDt, if (locked) now else null)
            .set(user.updateDt, now)
            .where(user.userSeq.eq(seq), user.withdrawn.isFalse, user.locked.ne(locked))
            .execute()

    /** 탈퇴하지 않은 회원이면 닉네임을 돌려준다. 같은 회원을 동시에 제재하지 않도록 행을 잠근다(SELECT … FOR UPDATE). 트랜잭션 안에서 부른다. */
    fun lockActiveNickname(seq: Long): String? =
        query
            .selectFrom(user)
            .where(user.userSeq.eq(seq), user.withdrawn.isFalse)
            .setLockMode(LockModeType.PESSIMISTIC_WRITE)
            .fetchFirst()
            ?.userNicName

    /** 다른 회원이 이 닉네임을 쓰고 있는지. */
    fun nicknameTaken(
        nickname: String,
        exceptSeq: Long,
    ): Boolean =
        query
            .selectOne()
            .from(user)
            .where(user.userNicName.eq(nickname), user.userSeq.ne(exceptSeq))
            .fetchFirst() != null

    @Transactional
    fun rename(
        seq: Long,
        nickname: String,
        now: LocalDateTime,
    ): Long =
        query
            .update(user)
            .set(user.userNicName, nickname)
            .set(user.updateDt, now)
            .where(user.userSeq.eq(seq))
            .execute()

    /** 탈퇴하지 않은 회원인지. */
    fun active(seq: Long): Boolean =
        query
            .selectOne()
            .from(user)
            .where(user.userSeq.eq(seq), user.withdrawn.isFalse)
            .fetchFirst() != null

    /** 회원의 최근 제재(최신순). */
    fun sanctions(
        seq: Long,
        limit: Long,
    ): List<UserSanctionEntity> =
        query
            .selectFrom(sanction)
            .where(sanction.userSeq.eq(seq))
            .orderBy(sanction.sanctionSeq.desc())
            .limit(limit)
            .fetch()

    /** 진행 중인 이야기 쓰기 정지를 모두 해제한다(새 기간으로 바꾸기 전). */
    @Transactional
    fun cancelActiveStoryBans(
        seq: Long,
        now: LocalDateTime,
    ): Long =
        query
            .update(sanction)
            .set(sanction.canceledDt, now)
            .where(
                sanction.userSeq.eq(seq),
                sanction.kind.eq("STORY_BAN"),
                sanction.canceledDt.isNull,
                sanction.endDt.isNull.or(sanction.endDt.gt(now)),
            ).execute()

    /** 제재 하나를 해제한다(아직 해제되지 않은 것만). 바뀐 행 수. */
    @Transactional
    fun cancelSanction(
        userSeq: Long,
        sanctionSeq: Long,
        now: LocalDateTime,
    ): Long =
        query
            .update(sanction)
            .set(sanction.canceledDt, now)
            .where(sanction.sanctionSeq.eq(sanctionSeq), sanction.userSeq.eq(userSeq), sanction.canceledDt.isNull)
            .execute()
}
