package com.toady.admin.content

import com.toady.admin.Kst
import com.toady.admin.entity.FaqItemEntity
import com.toady.admin.entity.QFaqItemEntity
import com.toady.admin.persistence.TableCheck
import org.springframework.dao.DataAccessException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Service
import java.time.LocalDateTime

/**
 * 자주 묻는 질문(database.sql 27번 TB_FAQ_ITEM). 처음에는 API가 코드의 기본 질문으로 채운다.
 * 앱 화면(/faq)과 검색용 서버 페이지(/help/faq)가 1분 안에 같은 내용으로 바뀐다. 답의 [문구](/경로)는 사이트 안 링크가 된다.
 * 호출: ContentController의 질문 화면(/admin/faq).
 */
// @Service: 업무 로직 빈.
@Service
class FaqService(
    private val repository: ContentRepository,
    private val tables: TableCheck,
) {
    data class Item(
        val id: String,
        val groupId: String,
        val groupTitle: String,
        val question: String,
        val answer: String,
        val order: Int,
        val enabled: Boolean,
        val admin: String,
        val updatedAt: LocalDateTime?,
    )

    data class Group(
        val id: String,
        val title: String,
        val items: List<Item>,
    )

    /** 테이블이 있는지 확인한다(행은 읽지 않는다). 없으면 화면에 적용 안내를 보여 준다. */
    fun available(): Boolean = tables.exists(QFaqItemEntity.faqItemEntity)

    /** 모든 질문을 정렬 순서대로 읽어 묶음(GROUP_ID)별로 나눈다. */
    fun groups(): List<Group> =
        try {
            repository
                .faqItems()
                .map {
                    Item(it.itemId, it.groupId, it.groupTitle, it.question, it.answer, it.sortOrder, it.enabled, it.adminName, it.updateDt)
                }.groupBy { it.groupId }
                .map { (id, items) -> Group(id, items.first().groupTitle, items) }
        } catch (missing: DataAccessException) {
            emptyList()
        }

    fun find(id: String): Item? = groups().flatMap { it.items }.firstOrNull { it.id == id }

    /** 추가·수정 공통 검사. 문제 없으면 null. */
    private fun invalid(
        id: String,
        groupId: String,
        groupTitle: String,
        question: String,
        answer: String,
    ): String? =
        when {
            !ID.matches(id) || !ID.matches(groupId) -> "질문·묶음 ID는 영문 소문자·숫자·하이픈 2~40자입니다."
            groupTitle.trim().length !in 2..50 -> "묶음 이름은 2~50자입니다."
            question.trim().length !in 5..200 -> "질문은 5~200자입니다."
            answer.trim().length !in 10..4000 -> "답은 10~4000자입니다."
            else -> null
        }

    /** 질문 추가. 성공하면 null, 실패하면 안내 문구. */
    fun add(
        id: String,
        groupId: String,
        groupTitle: String,
        question: String,
        answer: String,
        order: Int,
        admin: String,
    ): String? {
        invalid(id, groupId, groupTitle, question, answer)?.let {
            return it
        }
        if (!available()) return "자주 묻는 질문 테이블이 없습니다. database.sql 27번과 관리자 계정 권한을 적용하세요."
        if (repository.faqExists(id)) return "이미 있는 질문 ID입니다."
        return try {
            repository.insert(
                FaqItemEntity(id, groupId, groupTitle.trim(), question.trim(), answer.trim(), order, true, admin.take(100), Kst.now()),
            )
            null
        } catch (duplicate: DataIntegrityViolationException) {
            // 확인과 저장 사이에 같은 ID가 먼저 저장된 경우.
            "이미 있는 질문 ID입니다."
        }
    }

    /** 질문 수정. 성공하면 null, 실패하면 안내 문구. */
    fun update(
        id: String,
        groupId: String,
        groupTitle: String,
        question: String,
        answer: String,
        order: Int,
        enabled: Boolean,
        admin: String,
    ): String? {
        invalid(id, groupId, groupTitle, question, answer)?.let {
            return it
        }
        val changed =
            try {
                repository.updateFaq(
                    FaqItemEntity(
                        id,
                        groupId,
                        groupTitle.trim(),
                        question.trim(),
                        answer.trim(),
                        order,
                        enabled,
                        admin.take(100),
                        Kst.now(),
                    ),
                )
            } catch (missing: DataAccessException) {
                0L
            }
        return if (changed > 0) null else "없는 질문입니다."
    }

    fun delete(id: String): Boolean =
        try {
            repository.deleteFaq(id) > 0
        } catch (missing: DataAccessException) {
            false
        }

    companion object {
        val ID = Regex("[a-z0-9-]{2,40}")
    }
}
