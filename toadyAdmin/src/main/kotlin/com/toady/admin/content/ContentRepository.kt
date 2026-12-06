package com.toady.admin.content

import com.querydsl.jpa.impl.JPAQueryFactory
import com.toady.admin.entity.AppSettingEntity
import com.toady.admin.entity.FaqItemEntity
import com.toady.admin.entity.LivingAreaEntity
import com.toady.admin.entity.QAppSettingEntity
import com.toady.admin.entity.QFaqItemEntity
import com.toady.admin.entity.QLivingAreaEntity
import com.toady.admin.entity.QSiteNoticeEntity
import com.toady.admin.entity.SiteNoticeEntity
import com.toady.admin.persistence.QuerydslRepository
import jakarta.persistence.EntityManager
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDateTime

/** 사이트 공지·자주 묻는 질문·생활권·서비스 설정 테이블(database.sql 27번) 조회와 변경. 호출: content 패키지의 서비스. */
@Repository
class ContentRepository(
    query: JPAQueryFactory,
    em: EntityManager,
) : QuerydslRepository(query, em) {
    private val notice = QSiteNoticeEntity.siteNoticeEntity
    private val faq = QFaqItemEntity.faqItemEntity
    private val area = QLivingAreaEntity.livingAreaEntity
    private val setting = QAppSettingEntity.appSettingEntity

    fun notices(limit: Long): List<SiteNoticeEntity> =
        query
            .selectFrom(notice)
            .orderBy(notice.noticeSeq.desc())
            .limit(limit)
            .fetch()

    /** 노출 켬·끔. 바뀐 행 수. */
    @Transactional
    fun setNoticeEnabled(
        seq: Long,
        enabled: Boolean,
        admin: String,
        now: LocalDateTime,
    ): Long =
        query
            .update(notice)
            .set(notice.enabled, enabled)
            .set(notice.adminName, admin)
            .set(notice.updateDt, now)
            .where(notice.noticeSeq.eq(seq))
            .execute()

    @Transactional
    fun deleteNotice(seq: Long): Long = query.delete(notice).where(notice.noticeSeq.eq(seq)).execute()

    fun faqItems(): List<FaqItemEntity> = query.selectFrom(faq).orderBy(faq.sortOrder.asc(), faq.itemId.asc()).fetch()

    fun faqExists(id: String): Boolean =
        query
            .selectOne()
            .from(faq)
            .where(faq.itemId.eq(id))
            .fetchFirst() != null

    /** 질문 수정. 바뀐 행 수(0이면 없는 질문). */
    @Transactional
    fun updateFaq(item: FaqItemEntity): Long =
        query
            .update(faq)
            .set(faq.groupId, item.groupId)
            .set(faq.groupTitle, item.groupTitle)
            .set(faq.question, item.question)
            .set(faq.answer, item.answer)
            .set(faq.sortOrder, item.sortOrder)
            .set(faq.enabled, item.enabled)
            .set(faq.adminName, item.adminName)
            .set(faq.updateDt, item.updateDt)
            .where(faq.itemId.eq(item.itemId))
            .execute()

    @Transactional
    fun deleteFaq(id: String): Long = query.delete(faq).where(faq.itemId.eq(id)).execute()

    fun areas(): List<LivingAreaEntity> = query.selectFrom(area).orderBy(area.sortOrder.asc(), area.slug.asc()).fetch()

    fun areaExists(slug: String): Boolean =
        query
            .selectOne()
            .from(area)
            .where(area.slug.eq(slug))
            .fetchFirst() != null

    /** 생활권 수정(slug는 바꾸지 않는다). 바뀐 행 수. */
    @Transactional
    fun updateArea(item: LivingAreaEntity): Long =
        query
            .update(area)
            .set(area.label, item.label)
            .set(area.aliases, item.aliases)
            .set(area.terms, item.terms)
            .set(area.scope, item.scope)
            .set(area.description, item.description)
            .set(area.sortOrder, item.sortOrder)
            .set(area.enabled, item.enabled)
            .set(area.adminName, item.adminName)
            .set(area.updateDt, item.updateDt)
            .where(area.slug.eq(item.slug))
            .execute()

    fun settings(): List<AppSettingEntity> = query.selectFrom(setting).fetch()

    /** 설정 값을 저장한다. 행이 없으면 처음 저장하는 키라 새로 넣는다. */
    @Transactional
    fun saveSetting(
        key: String,
        value: String,
        admin: String,
        now: LocalDateTime,
    ) {
        val changed =
            query
                .update(setting)
                .set(setting.settingValue, value)
                .set(setting.adminName, admin)
                .set(setting.updateDt, now)
                .where(setting.settingKey.eq(key))
                .execute()
        if (changed == 0L) insert(AppSettingEntity(key, value, admin, now))
    }

    /** 설정 행을 지워 환경변수 기본값으로 되돌린다(관리자 계정에 DELETE 권한 필요, database.sql 34번). */
    @Transactional
    fun deleteSetting(key: String): Long = query.delete(setting).where(setting.settingKey.eq(key)).execute()
}
