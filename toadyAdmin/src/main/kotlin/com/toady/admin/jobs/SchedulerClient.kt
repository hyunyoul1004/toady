package com.toady.admin.jobs

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.MediaType
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestClientResponseException
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * 스케줄러 내부 API(/internal/admin) 호출. 수집 실행기와 자동 일정 타이머는 스케줄러 프로세스에 있다.
 * 토큰은 스케줄러와 공유하는 SCHEDULER_INTERNAL_TOKEN이며, 실패하면 화면에 보여 줄 문장으로 바꿔 던진다.
 * 호출: AdminController의 수집 작업 화면(/admin/jobs). 이 앱은 수집 테이블을 직접 바꾸지 않는다.
 */
// @Component: 빈으로 등록한다. @Value로 application.yml의 toady.scheduler.* 값을 받는다.
@Component
class SchedulerClient(
    @Value("\${toady.scheduler.base-url}") baseUrl: String,
    @Value("\${toady.scheduler.token:}") private val token: String,
) {
    /** 스케줄러 AdminJob JSON을 받는 그릇. 스케줄러에 새 필드가 생겨도 깨지지 않게 모르는 필드는 무시한다. */
    // @JsonIgnoreProperties(ignoreUnknown = true): JSON에 이 클래스에 없는 키가 있어도 오류 없이 넘긴다.
    @JsonIgnoreProperties(ignoreUnknown = true)
    data class Job(
        val id: String,
        val kind: String,
        val source: String,
        val startDate: LocalDate,
        val endDate: LocalDate,
        val status: String,
        val totalChunks: Int,
        val completedChunks: Int,
        val cancelRequested: Boolean,
        val requestedBy: String,
        val message: String,
        val createdAt: LocalDateTime?,
        val startedAt: LocalDateTime?,
        val finishedAt: LocalDateTime?,
        val statusLabel: String? = null,
    ) {
        val active
            get() = status in setOf("QUEUED", "RUNNING", "WAITING")

        val kindLabel
            get() = JobKind.label(kind)
    }

    /** 자동 일정 하나(스케줄러 AdminSchedule). cronExpression에는 '|'로 이은 여러 cron이 올 수 있다. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    data class Schedule(
        val kind: String,
        val enabled: Boolean,
        val cronExpression: String,
        val lookbackDays: Int,
        val nextRun: LocalDateTime?,
        // 설정을 마지막으로 저장한 시각(한국시간). 막 켠 일정을 멈춘 것으로 보지 않는 데 쓴다.
        val updatedAt: LocalDateTime? = null,
    ) {
        val kindLabel
            get() = JobKind.label(kind)
    }

    /** GET /internal/admin/state 응답 전체. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    data class State(
        val today: LocalDate,
        val active: Job?,
        val jobs: List<Job>,
        val schedules: List<Schedule>,
    )

    class SchedulerException(
        message: String,
    ) : RuntimeException(message)

    private val client =
        RestClient
            .builder()
            .baseUrl(baseUrl.trimEnd('/'))
            .requestFactory(
                SimpleClientHttpRequestFactory().apply {
                    setConnectTimeout(3000)
                    setReadTimeout(10000)
                },
            ).defaultHeader("X-Admin-Token", token)
            .build()

    /** 토큰이 32자 이상인지. 스케줄러도 32자 미만 토큰은 받지 않는다. */
    val configured
        get() = token.length >= 32

    // 아래 함수들은 스케줄러 AdminInternalApi의 주소 하나씩에 대응한다. start·retry는 새 작업 ID를 돌려준다.
    fun state(): State =
        call {
            client
                .get()
                .uri("/internal/admin/state")
                .retrieve()
                .body(State::class.java)!!
        }

    fun start(
        kind: String,
        startDate: LocalDate,
        endDate: LocalDate,
        requestedBy: String,
    ): String =
        message(
            post(
                "/internal/admin/jobs",
                mapOf(
                    "kind" to kind,
                    "startDate" to startDate.toString(),
                    "endDate" to endDate.toString(),
                    "requestedBy" to requestedBy,
                ),
            ),
            "id",
        )

    fun cancel(id: String): String = message(post("/internal/admin/jobs/{id}/cancel", null, id), "message")

    fun retry(
        id: String,
        requestedBy: String,
    ): String = message(post("/internal/admin/jobs/{id}/retry", mapOf("requestedBy" to requestedBy), id), "id")

    fun saveSchedule(
        kind: String,
        enabled: Boolean,
        cron: String,
        lookbackDays: Int,
    ): String =
        message(
            post(
                "/internal/admin/schedules/{kind}",
                mapOf("enabled" to enabled, "cron" to cron, "lookbackDays" to lookbackDays),
                kind,
            ),
            "message",
        )

    private fun post(
        path: String,
        body: Any?,
        vararg vars: Any,
    ): Map<*, *> =
        call {
            val spec = client.post().uri(path, *vars).contentType(MediaType.APPLICATION_JSON)
            val entity =
                (if (body != null) spec.body(body) else spec)
                    .retrieve()
                    // 업무 오류(400·409: 기간 오류·진행 중 작업 등)는 스케줄러가 준 사유를 오류로 보여 준다.
                    // 성공 응답과 같은 message 키를 쓰므로 상태 코드로 구분해야 실패가 성공 알림으로 보이지 않는다.
                    // 403·404(토큰 불일치·관리 기능 꺼짐)는 예외로 넘겨 call{}에서 원인을 안내한다.
                    .onStatus({ it.value() == 400 || it.value() == 409 }) { _, _ -> }
                    .toEntity(Map::class.java)
            val response = entity.body ?: emptyMap<String, Any>()
            if (entity.statusCode.value() == 400 || entity.statusCode.value() == 409) {
                throw SchedulerException(response["message"]?.toString() ?: "스케줄러가 요청을 처리하지 못했습니다.")
            }
            response
        }

    /** 응답에서 key 값을 꺼낸다. 없으면 실패로 보고 message를 담아 던진다. */
    private fun message(
        response: Map<*, *>,
        key: String,
    ): String =
        response[key]?.toString()
            ?: throw SchedulerException(response["message"]?.toString() ?: "스케줄러가 요청을 처리하지 못했습니다.")

    /** 공통 실행 틀. 토큰 확인 후 block을 돌리고, HTTP 오류·연결 실패를 화면용 안내 문장으로 바꾼다. */
    private fun <T> call(block: () -> T): T {
        if (!configured) throw SchedulerException("스케줄러 연결 토큰(SCHEDULER_INTERNAL_TOKEN)이 설정되지 않았습니다.")
        return try {
            block()
        } catch (failure: RestClientResponseException) {
            log.warn("스케줄러 내부 API 오류: status={}", failure.statusCode.value())
            throw SchedulerException(
                when {
                    // 토큰 검사(AdminInternalApi)가 거절하면 사유 본문이 오고, 스케줄러 관리 기능이 꺼져 있으면 보안 설정이 본문 없이 막는다.
                    failure.statusCode.value() == 403 && failure.responseBodyAsString.contains("허용되지 않은 요청") -> {
                        "스케줄러 연결 토큰이 맞지 않습니다. 두 서비스의 SCHEDULER_INTERNAL_TOKEN이 같은지, 바꾼 뒤 컨테이너를 다시 만들었는지 확인하세요."
                    }

                    failure.statusCode.value() == 403 || failure.statusCode.value() == 404 -> {
                        "스케줄러 관리 기능이 꺼져 있습니다. 스케줄러의 SCHEDULER_ADMIN_ENABLED=true와 토큰을 설정한 뒤 스케줄러 컨테이너를 다시 만드세요."
                    }

                    else -> {
                        "스케줄러가 요청을 처리하지 못했습니다(${failure.statusCode.value()})."
                    }
                },
            )
        } catch (failure: RestClientException) {
            log.warn("스케줄러 내부 API 연결 실패: {}", failure.javaClass.simpleName)
            throw SchedulerException("스케줄러에 연결하지 못했습니다. 스케줄러가 실행 중인지 확인하세요.")
        }
    }

    companion object {
        private val log = LoggerFactory.getLogger(SchedulerClient::class.java)
    }
}

/** 스케줄러 JobKind와 같은 이름·표시 문구. 스케줄러 쪽에 종류를 추가하면 여기도 함께 맞춘다(없으면 이름 그대로 보인다). */
enum class JobKind(
    val label: String,
) {
    ALL("전체 수집"),
    ANNOUNCEMENTS("공고 · 주택형"),
    COMPETITION("경쟁률 · 가점 · 특별공급"),
    SCORES("APT 당첨 가점"),
    SCHEDULED_RESULTS("일정 맞춤 경쟁률 · 가점"),
    ;

    companion object {
        fun label(name: String) = entries.firstOrNull { it.name == name }?.label ?: name
    }
}
