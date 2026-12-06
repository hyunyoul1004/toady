package com.toady.admin.entity

import jakarta.persistence.Column
import jakarta.persistence.Convert
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.LocalDateTime

// 공고 이야기(댓글)와 운영 기록·금칙어 테이블.

/**
 * TB_LTTOT_PBLANC_COMMENT: 공고 이야기(댓글). API의 JPA가 만든 테이블이다.
 * 관리자는 숨김(DELETE_YN·UPDATE_DT) 변경과 운영팀 글 추가만 할 수 있다. ANNOUNCEMENT_TYPE은 APT·PUBLIC_RENTAL처럼 대문자다.
 */
@Entity
@Table(name = "TB_LTTOT_PBLANC_COMMENT")
class CommentEntity(
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) @Column(name = "COMMENT_SEQ") var commentSeq: Long? = null,
    @Column(name = "ANNOUNCEMENT_TYPE") var announcementType: String = "",
    @Column(name = "HOUSE_MANAGE_NO") var houseManageNo: String = "",
    @Column(name = "PBLANC_NO") var pblancNo: String = "",
    @Column(name = "PARENT_COMMENT_SEQ") var parentCommentSeq: Long? = null,
    @Column(name = "CONTENT") var content: String = "",
    @Column(name = "RECOMMEND") var recommend: Int = 0,
    @Column(name = "OPPOSE") var oppose: Int = 0,
    @Convert(converter = YnConverter::class) @Column(name = "DELETE_YN") var deleted: Boolean = false,
    @Column(name = "CREATE_USER_SEQ") var createUserSeq: Long = 0,
    @Column(name = "REG_DT") var regDt: LocalDateTime? = null,
    @Column(name = "UPDATE_DT") var updateDt: LocalDateTime? = null,
)

/** TB_COMMENT_ADMIN_HIDE: 관리자가 숨긴 이야기 기록(database.sql 21번). 작성자가 직접 지운 글과 구분해 되살리기에 쓴다. */
@Entity
@Table(name = "TB_COMMENT_ADMIN_HIDE")
class CommentAdminHideEntity(
    @Id @Column(name = "COMMENT_SEQ") var commentSeq: Long = 0,
    @Column(name = "ADMIN_NAME") var adminName: String = "",
    @Column(name = "REG_DT") var regDt: LocalDateTime? = null,
)

/** TB_COMMENT_OFFICIAL: 운영팀 글 표시와 맨 위 고정(database.sql 27번). */
@Entity
@Table(name = "TB_COMMENT_OFFICIAL")
class CommentOfficialEntity(
    @Id @Column(name = "COMMENT_SEQ") var commentSeq: Long = 0,
    @Convert(converter = YnConverter::class) @Column(name = "PINNED_YN") var pinned: Boolean = false,
    @Column(name = "ADMIN_NAME") var adminName: String = "",
    @Column(name = "REG_DT") var regDt: LocalDateTime? = null,
)

/** TB_MODERATION_RULE: 금칙어(database.sql 26번). (PATTERN, SCOPE)가 유일하다. */
@Entity
@Table(name = "TB_MODERATION_RULE")
class ModerationRuleEntity(
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) @Column(name = "RULE_SEQ") var ruleSeq: Long? = null,
    @Column(name = "PATTERN") var pattern: String = "",
    @Column(name = "SCOPE") var scope: String = "ALL",
    @Column(name = "ACTION") var action: String = "BLOCK",
    @Convert(converter = YnConverter::class) @Column(name = "USE_YN") var enabled: Boolean = true,
    @Column(name = "NOTE") var note: String? = null,
    @Column(name = "ADMIN_NAME") var adminName: String = "",
    @Column(name = "REG_DT") var regDt: LocalDateTime? = null,
    @Column(name = "UPDATE_DT") var updateDt: LocalDateTime? = null,
)
