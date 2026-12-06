package com.toady.admin.announcements

import com.querydsl.core.types.dsl.EntityPathBase
import com.querydsl.core.types.dsl.Wildcard
import com.querydsl.jpa.impl.JPAQueryFactory
import com.toady.admin.entity.AnnouncementDetail
import com.toady.admin.entity.AnnouncementOverrideEntity
import com.toady.admin.entity.PriceGapEntity
import com.toady.admin.entity.QAnnouncementDetail
import com.toady.admin.entity.QAnnouncementOverrideEntity
import com.toady.admin.entity.QAptDetailEntity
import com.toady.admin.entity.QAptModelEntity
import com.toady.admin.entity.QFavoriteEntity
import com.toady.admin.entity.QOptionalDetailEntity
import com.toady.admin.entity.QOptionalModelEntity
import com.toady.admin.entity.QPriceGapEntity
import com.toady.admin.entity.QPublicRentalDetailEntity
import com.toady.admin.entity.QPublicRentalModelEntity
import com.toady.admin.entity.QRatePollEntity
import com.toady.admin.entity.QRemainingDetailEntity
import com.toady.admin.entity.QRemainingModelEntity
import com.toady.admin.entity.QUrbanDetailEntity
import com.toady.admin.entity.QUrbanModelEntity
import com.toady.admin.entity.QUsageEventEntity
import com.toady.admin.persistence.QuerydslRepository
import com.toady.admin.persistence.containsText
import com.toady.admin.metrics.ExclusionService
import jakarta.persistence.EntityManager
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * 공고 5개 유형(청약홈 수집 테이블)과 공고별 운영 정보 조회. 공고·주택형은 읽기만 한다.
 * 유형 키(apt·urban·remaining·public-rental·optional)로 테이블을 고른다. 상세는 공통 부모(AnnouncementDetail)의 경로로
 * 유형과 상관없이 같은 코드로 읽고, 주택형은 유형마다 컬럼이 달라 유형별로 나눠 읽는다.
 */
