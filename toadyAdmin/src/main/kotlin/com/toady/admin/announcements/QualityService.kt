package com.toady.admin.announcements

import com.toady.admin.Kst
import com.toady.admin.entity.AnnouncementDetail
import com.toady.admin.entity.QAnnouncementOverrideEntity
import com.toady.admin.persistence.TableCheck
import org.springframework.dao.DataAccessException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate

/**
 * 공고 데이터 품질 점검과 위치 확인 대기열.
 * - 위치 확인: 접수 중·예정이거나 최근 공고 중 주소에 지번·도로명 번호가 없어(지구·블록 주소) 지도에 정확히 놓을 수 없는 공고.
 *   운영자가 확인한 주소를 넣어도 앱이 지도 검색으로 다시 검증한 뒤에만 핀을 놓는다(엉뚱한 곳에 확정하지 않게).
 * - 데이터 점검: 주소·접수일 누락, 날짜 형식 불일치(유형별 YYYY-MM-DD / YYYYMMDD), APT 주택형 누락.
 * 읽기: 공고 상세·주택형 테이블. 쓰기: TB_ANNOUNCEMENT_OVERRIDE.LOCATION_ADDRESS(database.sql 27번).
 * 호출: AdminController의 위치 확인(/admin/locations)·데이터 점검(/admin/data-check) 화면.
 */
