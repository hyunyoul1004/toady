package com.toady.admin.announcements

import com.toady.admin.Kst
import com.toady.admin.Page
import com.toady.admin.entity.AnnouncementDetail
import org.springframework.dao.DataAccessException
import org.springframework.stereotype.Service
import java.net.URLEncoder
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * 5개 유형의 공고(청약홈 수집 테이블)를 한 목록으로 찾고, 공고 하나의 운영 정보(조회·관심·댓글·시세 비교·투표)를 모은다.
 * 유형마다 테이블과 날짜 형식(YYYY-MM-DD / YYYYMMDD)이 다르고, 테이블·컬럼 차이는 엔티티(AnnouncementDetail)와 AnnouncementRepository가 맞춘다.
 * 읽기 전용이다. 읽는 테이블: TB_*_LTTOT_PBLANC_DETAIL·_MDL(스케줄러가 채움), TB_USAGE_EVENT, TB_FAVORITE, TB_PRICE_GAP, TB_RATE_POLL.
 * 호출: AdminController의 공고 목록·상세 화면, 대시보드(이름 찾기).
 */
// @Service: 업무 로직 빈. 생성자 매개변수(저장소)는 스프링이 넣어 준다.
@Service
class AnnouncementService(
    private val repository: AnnouncementRepository,
) {
    /** 공고 유형. 공고 ID는 서비스와 같은 '유형/주택관리번호/공고번호'. compactDates면 날짜가 YYYYMMDD다. */
    data class Type(
        val key: String,
        val label: String,
        val compactDates: Boolean = false,
    )

    /** 목록 한 줄. status는 접수 시작·종료일과 오늘 날짜로 계산한다. */
    data class Row(
        val id: String,
        val type: String,
        val houseNm: String,
        val address: String?,
        val start: LocalDate?,
        val end: LocalDate?,
        val area: String?,
        val supply: String?,
    ) {
        val typeLabel
            get() = TYPES[type]?.label ?: type

        val status
            get() = status(start, end)

        val statusLabel
            get() =
                when (status) {
                    "OPEN" -> "접수 중"
                    "UPCOMING" -> "접수 예정"
                    "CLOSED" -> "마감"
                    else -> "일정 없음"
                }
    }

    /** 주택형 한 줄(이름, 면적, 공급 세대수, 공급금액). */
    data class Unit(
        val label: String,
        val area: String?,
        val households: String?,
        val amount: String?,
    ) {
        /** 청약홈 공급금액은 만원 단위다. 숫자가 아니면 받은 그대로 보여 준다. */
        val amountLabel
            get() =
                amount
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { raw -> raw.replace(",", "").toLongOrNull()?.let { "%,d만원".format(it) } ?: raw } ?: "—"
    }

    /** 주변 시세 비교 결과(API가 계산해 TB_PRICE_GAP에 둔 값). q1·q3는 주변 거래가의 1·3사분위(만원). */
    data class Gap(
        val status: String,
        val dong: String?,
        val area: Int?,
        val supply: Long?,
        val q1: Long?,
        val q3: Long?,
        val basis: String?,
        val confidence: String?,
        val computedAt: LocalDateTime?,
    )

    /** 공고 상세 화면에 필요한 모든 값. 테이블이 없는 항목은 null로 두고 화면에서 숨긴다. */
    data class Detail(
        val row: Row,
        val kind: String?,
        val noticeDate: String?,
        val winnerDate: String?,
        val contract: String?,
        val moveIn: String?,
        val url: String?,
        val collectedAt: LocalDateTime?,
        val units: List<Unit>,
        val views30: Long?,
        val viewers30: Long?,
        val favorites: Long?,
        val gap: Gap?,
        val polls: List<Long>?,
    ) {
        val appPath
            get() = "/?subscriptSeq=" + URLEncoder.encode(row.id, Charsets.UTF_8)

        val pollTotal
            get() = polls?.sum() ?: 0

        val hasUnitArea
            get() = units.any { it.area != null }
    }

    /**
     * status: all · open · upcoming · closed. type: 유형 키 또는 all. 검색어는 단지명·주소 부분 일치.
     * 유형마다 테이블이 따로 있어 유형마다 읽어 합친 뒤 정렬·페이지를 나눈다
     * (관리자 전용이고 전체 공고가 수천 건 규모라 메모리 처리로 충분하다).
     */
    fun search(
        query: String?,
        type: String?,
        status: String?,
        page: Int,
        size: Int = PAGE_SIZE,
    ): Page<Row> {
        val types = TYPES.values.filter { type == null || type == "all" || it.key == type }
        val keyword = query?.trim()?.takeIf { it.isNotEmpty() }?.take(100)
        val all =
            types
                .flatMap { t -> optional { repository.details(t.key, keyword).map { row(t.key, it) } } ?: emptyList() }
                .filter { row ->
                    when (status) {
                        "open" -> row.status == "OPEN"
                        "upcoming" -> row.status == "UPCOMING"
                        "closed" -> row.status == "CLOSED"
                        else -> true
                    }
                }.sortedWith(compareByDescending<Row> { it.start ?: LocalDate.MIN }.thenBy { it.houseNm })
        val safePage = page.coerceIn(0, maxOf(0, (all.size - 1) / size))
        return Page(all.drop(safePage * size).take(size), all.size.toLong(), safePage, size)
    }

    /** 상세 엔티티 하나를 목록 한 줄로 바꾼다. */
    private fun row(
        type: String,
        d: AnnouncementDetail,
    ) = Row(
        "$type/${d.houseManageNo}/${d.pblancNo}",
        type,
        d.houseNm ?: "(이름 없음)",
        d.address,
        date(d.receiptStart),
        date(d.receiptEnd),
        d.subscrptAreaCodeNm,
        d.totSuplyHshldco,
    )

    /**
     * 공고 하나의 상세. 주소로 받은 키를 정규식(KEY)으로 확인한 뒤 조회한다.
     * 기본 정보를 먼저 읽고, copy로 조회수·관심·시세·투표를 하나씩 채운다(각각 실패해도 나머지는 보인다).
     */
    fun detail(
        type: String,
        house: String,
        notice: String,
    ): Detail? {
        if (type !in TYPES || !KEY.matches(house) || !KEY.matches(notice)) return null
        val d = repository.detail(type, house, notice) ?: return null
        val base =
            Detail(
                row(type, d),
                d.houseSecdNm,
                d.rcritPblancDe,
                d.przwnerPresnatnDe,
                d.cntrctCnclsBgnde,
                d.mvnPrearngeYm,
                d.pblancUrl?.takeIf { it.startsWith("http") },
                d.regDt,
                emptyList(),
                null,
                null,
                null,
                null,
                null,
            )
        val id = base.row.id
        val since = Kst.today().minusDays(29)
        return base.copy(
            units =
                optional { repository.units(type, house, notice).map { Unit(it.label ?: "-", it.area, it.households, it.amount) } }
                    ?: emptyList(),
            views30 = optional { repository.detailViews(id, since) },
            viewers30 = optional { repository.detailViewers(id, since) },
            favorites = optional { repository.favorites(type, house, notice) },
            gap =
                optional {
                    repository.gap(id)?.let {
                        Gap(
                            it.status,
                            it.dong,
                            it.area,
                            it.supplyManwon?.toLong(),
                            it.q1Manwon?.toLong(),
                            it.q3Manwon?.toLong(),
                            it.basis,
                            it.confidence,
                            it.computedDt,
                        )
                    }
                },
            polls =
                if (type != "apt") {
                    null
                } else {
                    optional {
                        val counts = repository.pollCounts(id)
                        (0..5).map { counts[it] ?: 0L }
                    }
                },
        )
    }

    /** 공고 ID → 단지명. 목록·대시보드에서 ID 대신 이름을 보여 줄 때 쓴다. 없는 공고는 빠진다. */
    fun names(ids: Collection<String>): Map<String, String> {
        val byType =
            ids.mapNotNull { id -> id.split('/').takeIf { it.size == 3 && TYPES.containsKey(it[0]) } }.groupBy { it[0] }
        val out = HashMap<String, String>()
        byType.forEach { (type, keys) ->
            optional {
                keys.map { it[1] }.distinct().chunked(200).forEach { houses ->
                    repository.names(type, houses).forEach { out["$type/${it.house}/${it.notice}"] = it.value ?: "" }
                }
            }
        }
        return out
    }

    /** 테이블이 아직 없거나(database.sql 미적용) 쿼리가 실패하면 null로 넘긴다. 화면 일부만 빠지고 전체는 열린다. */
    private fun <T> optional(block: () -> T): T? =
        try {
            block()
        } catch (missing: DataAccessException) {
            null
        }

    companion object {
        const val PAGE_SIZE = 30
        private val KEY = Regex("[A-Za-z0-9_-]{1,40}")

        /** 유형 키 → 화면 이름. 테이블은 AnnouncementRepository.TABLES가 같은 키로 고른다. */
        val TYPES: Map<String, Type> =
            linkedMapOf(
                "apt" to Type("apt", "APT"),
                "urban" to Type("urban", "오피스텔/도시형"),
                "remaining" to Type("remaining", "무순위·잔여세대"),
                "public-rental" to Type("public-rental", "공공지원 민간임대", compactDates = true),
                "optional" to Type("optional", "임의공급", compactDates = true),
            )

        /** 'YYYY-MM-DD'·'YYYYMMDD' 모두 받는다. */
        fun date(value: String?): LocalDate? {
            val digits = value?.filter { it.isDigit() } ?: return null
            return if (digits.length < 8) {
                null
            } else {
                runCatching {
                    LocalDate.of(
                        digits.substring(0, 4).toInt(),
                        digits.substring(4, 6).toInt(),
                        digits.substring(6, 8).toInt(),
                    )
                }.getOrNull()
            }
        }

        /** 접수 상태: 시작일 없음 NONE, 시작 전 UPCOMING, 종료일(없으면 시작일)까지 OPEN, 그 뒤 CLOSED. */
        fun status(
            start: LocalDate?,
            end: LocalDate?,
            today: LocalDate = Kst.today(),
        ): String =
            when {
                start == null -> "NONE"
                start.isAfter(today) -> "UPCOMING"
                !(end ?: start).isBefore(today) -> "OPEN"
                else -> "CLOSED"
            }
    }
}
