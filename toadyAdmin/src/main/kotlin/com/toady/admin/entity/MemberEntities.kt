package com.toady.admin.entity

import jakarta.persistence.Column
import jakarta.persistence.Convert
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.IdClass
import jakarta.persistence.Table
import java.io.Serializable
import java.time.LocalDate
import java.time.LocalDateTime

// 회원·관심 공고·알림 구독·제재·쪽지·신고 테이블.
// 관리자 DB 계정(toady_admin)은 일부 테이블에서 정해진 컬럼만 읽고 쓸 수 있다(database.sql 19·25·26번 GRANT).
// 그래서 엔티티에는 권한이 있는 컬럼만 매핑하고, 값을 바꿀 때는 엔티티를 저장(save)하지 않고 바꿀 컬럼만 고르는 QueryDSL update를 쓴다.
// 테이블은 API·스케줄러가 만들고 관리한다(ddl-auto: none). 컬럼을 바꾸면 여기와 admin-schema.sql도 함께 고친다.

/** TB_USER: 회원. 비밀번호·인증 코드 컬럼은 권한이 없어 매핑하지 않는다. 바꿀 수 있는 것은 잠금·닉네임뿐이다. */
@Entity
@Table(name = "TB_USER")
class UserEntity(
    @Id @Column(name = "USER_SEQ") var userSeq: Long = 0,
    @Column(name = "USER_EMAIL") var userEmail: String = "",
    @Column(name = "USER_NIC_NAME") var userNicName: String = "",
    @Convert(converter = YnConverter::class) @Column(name = "EMAIL_CERTIFY_YN") var emailCertified: Boolean = false,
    @Convert(converter = YnConverter::class) @Column(name = "LOCK_YN") var locked: Boolean = false,
    @Column(name = "LOCK_DT") var lockDt: LocalDateTime? = null,
    @Convert(converter = YnConverter::class) @Column(name = "WITHDRAWAL_YN") var withdrawn: Boolean = false,
    @Column(name = "CREATE_DT") var createDt: LocalDateTime? = null,
    @Column(name = "UPDATE_DT") var updateDt: LocalDateTime? = null,
)

/** TB_FAVORITE의 키(회원·유형·주택관리번호·공고번호). */
data class FavoriteKey(
    var userSeq: Long = 0,
    var announcementType: String = "",
    var houseManageNo: String = "",
    var pblancNo: String = "",
) : Serializable

/** TB_FAVORITE: 관심 공고. 회원의 비공개 메모(NOTE)는 권한도 없고 매핑하지 않는다. */
@Entity
@Table(name = "TB_FAVORITE")
@IdClass(FavoriteKey::class)
class FavoriteEntity(
    @Id @Column(name = "USER_SEQ") var userSeq: Long = 0,
    @Id @Column(name = "ANNOUNCEMENT_TYPE") var announcementType: String = "",
    @Id @Column(name = "HOUSE_MANAGE_NO") var houseManageNo: String = "",
    @Id @Column(name = "PBLANC_NO") var pblancNo: String = "",
    @Column(name = "STAGE") var stage: Int = 0,
    @Column(name = "EMAIL_ENABLED") var emailEnabled: Boolean = false,
    @Column(name = "REG_DT") var regDt: LocalDateTime? = null,
)

/**
 * TB_PUSH_SUBSCRIPTION: 웹 푸시 구독. 관리자는 키(ENDPOINT_HASH)와 구독 주소를 읽을 권한이 없다.
 * 엔티티를 통째로 읽지 말고 count(*)·컬럼 선택으로만 조회한다(키를 읽는 순간 권한 오류).
 */
@Entity
@Table(name = "TB_PUSH_SUBSCRIPTION")
class PushSubscriptionEntity(
    @Id @Column(name = "ENDPOINT_HASH") var endpointHash: String = "",
    @Column(name = "USER_SEQ") var userSeq: Long? = null,
    @Column(name = "AREA_SLUGS") var areaSlugs: String = "",
    @Column(name = "LAST_ATTEMPT_DATE") var lastAttemptDate: LocalDate? = null,
    @Column(name = "LAST_DIGEST_DT") var lastDigestDt: LocalDateTime? = null,
    @Column(name = "LAST_SUCCESS_DT") var lastSuccessDt: LocalDateTime? = null,
)

/** TB_MEMBER_VISIT_DAY의 키. */
data class MemberVisitDayKey(
    var userSeq: Long = 0,
    var visitDate: LocalDate = LocalDate.MIN,
) : Serializable

