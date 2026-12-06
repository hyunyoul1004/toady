package com.toady.admin.comments

import com.toady.admin.Kst
import com.toady.admin.Page
import com.toady.admin.announcements.AnnouncementService
import com.toady.admin.entity.CommentEntity
import com.toady.admin.entity.CommentOfficialEntity
import com.toady.admin.entity.QCommentAdminHideEntity
import com.toady.admin.entity.QCommentOfficialEntity
import com.toady.admin.persistence.TableCheck
import org.slf4j.LoggerFactory
import org.springframework.dao.DataAccessException
import org.springframework.stereotype.Service
import org.springframework.transaction.TransactionException
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.net.URLEncoder
import java.time.LocalDateTime

/**
 * 공고 댓글 모니터링과 숨김/복구. 서비스와 같은 규칙으로 원댓글을 숨기면 답글도 함께 숨긴다(DELETE_YN).
 * 숨긴 댓글은 지우지 않으므로 복구할 수 있다.
 * 서비스 화면에서는 '이야기'라고 부른다. 테이블: TB_LTTOT_PBLANC_COMMENT(댓글), TB_COMMENT_ADMIN_HIDE(관리자 숨김 기록),
 * TB_COMMENT_OFFICIAL(운영팀 글 표시·고정). 호출: AdminController(이야기 목록·회원·공고 상세), ReportService(신고 처리).
 */
