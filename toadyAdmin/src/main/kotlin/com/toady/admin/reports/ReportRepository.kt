package com.toady.admin.reports

import com.querydsl.core.types.dsl.BooleanExpression
import com.querydsl.core.types.dsl.Wildcard
import com.querydsl.jpa.impl.JPAQueryFactory
import com.toady.admin.entity.DmSettingEntity
import com.toady.admin.entity.QDmMessageEntity
import com.toady.admin.entity.QDmSettingEntity
import com.toady.admin.entity.QUserEntity
import com.toady.admin.entity.QUserReportEntity
import com.toady.admin.entity.UserReportEntity
import com.toady.admin.persistence.QuerydslRepository
import jakarta.persistence.EntityManager
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDateTime

/**
 * 신고(TB_USER_REPORT)·쪽지 맥락(TB_DM_MESSAGE)·쪽지 정지(TB_DM_SETTING) 조회와 변경(database.sql 25번).
 * 신고는 처리 컬럼(STATUS·ACTION_NOTE·HANDLED_BY·HANDLED_DT)만, 쪽지 설정은 정지 끝 시각과 갱신 시각만 바꾼다(관리자 DB 계정 권한).
 */
@Repository
class ReportRepository(
    query: JPAQueryFactory,
    em: EntityManager,
) : QuerydslRepository(query, em) {
    /** 신고 한 건과 신고한 회원·대상 회원의 닉네임. */
    data class ReportRow(
        val report: UserReportEntity,
        val reporter: String?,
        val target: String?,
    )

    /** 쪽지 한 통과 보낸 회원 닉네임. */
    data class MessageRow(
        val seq: Long,
        val content: String,
        val at: LocalDateTime?,
        val sender: String?,
    )

    private val r = QUserReportEntity.userReportEntity
    private val message = QDmMessageEntity.dmMessageEntity
    private val setting = QDmSettingEntity.dmSettingEntity

    fun openCount(): Long =
        query
            .select(Wildcard.count)
            .from(r)
            .where(r.status.eq("OPEN"))
            .fetchOne() ?: 0L

    /** open: true면 대기만(오래된 것부터), false면 처리된 것만, null이면 모두(최근 것부터). */
    fun search(
        open: Boolean?,
        offset: Long,
        limit: Long,
    ): Pair<Long, List<ReportRow>> {
        val condition: BooleanExpression? =
            when (open) {
                true -> r.status.eq("OPEN")
                false -> r.status.ne("OPEN")
                null -> null
            }
        val total =
            query
                .select(Wildcard.count)
                .from(r)
                .where(condition)
                .fetchOne() ?: 0L
        // 같은 회원 테이블을 신고자·대상자로 두 번 조인하므로 별칭을 따로 만든다.
        val reporter = QUserEntity("reporter")
        val target = QUserEntity("target")
        val rows =
            query
                .select(r, reporter.userNicName, target.userNicName)
                .from(r)
                .leftJoin(reporter)
                .on(reporter.userSeq.eq(r.reporterSeq))
                .leftJoin(target)
                .on(target.userSeq.eq(r.targetUserSeq))
                .where(condition)
                .orderBy(if (open == true) r.reportSeq.asc() else r.reportSeq.desc())
                .offset(offset)
                .limit(limit)
                .fetch()
                .map { ReportRow(it.get(r)!!, it.get(reporter.userNicName), it.get(target.userNicName)) }
        return total to rows
    }

    /** 한 회원을 대상으로 한 대기 신고 수. */
    fun openAgainst(userSeq: Long): Long =
        query
            .select(Wildcard.count)
            .from(r)
            .where(r.targetUserSeq.eq(userSeq), r.status.eq("OPEN"))
            .fetchOne() ?: 0L

    fun find(seq: Long): UserReportEntity? = query.selectFrom(r).where(r.reportSeq.eq(seq)).fetchFirst()

    /** 대기 신고를 닫는다. sameTarget이면 같은 대상의 다른 대기 신고도 함께 닫는다. 바뀐 행 수. */
    @Transactional
    fun close(
        report: UserReportEntity,
        sameTarget: Boolean,
        status: String,
        note: String?,
        admin: String,
        now: LocalDateTime,
    ): Long =
        query
            .update(r)
            .set(r.status, status)
            .set(r.actionNote, note)
            .set(r.handledBy, admin)
            .set(r.handledDt, now)
            .where(
                if (sameTarget) {
                    r.targetType
                        .eq(
                            report.targetType,
                        ).and(r.targetSeq.eq(report.targetSeq))
                } else {
                    r.reportSeq.eq(report.reportSeq)
                },
                r.status.eq("OPEN"),
            ).execute()

    /** 쪽지가 속한 대화 번호(보관 기간이 지나 지워졌으면 null). */
    fun threadOf(messageSeq: Long): Long? =
        query
            .select(message.threadSeq)
            .from(message)
            .where(message.messageSeq.eq(messageSeq))
            .fetchFirst()

    /** 대화에서 신고 쪽지 앞(포함)이나 뒤의 쪽지 몇 통. before면 최근 것부터 거슬러 읽는다. */
    fun messagesAround(
        threadSeq: Long,
        messageSeq: Long,
        before: Boolean,
        limit: Long,
    ): List<MessageRow> {
        val sender = QUserEntity("sender")
        return query
            .select(message.messageSeq, message.content, message.regDt, sender.userNicName)
            .from(message)
            .leftJoin(sender)
            .on(sender.userSeq.eq(message.senderSeq))
            .where(message.threadSeq.eq(threadSeq), if (before) message.messageSeq.loe(messageSeq) else message.messageSeq.gt(messageSeq))
            .orderBy(if (before) message.messageSeq.desc() else message.messageSeq.asc())
            .limit(limit)
            .fetch()
            .map {
                MessageRow(it.get(message.messageSeq)!!, it.get(message.content) ?: "", it.get(message.regDt), it.get(sender.userNicName))
            }
    }

    fun suspendedUntil(userSeq: Long): LocalDateTime? =
        query
            .select(setting.suspendedUntil)
            .from(setting)
            .where(setting.userSeq.eq(userSeq))
            .fetchFirst()

    /** 쪽지 정지 끝 시각을 바꾼다. 바뀐 행 수(0이면 설정 행이 아직 없다). */
    @Transactional
    fun updateSuspension(
        userSeq: Long,
        until: LocalDateTime?,
        now: LocalDateTime,
    ): Long =
        query
            .update(setting)
            .set(setting.suspendedUntil, until)
            .set(setting.updateDt, now)
            .where(setting.userSeq.eq(userSeq))
            .execute()

    /** 쪽지 설정 행을 처음 만든다(받기 설정은 기본값 ALL). */
    @Transactional
    fun insertSuspension(
        userSeq: Long,
        until: LocalDateTime,
        now: LocalDateTime,
    ) {
        insert(DmSettingEntity(userSeq, "ALL", until, now))
    }
}