/** TB_MEMBER_VISIT_DAY: 회원이 서비스에 온 날(database.sql 29번). 회원 재방문 지표에 쓴다. */
@Entity
@Table(name = "TB_MEMBER_VISIT_DAY")
@IdClass(MemberVisitDayKey::class)
class MemberVisitDayEntity(
    @Id @Column(name = "USER_SEQ") var userSeq: Long = 0,
    @Id @Column(name = "VISIT_DATE") var visitDate: LocalDate = LocalDate.MIN,
)

/** TB_MEMBER_MEMO: 관리자 회원 메모(database.sql 27번). 추가만 하고 고치지 않는다. */
@Entity
@Table(name = "TB_MEMBER_MEMO")
class MemberMemoEntity(
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) @Column(name = "MEMO_SEQ") var memoSeq: Long? = null,
    @Column(name = "USER_SEQ") var userSeq: Long = 0,
    @Column(name = "MEMO") var memo: String = "",
    @Column(name = "ADMIN_NAME") var adminName: String = "",
    @Column(name = "REG_DT") var regDt: LocalDateTime? = null,
)

/** TB_USER_SANCTION: 회원 제재(database.sql 26번). 관리자는 추가와 해제 시각(CANCELED_DT) 변경만 할 수 있다. */
@Entity
@Table(name = "TB_USER_SANCTION")
class UserSanctionEntity(
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) @Column(name = "SANCTION_SEQ") var sanctionSeq: Long? = null,
    @Column(name = "USER_SEQ") var userSeq: Long = 0,
    @Column(name = "KIND") var kind: String = "",
    @Column(name = "REASON") var reason: String = "",
    @Column(name = "MEMO") var memo: String? = null,
    @Column(name = "START_DT") var startDt: LocalDateTime? = null,
    @Column(name = "END_DT") var endDt: LocalDateTime? = null,
    @Column(name = "CANCELED_DT") var canceledDt: LocalDateTime? = null,
    @Column(name = "SEEN_DT") var seenDt: LocalDateTime? = null,
    @Column(name = "ADMIN_NAME") var adminName: String = "",
    @Column(name = "REG_DT") var regDt: LocalDateTime? = null,
)

/** TB_DM_SETTING: 회원별 쪽지 설정. 관리자는 쪽지 정지 끝 시각만 바꾼다(행이 없으면 만든다). */
@Entity
@Table(name = "TB_DM_SETTING")
class DmSettingEntity(
    @Id @Column(name = "USER_SEQ") var userSeq: Long = 0,
    @Column(name = "RECEIVE_POLICY") var receivePolicy: String = "ALL",
    @Column(name = "SUSPENDED_UNTIL") var suspendedUntil: LocalDateTime? = null,
    @Column(name = "UPDATE_DT") var updateDt: LocalDateTime? = null,
)

/** TB_DM_MESSAGE: 쪽지. 신고된 쪽지와 앞뒤 맥락을 볼 때만 읽는다. */
@Entity
@Table(name = "TB_DM_MESSAGE")
class DmMessageEntity(
    @Id @Column(name = "MESSAGE_SEQ") var messageSeq: Long = 0,
    @Column(name = "THREAD_SEQ") var threadSeq: Long = 0,
    @Column(name = "SENDER_SEQ") var senderSeq: Long = 0,
    @Column(name = "CONTENT") var content: String = "",
    @Column(name = "REG_DT") var regDt: LocalDateTime? = null,
)

/** TB_USER_REPORT: 회원·이야기·쪽지 신고(database.sql 25번). 관리자는 처리 상태 컬럼만 바꾼다. */
@Entity
@Table(name = "TB_USER_REPORT")
class UserReportEntity(
    @Id @Column(name = "REPORT_SEQ") var reportSeq: Long = 0,
    @Column(name = "REPORTER_SEQ") var reporterSeq: Long = 0,
    @Column(name = "TARGET_USER_SEQ") var targetUserSeq: Long = 0,
    @Column(name = "TARGET_TYPE") var targetType: String = "",
    @Column(name = "TARGET_SEQ") var targetSeq: Long = 0,
    @Column(name = "REASON") var reason: String = "",
    @Column(name = "DETAIL") var detail: String? = null,
    @Column(name = "STATUS") var status: String = "OPEN",
    @Column(name = "ACTION_NOTE") var actionNote: String? = null,
    @Column(name = "HANDLED_BY") var handledBy: String? = null,
    @Column(name = "HANDLED_DT") var handledDt: LocalDateTime? = null,
    @Column(name = "REG_DT") var regDt: LocalDateTime? = null,
)