// @Service: 업무 로직 빈.
@Service
class CommentService(
    private val repository: CommentRepository,
    private val announcements: AnnouncementService,
    private val tables: TableCheck,
) {
    /** 목록 한 줄. deleted는 DELETE_YN='Y'(숨김 또는 작성자 삭제)이고, adminHidden이 둘을 구분한다. */
    data class Comment(
        val seq: Long,
        val announcementId: String,
        val parentSeq: Long?,
        val content: String,
        val deleted: Boolean,
        val authorSeq: Long,
        val author: String?,
        val createdAt: LocalDateTime?,
        val updatedAt: LocalDateTime?,
        val houseNm: String? = null,
        val adminHidden: Boolean = false,
    ) {
        /** 숨김 사유. 작성자가 직접 지운 댓글은 관리자가 되살리지 않는다. */
        val hiddenLabel
            get() = if (adminHidden) "관리자 숨김" else "작성자 삭제"

        /** 앱 공고 상세 주소(새 창). */
        val appPath
            get() = "/?subscriptSeq=" + URLEncoder.encode(announcementId, Charsets.UTF_8)

        /** 관리자 공고 상세 주소. */
        val adminPath
            get() = "/admin/announcements/$announcementId"
    }

    /**
     * state: visible · hidden · all. 검색어는 내용·작성자 닉네임 부분 일치.
     * announcementId·authorSeq를 주면 그 공고·회원의 댓글만(상세 화면용).
     */
    fun search(
        query: String?,
        state: String?,
        page: Int,
        size: Int = PAGE_SIZE,
        announcementId: String? = null,
        authorSeq: Long? = null,
    ): Page<Comment> {
        val safePage = page.coerceIn(0, 10_000)
        val (total, rows) =
            repository.search(
                announcementId?.split('/')?.takeIf { it.size == 3 }?.let { (type, house, notice) ->
                    repository.inAnnouncement(type.uppercase().replace('-', '_'), house, notice)
                },
                authorSeq,
                when (state) {
                    "hidden" -> true
                    "all" -> null
                    else -> false
                },
                query?.trim()?.takeIf { it.isNotEmpty() }?.take(100),
                safePage.toLong() * size,
                size.toLong(),
            )
        val items =
            rows.map { (c, author) ->
                Comment(
                    c.commentSeq ?: 0,
                    "${c.announcementType.lowercase().replace('_', '-')}/${c.houseManageNo}/${c.pblancNo}",
                    c.parentCommentSeq,
                    c.content,
                    c.deleted,
                    c.createUserSeq,
                    author,
                    c.regDt,
                    c.updateDt,
                )
            }
        // 공고 ID 대신 단지명을 함께 보여 준다.
        val names = announcements.names(items.map { it.announcementId }.distinct())
        val hiddenByAdmin = adminHidden(items.filter { it.deleted }.map { it.seq })
        return Page(
            items.map { it.copy(houseNm = names[it.announcementId], adminHidden = it.seq in hiddenByAdmin) },
            total,
            safePage,
            size,
        )
    }

    /** 관리자가 숨긴 댓글 번호. 기록 테이블(database.sql 21번)이 없으면 비어 있다(되살리기도 막힌다). */
    private fun adminHidden(seqs: List<Long>): Set<Long> {
        if (seqs.isEmpty() || !hideRecordReady()) return emptySet()
        return try {
            repository.adminHidden(seqs)
        } catch (missing: DataAccessException) {
            emptySet()
        }
    }

    /**
     * 관리자 숨김 기록 테이블(database.sql 21번)이 있는지. 숨김·복구 트랜잭션에 들어가기 전에 확인한다
     * (트랜잭션 안에서 없는 테이블을 조회하면 그 트랜잭션 전체가 되돌려지기 때문이다).
     */
    private fun hideRecordReady(): Boolean = tables.exists(QCommentAdminHideEntity.commentAdminHideEntity)

    /**
     * 숨긴다. 원댓글이면 답글도 함께 숨긴다. 바뀐 댓글 수를 돌려준다.
     * 관리자가 숨긴 댓글만 기록해 두어, 작성자가 직접 지운 댓글(같은 DELETE_YN='Y')을 되살리지 않게 한다.
     */
    // @Transactional: 원글과 답글 숨김을 한 트랜잭션으로 묶는다(숨김 기록은 커밋 뒤 따로 남긴다). 다른 빈에서 부를 때만 적용된다
    // (같은 클래스 안에서 부르면 스프링 프록시를 거치지 않으므로, hideAllBy는 자기 트랜잭션을 따로 건다).
    @Transactional
    fun hide(
        seq: Long,
        admin: String,
    ): Int {
        val now = Kst.now()
        val targets = repository.visibleWithReplies(seq)
        if (targets.isEmpty()) return 0
        val changed = repository.setDeleted(targets, true, now).toInt()
        // 숨김 기록은 숨김이 커밋된 뒤 따로 남긴다. 기록 저장이 실패해도 숨김은 그대로 두고 경고만 남기며,
        // 숨김이 되돌려지면(hideAllBy 중간 실패 등) 기록도 남기지 않는다.
        afterCommit { recordHides(targets, admin.take(100), now) }
        if (changed > 0) log.info("관리자 댓글 숨김: commentSeq={}, total={}, admin={}", seq, changed, admin)
        return changed
    }

    /** 숨김 기록을 남긴다. 테이블이 없거나 저장이 실패하면 경고만 남긴다(숨김은 이미 반영됨, 되살리기만 막힌다). */
    private fun recordHides(
        targets: List<Long>,
        admin: String,
        at: LocalDateTime,
    ) {
        val failure =
            if (!hideRecordReady()) {
                null
            } else {
                try {
                    repository.recordHides(targets, admin, at)
                    return
                } catch (error: DataAccessException) {
                    error
                } catch (error: TransactionException) {
                    error
                }
            }
        log.warn(
            "관리자 숨김 기록 {}건을 남기지 못했습니다(TB_COMMENT_ADMIN_HIDE, database.sql 21번 적용 여부 확인): {}",
            targets.size,
            failure?.message ?: "테이블 없음",
        )
    }

    /** 진행 중인 트랜잭션이 커밋된 뒤 실행한다. 트랜잭션 밖에서 불리면 바로 실행한다. */
    private fun afterCommit(action: () -> Unit) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) return action()
        TransactionSynchronizationManager.registerSynchronization(
            object : TransactionSynchronization {
                override fun afterCommit() = action()
            },
        )
    }

    /** 한 회원이 쓴 보이는 이야기를 모두 숨긴다(원글이면 답글도 함께). 숨긴 건수를 돌려준다. */
    // @Transactional: 안에서 부르는 hide()는 같은 클래스 호출이라 트랜잭션이 따로 걸리지 않는다.
    // 그래서 여기서 한 번에 묶어, 중간에 실패하면 앞서 숨긴 댓글까지 모두 되돌린다(숨김 기록은 커밋 뒤에만 남으므로 함께 남지 않는다)(한 번에 최대 1000건이라 짧게 끝난다).
    @Transactional
    fun hideAllBy(
        userSeq: Long,
        admin: String,
    ): Int {
        val roots = repository.visibleBy(userSeq, 1000)
        return roots.sumOf { hide(it, admin) }
    }

    /**
     * 운영팀 계정으로 이야기를 쓴다(database.sql 27번 TB_COMMENT_OFFICIAL에 운영팀 글로 표시). parentSeq가 있으면 그 원글의 답글.
     * pinned면 공고 이야기 맨 위에 고정한다(원글만). 새 이야기 번호를 돌려준다.
     */
    // 댓글 INSERT와 운영팀 표시 INSERT를 한 트랜잭션으로 묶는다. 표시 저장이 실패하면 댓글도 되돌린다.
    @Transactional
    fun writeOfficial(
        announcementId: String,
        officialUserSeq: Long,
        content: String,
        parentSeq: Long?,
        pinned: Boolean,
        admin: String,
    ): Long {
        val (type, house, notice) = announcementId.split('/').also { require(it.size == 3) }
        val typeName = type.uppercase().replace('-', '_')
        if (parentSeq != null) {
            require(repository.visibleRootIn(parentSeq, repository.inAnnouncement(typeName, house, notice))) {
                "답글을 달 원글을 찾을 수 없습니다."
            }
        }
        val now = Kst.now()
        // persist 하면 DB가 매긴 COMMENT_SEQ(AUTO_INCREMENT)가 엔티티에 채워진다.
        val seq =
            repository
                .insert(
                    CommentEntity(
                        announcementType = typeName,
                        houseManageNo = house,
                        pblancNo = notice,
                        parentCommentSeq = parentSeq,
                        content = content.trim(),
                        createUserSeq = officialUserSeq,
                        regDt = now,
                    ),
                ).commentSeq!!
        repository.insert(CommentOfficialEntity(seq, pinned && parentSeq == null, admin.take(100), now))
        log.info("운영팀 이야기 작성: commentSeq={}, announcement={}, admin={}", seq, announcementId, admin)
        return seq
    }

    /** 운영팀 원글 고정·해제. 바뀐 행이 없으면 false. */
    fun setPinned(
        seq: Long,
        pinned: Boolean,
    ): Boolean =
        try {
            repository.setPinned(seq, pinned) > 0
        } catch (missing: DataAccessException) {
            false
        }

    /** 공고의 운영팀 글 번호와 고정 여부. */
    fun officialIn(announcementId: String): Map<Long, Boolean> {
        val parts = announcementId.split('/')
        if (parts.size != 3) return emptyMap()
        return try {
            repository.officialIn(repository.inAnnouncement(parts[0].uppercase().replace('-', '_'), parts[1], parts[2]))
        } catch (missing: DataAccessException) {
            emptyMap()
        }
    }

    /** 운영팀 글 테이블(database.sql 27번)이 있는지. 없으면 운영팀 글쓰기 칸을 숨긴다. */
    fun officialReady(): Boolean = tables.exists(QCommentOfficialEntity.commentOfficialEntity)

    /** 관리자가 숨긴 댓글을 되살린다. 작성자가 지운 댓글과 원댓글이 숨겨진 답글은 되살리지 않는다. */
    @Transactional
    fun restore(
        seq: Long,
        admin: String,
    ): RestoreResult {
        val target = repository.find(seq)?.takeIf { it.deleted } ?: return RestoreResult.NOT_FOUND
        if (seq !in adminHidden(listOf(seq))) return RestoreResult.NOT_ADMIN_HIDDEN
        target.parentCommentSeq?.let { parentSeq ->
            if (repository.find(parentSeq)?.deleted == true) return RestoreResult.PARENT_HIDDEN
        }
        val now = Kst.now()
        // 원댓글을 숨긴 시각. hide()는 원댓글과 함께 숨긴 답글에 같은 시각을 남기므로, 그 시각의 답글만 함께 되살린다.
        val hiddenAt = repository.hiddenAt(seq)
        val changed = repository.setDeleted(listOf(seq), false, now).toInt()
        repository.deleteHideRecords(listOf(seq))
        // 원댓글을 숨길 때 함께 숨긴 답글만 되살린다. 그보다 먼저 따로 숨긴 답글(예: 욕설)과 작성자가 지운 답글은 그대로 둔다.
        if (changed == 1 && target.parentCommentSeq == null && hiddenAt != null) {
            val hiddenByAdmin = repository.repliesHiddenAt(seq, hiddenAt)
            repository.setDeleted(hiddenByAdmin, false, now)
            repository.deleteHideRecords(hiddenByAdmin)
        }
        if (changed == 1) log.info("관리자 댓글 복구: commentSeq={}, admin={}", seq, admin)
        return if (changed == 1) RestoreResult.RESTORED else RestoreResult.NOT_FOUND
    }

    /** 되살리기 결과. 컨트롤러가 결과마다 다른 안내 문구를 보여 준다. */
    enum class RestoreResult {
        RESTORED,
        PARENT_HIDDEN,
        NOT_ADMIN_HIDDEN,
        NOT_FOUND,
    }

    companion object {
        const val PAGE_SIZE = 30
        private val log = LoggerFactory.getLogger(CommentService::class.java)
    }
}