@Repository
class AnnouncementRepository(
    query: JPAQueryFactory,
    em: EntityManager,
    private val exclusions: ExclusionService,
) : QuerydslRepository(query, em) {
    /** 유형 하나의 상세 테이블: from에 쓸 엔티티 경로와 공통 컬럼 경로(같은 테이블을 가리킨다). */
    class DetailTable(
        val entity: EntityPathBase<out AnnouncementDetail>,
        val columns: QAnnouncementDetail,
    )

    /** 주택형 한 줄(이름, 면적, 공급 세대수, 공급금액). */
    data class UnitRow(
        val label: String?,
        val area: String?,
        val households: String?,
        val amount: String?,
    )

    /** 공고 키와 값 하나(이름·발표일 등). */
    data class Keyed(
        val house: String,
        val notice: String,
        val value: String?,
    )

    private val usage = QUsageEventEntity.usageEventEntity
    private val favorite = QFavoriteEntity.favoriteEntity
    private val gap = QPriceGapEntity.priceGapEntity
    private val poll = QRatePollEntity.ratePollEntity

    /** 유형 하나의 공고 전체. keyword가 있으면 단지명·주소 부분 일치만. */
    fun details(
        type: String,
        keyword: String? = null,
    ): List<AnnouncementDetail> {
        val t = TABLES.getValue(type)
        return query
            .selectFrom(t.entity)
            .where(keyword?.let { t.columns.houseNm.containsText(it).or(t.columns.address.containsText(it)) })
            .fetch()
    }

    fun detail(
        type: String,
        house: String,
        notice: String,
    ): AnnouncementDetail? {
        val t = TABLES.getValue(type)
        return query
            .selectFrom(t.entity)
            .where(t.columns.houseManageNo.eq(house), t.columns.pblancNo.eq(notice))
            .fetchFirst()
    }

    /** 주택관리번호 목록에 해당하는 공고의 단지명. */
    fun names(
        type: String,
        houses: Collection<String>,
    ): List<Keyed> = column(type, houses) { it.houseNm }

    /** 주택관리번호 목록에 해당하는 공고의 당첨자 발표일(청약홈 값 그대로). */
    fun winnerDates(
        type: String,
        houses: Collection<String>,
    ): List<Keyed> = column(type, houses) { it.przwnerPresnatnDe }

    private fun column(
        type: String,
        houses: Collection<String>,
        pick: (QAnnouncementDetail) -> com.querydsl.core.types.dsl.StringPath,
    ): List<Keyed> {
        val t = TABLES.getValue(type)
        val value = pick(t.columns)
        return query
            .select(t.columns.houseManageNo, t.columns.pblancNo, value)
            .from(t.entity)
            .where(t.columns.houseManageNo.`in`(houses))
            .fetch()
            .map { Keyed(it.get(t.columns.houseManageNo)!!, it.get(t.columns.pblancNo)!!, it.get(value)) }
    }

    /** 공고의 주택형 목록(모델 번호순). 유형마다 테이블·컬럼이 달라 나눠 읽는다(면적은 오피스텔·도시형과 공공지원 민간임대에만 있다). */
    fun units(
        type: String,
        house: String,
        notice: String,
    ): List<UnitRow> =
        when (type) {
            "apt" ->
                QAptModelEntity.aptModelEntity.let { m ->
                    query
                        .selectFrom(m)
                        .where(m.houseManageNo.eq(house), m.pblancNo.eq(notice))
                        .orderBy(m.modelNo.asc())
                        .fetch()
                        .map { UnitRow(it.label, null, it.households, it.amount) }
                }
            "urban" ->
                QUrbanModelEntity.urbanModelEntity.let { m ->
                    query
                        .selectFrom(m)
                        .where(m.houseManageNo.eq(house), m.pblancNo.eq(notice))
                        .orderBy(m.modelNo.asc())
                        .fetch()
                        .map { UnitRow(it.label, it.area, it.households, it.amount) }
                }
            "remaining" ->
                QRemainingModelEntity.remainingModelEntity.let { m ->
                    query
                        .selectFrom(m)
                        .where(m.houseManageNo.eq(house), m.pblancNo.eq(notice))
                        .orderBy(m.modelNo.asc())
                        .fetch()
                        .map { UnitRow(it.label, null, it.households, it.amount) }
                }
            "public-rental" ->
                QPublicRentalModelEntity.publicRentalModelEntity.let { m ->
                    query
                        .selectFrom(m)
                        .where(m.houseManageNo.eq(house), m.pblancNo.eq(notice))
                        .orderBy(m.modelNo.asc())
                        .fetch()
                        .map { UnitRow(it.label, it.area, it.households, it.amount) }
                }
            "optional" ->
                QOptionalModelEntity.optionalModelEntity.let { m ->
                    query
                        .selectFrom(m)
                        .where(m.houseManageNo.eq(house), m.pblancNo.eq(notice))
                        .orderBy(m.modelNo.asc())
                        .fetch()
                        .map { UnitRow(it.label, null, it.households, it.amount) }
                }
            else -> emptyList()
        }

    /** APT 공고별 주택형 수('주택관리번호/공고번호' → 수). 데이터 점검의 '주택형 없음'에 쓴다. */
    fun aptModelCounts(): Map<String, Long> {
        val m = QAptModelEntity.aptModelEntity
        return query
            .select(m.houseManageNo, m.pblancNo, Wildcard.count)
            .from(m)
            .groupBy(m.houseManageNo, m.pblancNo)
            .fetch()
            .associate { "${it.get(m.houseManageNo)}/${it.get(m.pblancNo)}" to (it.get(Wildcard.count) ?: 0L) }
    }

    /** since 이후 공고 상세 열람 수(지표 제외 브라우저 제외). */
    fun detailViews(
        id: String,
        since: LocalDate,
    ): Long =
        query
            .select(Wildcard.count)
            .from(usage)
            .where(usage.actionName.eq("detail_view"), usage.subjectId.eq(id), usage.visitDate.goe(since), exclusions.notExcluded(usage.visitorId))
            .fetchOne() ?: 0L

    /** since 이후 공고 상세를 연 사람 수(방문자 기준, 지표 제외 브라우저 제외). */
    fun detailViewers(
        id: String,
        since: LocalDate,
    ): Long =
        query
            .select(usage.visitorId.countDistinct())
            .from(usage)
            .where(usage.actionName.eq("detail_view"), usage.subjectId.eq(id), usage.visitDate.goe(since), exclusions.notExcluded(usage.visitorId))
            .fetchOne() ?: 0L

    /** 이 공고를 관심 공고로 저장한 회원 수. TB_FAVORITE의 유형 값은 소문자(apt·public-rental)다. */
    fun favorites(
        type: String,
        house: String,
        notice: String,
    ): Long =
        query
            .select(Wildcard.count)
            .from(favorite)
            .where(favorite.announcementType.eq(type), favorite.houseManageNo.eq(house), favorite.pblancNo.eq(notice))
            .fetchOne() ?: 0L

    fun gap(id: String): PriceGapEntity? = query.selectFrom(gap).where(gap.announcementId.eq(id)).fetchFirst()

    /** 경쟁률 예상 투표의 선택지별 수(선택지 → 수). 방문자 ID는 읽지 않는다(권한 없음). */
    fun pollCounts(id: String): Map<Int, Long> =
        query
            .select(poll.choice, Wildcard.count)
            .from(poll)
            .where(poll.announcementId.eq(id))
            .groupBy(poll.choice)
            .fetch()
            .associate { it.get(poll.choice)!! to (it.get(Wildcard.count) ?: 0L) }

    companion object {
        /** 유형 키 → 상세 테이블. _super는 같은 테이블을 공통 부모 컬럼 이름으로 가리키는 경로다. */
        val TABLES: Map<String, DetailTable> =
            mapOf(
                "apt" to QAptDetailEntity.aptDetailEntity.let { DetailTable(it, it._super) },
                "urban" to QUrbanDetailEntity.urbanDetailEntity.let { DetailTable(it, it._super) },
                "remaining" to QRemainingDetailEntity.remainingDetailEntity.let { DetailTable(it, it._super) },
                "public-rental" to QPublicRentalDetailEntity.publicRentalDetailEntity.let { DetailTable(it, it._super) },
                "optional" to QOptionalDetailEntity.optionalDetailEntity.let { DetailTable(it, it._super) },
            )
    }
}

