package com.toady.admin.members

import com.toady.admin.Kst
import com.toady.admin.Page
import com.toady.admin.announcements.AnnouncementService
import org.slf4j.LoggerFactory
import org.springframework.dao.DataAccessException
import org.springframework.stereotype.Service
import java.time.LocalDateTime

/**
 * 회원 조회와 잠금/해제. 잠긴 계정은 API 로그인에서 거절된다(LOCK_YN).
 * 비밀번호·인증 코드는 다루지 않으며, 조치는 관리자 이름과 함께 로그로 남긴다.
 * 테이블: TB_USER(조회·잠금), TB_FAVORITE·TB_PUSH_SUBSCRIPTION·TB_LTTOT_PBLANC_COMMENT(건수 조회).
 * 호출: AdminController의 회원 목록·상세 화면.
 */
// @Service: 업무 로직 빈.
@Service
class MemberService(
    private val repository: MemberRepository,
    private val announcements: AnnouncementService,
) {
    /** 관심 공고 한 줄. 회원의 비공개 메모는 관리자 화면에도 보여 주지 않는다. */
    data class Favorite(
        val id: String,
        val houseNm: String?,
        val stage: Int,
        val savedAt: LocalDateTime?,
    ) {
        val stageLabel
            get() = STAGES.getOrElse(stage) { "관심" }

        val adminPath
            get() = "/admin/announcements/$id"
    }

    /** 회원 상세 화면 값. 테이블이 없는 항목은 null. */
    data class Detail(
        val member: Member,
        val updatedAt: LocalDateTime?,
        val favorites: List<Favorite>?,
        val pushSubscriptions: Long?,
    )

    /** 회원 한 명의 상세. 기본 정보는 search를 회원 번호 조건으로 재사용해 같은 모양으로 얻는다. */
    fun detail(seq: Long): Detail? {
        val member = search(null, null, 0, 1, seq).items.firstOrNull() ?: return null
        val updated = repository.find(seq)?.updateDt
        val favorites =
            try {
                val rows =
                    repository.favorites(seq).map {
                        Favorite("${it.announcementType}/${it.houseManageNo}/${it.pblancNo}", null, it.stage, it.regDt)
                    }
                val names = announcements.names(rows.map { it.id })
                rows.map { it.copy(houseNm = names[it.id]) }
            } catch (missing: DataAccessException) {
                null
            }
        val push =
            try {
                repository.pushSubscriptions(seq)
            } catch (missing: DataAccessException) {
                null
            }
        return Detail(member, updated, favorites, push)
    }

    /** 목록 한 줄. status는 탈퇴 > 잠김 > 미인증 > 정상 순서로 하나만 보인다. */
    data class Member(
        val seq: Long,
        val email: String,
        val nickname: String,
        val certified: Boolean,
        val locked: Boolean,
        val withdrawn: Boolean,
        val createdAt: LocalDateTime?,
        val lockedAt: LocalDateTime?,
        val favorites: Long,
        val comments: Long,
    ) {
        val status
            get() =
                when {
                    withdrawn -> "탈퇴"
                    locked -> "잠김"
                    !certified -> "미인증"
                    else -> "정상"
                }
    }

    /** filter: all · certified · unverified · locked · withdrawn. 검색어는 이메일·닉네임 부분 일치. */
    fun search(
        query: String?,
        filter: String?,
        page: Int,
        size: Int = PAGE_SIZE,
        seq: Long? = null,
    ): Page<Member> {
        val safePage = page.coerceIn(0, 10_000)
        val (total, rows) =
            repository.search(
                query?.trim()?.takeIf { it.isNotEmpty() }?.take(100),
                filter,
                seq,
                safePage.toLong() * size,
                size.toLong(),
            )
        val items =
            rows.map { (u, favorites, comments) ->
                Member(
                    u.userSeq,
                    u.userEmail,
                    u.userNicName,
                    u.emailCertified,
                    u.locked,
                    u.withdrawn,
                    u.createDt,
                    u.lockDt,
                    favorites,
                    comments,
                )
            }
        return Page(items, total, safePage, size)
    }

    /** 잠그거나 푼다. 탈퇴 회원은 바꾸지 않는다. 바뀐 행이 없으면 false. */
    fun setLocked(
        seq: Long,
        locked: Boolean,
        admin: String,
    ): Boolean {
        val changed = repository.setLocked(seq, locked, Kst.now())
        if (changed == 1L) log.info("관리자 회원 {}: userSeq={}, admin={}", if (locked) "잠금" else "잠금 해제", seq, admin)
        return changed == 1L
    }

    companion object {
        const val PAGE_SIZE = 30

        /** 서비스 나의 청약 진행 단계(stageRules.js와 같은 순서). */
        val STAGES = listOf("관심", "신청 예정", "신청 완료", "당첨", "미당첨", "계약 완료")
        private val log = LoggerFactory.getLogger(MemberService::class.java)
    }
}
