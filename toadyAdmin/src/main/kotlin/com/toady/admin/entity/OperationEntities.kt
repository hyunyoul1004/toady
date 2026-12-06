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

// 방문 지표·수집 이력·메일 발송·관리자 작업 이력·사이트 콘텐츠(공지·질문·생활권·설정) 테이블.

/** TB_PAGE_VIEW: 익명 페이지 조회(방문자 ID는 브라우저 저장소의 무작위 값, IP 미저장). 유입처는 세션 첫 조회에만 있다. */
@Entity
@Table(name = "TB_PAGE_VIEW")
class PageViewEntity(
    @Id @Column(name = "EVENT_ID") var eventId: String = "",
    @Column(name = "VISITOR_ID") var visitorId: String = "",
    @Column(name = "SESSION_ID") var sessionId: String = "",
    @Column(name = "PAGE_PATH") var pagePath: String = "",
    @Column(name = "REFERRER_HOST") var referrerHost: String? = null,
    @Column(name = "VISIT_DATE") var visitDate: LocalDate = LocalDate.MIN,
    @Column(name = "REG_DT") var regDt: LocalDateTime? = null,
)

/** TB_USAGE_EVENT: 익명 행동 기록(상세 열람·관심 저장·공유·알림 켬 등). SUBJECT_ID는 공고 ID 또는 tool/… 이름이다. */
@Entity
@Table(name = "TB_USAGE_EVENT")
class UsageEventEntity(
    @Id @Column(name = "EVENT_ID") var eventId: String = "",
    @Column(name = "VISITOR_ID") var visitorId: String = "",
    @Column(name = "ACTION_NAME") var actionName: String = "",
    @Column(name = "SUBJECT_ID") var subjectId: String = "",
    @Column(name = "VISIT_DATE") var visitDate: LocalDate = LocalDate.MIN,
    @Column(name = "REG_DT") var regDt: LocalDateTime? = null,
)

/** TB_ANALYTICS_EXCLUDED_VISITOR: 지표에서 뺄 운영자 브라우저(database.sql 20번). */
@Entity
@Table(name = "TB_ANALYTICS_EXCLUDED_VISITOR")
class ExcludedVisitorEntity(
    @Id @Column(name = "VISITOR_ID") var visitorId: String = "",
    @Column(name = "LABEL") var label: String = "",
    @Column(name = "REG_DT") var regDt: LocalDateTime? = null,
)

/** TB_SEARCH_STAT의 키. */
data class SearchStatKey(
    var statDate: LocalDate = LocalDate.MIN,
    var term: String = "",
    var emptyYn: String = "N",
) : Serializable

/** TB_SEARCH_STAT: 날짜·검색어별 검색 수(방문자와 연결하지 않음, database.sql 27번). EMPTY_YN은 결과 0건 여부('Y'/'N', 키 컬럼이라 변환기를 쓰지 않는다). */
@Entity
@Table(name = "TB_SEARCH_STAT")
@IdClass(SearchStatKey::class)
class SearchStatEntity(
    @Id @Column(name = "STAT_DATE") var statDate: LocalDate = LocalDate.MIN,
    @Id @Column(name = "TERM") var term: String = "",
    @Id @Column(name = "EMPTY_YN") var emptyYn: String = "N",
    @Column(name = "HITS") var hits: Int = 0,
)

/** TB_SCHEDULER_ADMIN_JOB: 스케줄러 수집 실행 이력(스케줄러가 쓰고 관리자는 읽기만). */
@Entity
@Table(name = "TB_SCHEDULER_ADMIN_JOB")
class SchedulerJobEntity(
    @Id @Column(name = "JOB_ID") var jobId: String = "",
    @Column(name = "JOB_KIND") var jobKind: String = "",
    @Column(name = "JOB_SOURCE") var jobSource: String = "",
    @Column(name = "STATUS") var status: String = "",
    @Column(name = "MESSAGE") var message: String = "",
    @Column(name = "CREATED_AT") var createdAt: LocalDateTime? = null,
    @Column(name = "FINISHED_AT") var finishedAt: LocalDateTime? = null,
)

/** TB_MAIL_ATTEMPT: API의 메일 발송 시도 기록(최근 24시간 한도 계산용, REG_DT는 UTC). */
@Entity
@Table(name = "TB_MAIL_ATTEMPT")
class MailAttemptEntity(
    @Id @Column(name = "ID") var id: String = "",
    @Column(name = "MAIL_KIND") var mailKind: String = "",
    @Column(name = "REG_DT") var regDt: LocalDateTime? = null,
)

/** TB_REMINDER_DELIVERY의 키. */
data class ReminderDeliveryKey(
    var userSeq: Long = 0,
    var sendDate: LocalDate = LocalDate.MIN,
) : Serializable