// @Service: 업무 로직 빈.
@Service
class QualityService(
    private val announcements: AnnouncementRepository,
    private val overrides: OverrideRepository,
    private val tables: TableCheck,
) {
    /** 데이터 점검에서 찾은 문제 하나. 공고 하나에 문제가 여러 개면 여러 줄이 된다. */
    data class Issue(
        val id: String,
        val typeLabel: String,
        val houseNm: String,
        val address: String?,
        val start: LocalDate?,
        val problem: String,
    ) {
        val adminPath
            get() = "/admin/announcements/$id"
    }

    /** 위치 확인 대기 공고. confirmed가 있으면 운영자가 이미 주소를 넣은 것이다. */
    data class Pending(
        val id: String,
        val typeLabel: String,
        val houseNm: String,
        val address: String?,
        val start: LocalDate?,
        val confirmed: String?,
    ) {
        val adminPath
            get() = "/admin/announcements/$id"
    }

    /** 주소에 '동·리·로·길 + 번호'가 있으면 지번·도로명 주소로 본다(앱 resolveLocation의 지번 판정과 같은 기준). */
    fun hasParcel(address: String?): Boolean = address != null && PARCEL.containsMatchIn(address)

    /** 최근 공고(접수 시작이 30일 전 이후 또는 아직 없음) 중 위치 확인이 필요한 것. confirmed는 운영자가 넣은 주소. */
    fun locationQueue(includeConfirmed: Boolean): List<Pending> {
        val confirmed = confirmedAddresses()
        val since = Kst.today().minusDays(30)
        return AnnouncementService.TYPES.values
            .flatMap { t ->
                try {
                    announcements.details(t.key).mapNotNull { d ->
                        val start = AnnouncementService.date(d.receiptStart)
                        val id = "${t.key}/${d.houseManageNo}/${d.pblancNo}"
                        if (start != null && start.isBefore(since)) {
                            null
                        } else {
                            Pending(id, t.label, d.houseNm ?: "(이름 없음)", d.address, start, confirmed[id])
                        }
                    }
                } catch (missing: DataAccessException) {
                    emptyList()
                }
            }.filter { !hasParcel(it.address) && (includeConfirmed || it.confirmed == null) }
            .sortedWith(compareBy<Pending, LocalDate?>(nullsLast()) { it.start }.thenBy { it.id })
    }

    /** 운영자가 확인한 주소 전체(공고 ID → 주소). DB의 유형 값(PUBLIC_RENTAL)을 화면 ID 모양(public-rental)으로 바꾼다. */
    fun confirmedAddresses(): Map<String, String> =
        try {
            overrides.confirmedLocations().associate {
                "${it.announcementType.lowercase().replace('_', '-')}/${it.houseManageNo}/${it.pblancNo}" to it.locationAddress!!
            }
        } catch (missing: DataAccessException) {
            emptyMap()
        }

    /** 위치 주소를 저장할 테이블이 준비됐는지 확인한다(database.sql 26·27번 적용 여부). */
    fun locationReady(): Boolean = tables.exists(QAnnouncementOverrideEntity.announcementOverrideEntity)

    /** 운영자가 확인한 주소를 저장한다(빈 값이면 지운다). 지번·도로명 번호가 있는 주소만 받는다. 이전 값을 돌려준다. */
    // @Transactional: 저장과 빈 행 정리를 한 트랜잭션으로 묶는다(컨트롤러 같은 다른 빈에서 부를 때 적용).
    @Transactional
    fun saveLocation(
        id: String,
        address: String,
        admin: String,
    ): Result<String?> {
        val key = OverrideService.key(id) ?: return Result.failure(IllegalArgumentException("공고를 찾을 수 없습니다."))
        val text = address.trim().replace(Regex("\\s+"), " ").take(200)
        if (text.isNotEmpty() && !hasParcel(text)) {
            return Result.failure(IllegalArgumentException("지번(예: 동패동 1234-5)이나 도로명 번호(예: 동패로 123)가 있는 주소를 넣어 주세요."))
        }
        val before = overrides.find(key)?.locationAddress
        val now = Kst.now()
        if (text.isEmpty()) {
            // 지울 때는 행을 만들 필요가 없으므로 있는 행만 비운다.
            overrides.clearLocation(key, admin.take(100), now)
        } else {
            // 한 문장 upsert: 행이 없으면 만들고, 있으면 위치 주소만 바꾼다(숨김·안내는 그대로 둔다).
            overrides.upsertLocation(key, text, admin.take(100), now)
        }
        // 숨김·안내·위치가 모두 비면 행을 지워 원래대로 둔다.
        overrides.deleteIfBlank(key)
        return Result.success(before)
    }

    /** 최근 90일·앞으로의 공고에서 데이터 문제를 찾는다. */
    fun issues(): List<Issue> {
        val since = Kst.today().minusDays(90)
        return AnnouncementService.TYPES.values
            .flatMap { t ->
                val compact = t.compactDates
                try {
                    // APT만 주택형 수를 함께 본다(공고마다 세지 않고 한 번에 묶어 센다).
                    val models = if (t.key == "apt") announcements.aptModelCounts() else null
                    announcements.details(t.key).flatMap { d -> problems(t, d, since, compact, models) }
                } catch (missing: DataAccessException) {
                    emptyList()
                }
            }.sortedWith(compareBy<Issue, LocalDate?>(nullsLast()) { it.start }.thenBy { it.id })
    }

    /** 공고 하나의 데이터 문제. 최근 90일 전에 접수(없으면 공고일)한 공고는 보지 않는다. */
    private fun problems(
        t: AnnouncementService.Type,
        d: AnnouncementDetail,
        since: LocalDate,
        compact: Boolean,
        models: Map<String, Long>?,
    ): List<Issue> {
        val start = AnnouncementService.date(d.receiptStart)
        val notice = AnnouncementService.date(d.rcritPblancDe)
        if ((start ?: notice)?.isBefore(since) == true) return emptyList()
        val id = "${t.key}/${d.houseManageNo}/${d.pblancNo}"
        val problems = ArrayList<String>()
        if (d.address.isNullOrBlank()) problems += "주소 없음"
        if (d.receiptStart.isNullOrBlank() || d.receiptEnd.isNullOrBlank()) problems += "접수 일정 없음"
        listOf(d.receiptStart, d.receiptEnd, d.rcritPblancDe)
            .filterNotNull()
            .filter { it.isNotBlank() }
            .forEach { value ->
                val ok = if (compact) value.matches(Regex("\\d{8}")) else value.matches(Regex("\\d{4}-\\d{2}-\\d{2}"))
                if (!ok && problems.none { it.startsWith("날짜 형식") }) {
                    problems += "날짜 형식(${if (compact) "YYYYMMDD" else "YYYY-MM-DD"} 아님): $value"
                }
            }
        if (models != null && (models["${d.houseManageNo}/${d.pblancNo}"] ?: 0L) == 0L) problems += "주택형·분양가 없음"
        return problems.map { Issue(id, t.label, d.houseNm ?: "(이름 없음)", d.address, start, it) }
    }

    // PARCEL: '한글·숫자 + 동/리/로/길 + 공백 + (산) + 번호(-부번)' 모양. 예: 동패동 1234-5, 동패로 123.
    companion object {
        private val PARCEL = Regex("[가-힣\\d]+(동|리|로|길)\\s+(산\\s*)?\\d+(-\\d+)?")
    }
}