/**
 * 공고 숨김·안내·확인한 위치 주소(TB_ANNOUNCEMENT_OVERRIDE). 키의 유형 값은 APT·PUBLIC_RENTAL처럼 대문자다.
 * 처음 저장할 때는 MariaDB 한 문장 upsert(INSERT … ON DUPLICATE KEY UPDATE)를 네이티브 SQL로 쓴다.
 * '없으면 INSERT, 있으면 UPDATE'를 두 문장으로 나누면 같은 공고를 동시에 처음 저장할 때 InnoDB 간격 잠금끼리 교착되어 한쪽이 실패한다.
 */
@Repository
class OverrideRepository(
    query: JPAQueryFactory,
    em: EntityManager,
) : QuerydslRepository(query, em) {
    /** 공고 키(유형 대문자, 주택관리번호, 공고번호). */
    data class Key(
        val type: String,
        val house: String,
        val notice: String,
    )

    private val o = QAnnouncementOverrideEntity.announcementOverrideEntity

    private fun of(key: Key) = o.announcementType.eq(key.type).and(o.houseManageNo.eq(key.house)).and(o.pblancNo.eq(key.notice))

    fun find(key: Key): AnnouncementOverrideEntity? = query.selectFrom(o).where(of(key)).fetchFirst()

    /** 숨김·안내를 비운다(행은 남긴다). */
    @Transactional
    fun clearHideAndNotice(
        key: Key,
        admin: String,
        now: LocalDateTime,
    ): Long =
        query
            .update(o)
            .set(o.hidden, false)
            .setNull(o.notice)
            .set(o.adminName, admin)
            .set(o.updateDt, now)
            .where(of(key))
            .execute()

    /** 숨김을 켜거나 안내 문구를 저장한다. 행이 없으면 만들고, 있으면 숨김·안내만 바꾼다(위치 주소는 그대로). */
    @Transactional
    fun upsertHideAndNotice(
        key: Key,
        hidden: Boolean,
        notice: String?,
        admin: String,
        now: LocalDateTime,
    ) {
        val flag = if (hidden) "Y" else "N"
        em
            .createNativeQuery(
                "INSERT INTO TB_ANNOUNCEMENT_OVERRIDE (ANNOUNCEMENT_TYPE, HOUSE_MANAGE_NO, PBLANC_NO, HIDDEN_YN, NOTICE, ADMIN_NAME, UPDATE_DT) VALUES (?1,?2,?3,?4,?5,?6,?7) " +
                    "ON DUPLICATE KEY UPDATE HIDDEN_YN=?4, NOTICE=?5, ADMIN_NAME=?6, UPDATE_DT=?7",
            ).setParameter(1, key.type)
            .setParameter(2, key.house)
            .setParameter(3, key.notice)
            .setParameter(4, flag)
            .setParameter(5, notice)
            .setParameter(6, admin)
            .setParameter(7, now)
            .executeUpdate()
    }

    /** 확인한 위치 주소를 저장한다. 행이 없으면 숨김 없이 만들고, 있으면 위치 주소만 바꾼다. */
    @Transactional
    fun upsertLocation(
        key: Key,
        address: String,
        admin: String,
        now: LocalDateTime,
    ) {
        em
            .createNativeQuery(
                "INSERT INTO TB_ANNOUNCEMENT_OVERRIDE (ANNOUNCEMENT_TYPE, HOUSE_MANAGE_NO, PBLANC_NO, HIDDEN_YN, LOCATION_ADDRESS, ADMIN_NAME, UPDATE_DT) VALUES (?1,?2,?3,'N',?4,?5,?6) " +
                    "ON DUPLICATE KEY UPDATE LOCATION_ADDRESS=?4, ADMIN_NAME=?5, UPDATE_DT=?6",
            ).setParameter(1, key.type)
            .setParameter(2, key.house)
            .setParameter(3, key.notice)
            .setParameter(4, address)
            .setParameter(5, admin)
            .setParameter(6, now)
            .executeUpdate()
    }

    /** 확인한 위치 주소를 지운다(있는 행만). */
    @Transactional
    fun clearLocation(
        key: Key,
        admin: String,
        now: LocalDateTime,
    ): Long =
        query
            .update(o)
            .setNull(o.locationAddress)
            .set(o.adminName, admin)
            .set(o.updateDt, now)
            .where(of(key))
            .execute()

    /** 위치 주소가 없는 행을 지운다(숨김·안내를 비울 때). */
    @Transactional
    fun deleteWithoutLocation(key: Key): Long = query.delete(o).where(of(key), o.locationAddress.isNull).execute()

    /** 숨김·안내·위치가 모두 빈 행을 지워 원래대로 둔다. */
    @Transactional
    fun deleteIfBlank(key: Key): Long =
        query
            .delete(o)
            .where(of(key), o.hidden.isFalse, o.notice.isNull, o.locationAddress.isNull)
            .execute()

    fun hiddenCount(): Long =
        query
            .select(Wildcard.count)
            .from(o)
            .where(o.hidden.isTrue)
            .fetchOne() ?: 0L

    /** 운영자가 확인한 위치 주소가 있는 행 전체. */
    fun confirmedLocations(): List<AnnouncementOverrideEntity> = query.selectFrom(o).where(o.locationAddress.isNotNull).fetch()
}