/** TB_REMINDER_DELIVERY: 회원별·날짜별 일정 알림 메일 발송 결과. */
@Entity
@Table(name = "TB_REMINDER_DELIVERY")
@IdClass(ReminderDeliveryKey::class)
class ReminderDeliveryEntity(
    @Id @Column(name = "USER_SEQ") var userSeq: Long = 0,
    @Id @Column(name = "SEND_DATE") var sendDate: LocalDate = LocalDate.MIN,
    @Column(name = "STATUS") var status: String = "",
    @Column(name = "UPDATED_AT") var updatedAt: LocalDateTime? = null,
)

/** TB_ADMIN_AUDIT: 관리자 작업 이력(database.sql 26번). 추가만 하고 고치거나 지우지 않는다. */
@Entity
@Table(name = "TB_ADMIN_AUDIT")
class AdminAuditEntity(
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) @Column(name = "AUDIT_SEQ") var auditSeq: Long? = null,
    @Column(name = "ADMIN_NAME") var adminName: String = "",
    @Column(name = "ACTION") var action: String = "",
    @Column(name = "TARGET_TYPE") var targetType: String = "",
    @Column(name = "TARGET_ID") var targetId: String = "",
    @Column(name = "BEFORE_VALUE") var beforeValue: String? = null,
    @Column(name = "AFTER_VALUE") var afterValue: String? = null,
    @Column(name = "NOTE") var note: String? = null,
    @Column(name = "REG_DT") var regDt: LocalDateTime? = null,
)

/** TB_SITE_NOTICE: 사이트 공지·배너(database.sql 27번). 시작·끝 시각 사이에만 보인다. */
@Entity
@Table(name = "TB_SITE_NOTICE")
class SiteNoticeEntity(
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) @Column(name = "NOTICE_SEQ") var noticeSeq: Long? = null,
    @Column(name = "MESSAGE") var message: String = "",
    @Column(name = "LINK_URL") var linkUrl: String? = null,
    @Column(name = "LINK_LABEL") var linkLabel: String? = null,
    @Column(name = "PLACEMENT") var placement: String = "ALL",
    @Column(name = "LEVEL") var level: String = "INFO",
    @Column(name = "START_DT") var startDt: LocalDateTime? = null,
    @Column(name = "END_DT") var endDt: LocalDateTime? = null,
    @Convert(converter = YnConverter::class) @Column(name = "USE_YN") var enabled: Boolean = true,
    @Column(name = "ADMIN_NAME") var adminName: String = "",
    @Column(name = "UPDATE_DT") var updateDt: LocalDateTime? = null,
)

/** TB_FAQ_ITEM: 자주 묻는 질문(database.sql 27번). GROUP_ID로 묶어 보여 준다. */
@Entity
@Table(name = "TB_FAQ_ITEM")
class FaqItemEntity(
    @Id @Column(name = "ITEM_ID") var itemId: String = "",
    @Column(name = "GROUP_ID") var groupId: String = "",
    @Column(name = "GROUP_TITLE") var groupTitle: String = "",
    @Column(name = "QUESTION") var question: String = "",
    @Column(name = "ANSWER") var answer: String = "",
    @Column(name = "SORT_ORDER") var sortOrder: Int = 0,
    @Convert(converter = YnConverter::class) @Column(name = "USE_YN") var enabled: Boolean = true,
    @Column(name = "ADMIN_NAME") var adminName: String = "",
    @Column(name = "UPDATE_DT") var updateDt: LocalDateTime? = null,
)

/** TB_LIVING_AREA: 생활권(database.sql 27번). SLUG는 공개 주소라 바꾸지 않고, 관리자 계정에 DELETE 권한도 없다. */
@Entity
@Table(name = "TB_LIVING_AREA")
class LivingAreaEntity(
    @Id @Column(name = "SLUG") var slug: String = "",
    @Column(name = "LABEL") var label: String = "",
    @Column(name = "ALIASES") var aliases: String = "",
    @Column(name = "TERMS") var terms: String = "",
    @Column(name = "SCOPE") var scope: String = "",
    @Column(name = "DESCRIPTION") var description: String = "",
    @Column(name = "SORT_ORDER") var sortOrder: Int = 0,
    @Convert(converter = YnConverter::class) @Column(name = "USE_YN") var enabled: Boolean = true,
    @Column(name = "ADMIN_NAME") var adminName: String = "",
    @Column(name = "UPDATE_DT") var updateDt: LocalDateTime? = null,
)

/** TB_APP_SETTING: 서비스 설정 키·값(database.sql 27번). 행이 없으면 API가 환경변수 기본값을 쓴다. */
@Entity
@Table(name = "TB_APP_SETTING")
class AppSettingEntity(
    @Id @Column(name = "SETTING_KEY") var settingKey: String = "",
    @Column(name = "SETTING_VALUE") var settingValue: String = "",
    @Column(name = "ADMIN_NAME") var adminName: String = "",
    @Column(name = "UPDATE_DT") var updateDt: LocalDateTime? = null,
)
