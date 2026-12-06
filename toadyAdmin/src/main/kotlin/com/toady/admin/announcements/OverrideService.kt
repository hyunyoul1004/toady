package com.toady.admin.announcements

import com.toady.admin.Kst
import com.toady.admin.entity.QAnnouncementOverrideEntity
import com.toady.admin.persistence.TableCheck
import org.springframework.dao.DataAccessException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDateTime

/**
 * 공고 숨김·정정 안내(database.sql 26번 TB_ANNOUNCEMENT_OVERRIDE). 공고 원본은 바꾸지 않는다.
 * 숨기면 API가 목록·검색·캘린더·사이트맵·RSS에서 빼고 새 이야기를 막는다(1분 안에 반영). 안내 문구는 공고 상세 위에 보인다.
 * 같은 행에 운영자가 확인한 위치 주소(LOCATION_ADDRESS)도 함께 둔다(QualityService가 저장).
 * 호출: AdminController의 공고 상세 화면.
 */
// @Service: 업무 로직 빈.
@Service
class OverrideService(
    private val repository: OverrideRepository,
    private val tables: TableCheck,
) {
    /** 공고 하나의 운영 설정. empty면 원본 그대로 보이는 상태다. */
    data class Override(
        val hidden: Boolean,
        val notice: String?,
        val admin: String?,
        val updatedAt: LocalDateTime?,
    ) {
        val empty
            get() = !hidden && notice.isNullOrBlank()

        /** 작업 이력에 남길 요약. */
        val summary
            get() = (if (hidden) "숨김" else "공개") + (notice?.takeIf { it.isNotBlank() }?.let { " · 안내: $it" } ?: "")
    }

    /** 테이블이 있는지 확인한다(행은 읽지 않는다). */
    fun available(): Boolean = tables.exists(QAnnouncementOverrideEntity.announcementOverrideEntity)

    /** id: apt/주택관리번호/공고번호 (관리자 화면 주소와 같은 모양). */
    fun get(id: String): Override? {
        val key = key(id) ?: return null
        return try {
            repository.find(key)?.let { Override(it.hidden, it.notice, it.adminName, it.updateDt) }
        } catch (missing: DataAccessException) {
            null
        }
    }

    /** 숨김 여부와 안내 문구를 저장한다. 둘 다 비면 행을 지워 원래대로 돌린다. 저장 전 값을 돌려준다. */
    // @Transactional: 저장 전 값 읽기와 저장·정리를 한 트랜잭션으로 묶는다(컨트롤러 같은 다른 빈에서 부를 때 적용).
    @Transactional
    fun save(
        id: String,
        hidden: Boolean,
        notice: String,
        admin: String,
    ): Pair<Boolean, Override?> {
        val key = key(id) ?: return false to null
        if (!available()) return false to null
        val before = get(id)
        val text =
            notice
                .trim()
                .replace(Regex("\\s+"), " ")
                .take(500)
                .ifEmpty { null }
        if (!hidden && text == null) {
            // 숨김·안내를 비운다. 운영자가 확인한 위치 주소(27번)가 남아 있으면 행은 지우지 않는다.
            repository.clearHideAndNotice(key, admin.take(100), Kst.now())
            repository.deleteWithoutLocation(key)
            return true to before
        }
        // 한 문장 upsert: 행이 없으면 만들고, 있으면 숨김·안내만 바꾼다(위치 주소는 그대로 둔다).
        repository.upsertHideAndNotice(key, hidden, text, admin.take(100), Kst.now())
        return true to before
    }

    /** 숨긴 공고 수(목록 안내용). */
    fun hiddenCount(): Long? =
        try {
            repository.hiddenCount()
        } catch (missing: DataAccessException) {
            null
        }

    companion object {
        private val PART = Regex("[A-Za-z0-9_-]{1,40}")

        /** apt/H/P → (APT, H, P). public-rental → PUBLIC_RENTAL. */
        fun key(id: String): OverrideRepository.Key? {
            val parts = id.split('/')
            if (
                parts.size != 3 ||
                parts[0] !in AnnouncementService.TYPES.keys ||
                !PART.matches(parts[1]) ||
                !PART.matches(parts[2])
            ) {
                return null
            }
            return OverrideRepository.Key(parts[0].uppercase().replace('-', '_'), parts[1], parts[2])
        }
    }
}
