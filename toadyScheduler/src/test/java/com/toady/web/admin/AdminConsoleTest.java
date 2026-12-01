package com.toady.web.admin;

import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.toady.web.apt.service.ApplyhomeCompetitionSyncService;
import com.toady.web.apt.service.ApplyhomeSyncService;
import java.time.Duration;
import java.time.LocalDate;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** 관리자 DDL을 H2에서 적용하고 내부 API·접근 제어·실행 이력을 검증한다. 실제 수집 서비스와 외부 API는 호출하지 않는다. */
@SpringBootTest(
        properties = {
            "applyhome.admin.enabled=true",
            "applyhome.admin.internal-token=" + AdminConsoleTest.TOKEN,
            "applyhome.scheduler.cron=-",
            "applyhome.competition.scheduler.cron=-",
            "applyhome.scheduled-results.cron=-",
            "applyhome.admin.busy-retry-seconds=1",
            "applyhome.admin.busy-wait-seconds=1",
            "data.retention.cron=-",
            "spring.datasource.url=jdbc:h2:mem:admin;MODE=MariaDB;DB_CLOSE_DELAY=-1",
            "spring.datasource.driver-class-name=org.h2.Driver",
            "spring.datasource.username=sa",
            "spring.datasource.password=",
            "spring.jpa.hibernate.ddl-auto=create-drop",
            "spring.sql.init.mode=always",
            "spring.sql.init.schema-locations=file:../database.sql"
        })
@AutoConfigureMockMvc
class AdminConsoleTest {
    static final String TOKEN = "test-internal-token-0123456789abcdef";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    AdminJobRepository repository;

    @Autowired
    AdminJobService jobs;

    @Autowired
    AdminScheduleManager schedules;

    @MockitoBean
    ApplyhomeSyncService announcements;

    @MockitoBean
    ApplyhomeCompetitionSyncService competition;

    @BeforeEach
    void clearHistoryAfterWorkersFinish() {
        await().atMost(Duration.ofSeconds(5)).until(() -> repository.active().isEmpty());
        jdbc.update("DELETE FROM TB_SCHEDULER_ADMIN_JOB");
    }

    @Test
    void runsPastScoreBackfillByMonthThroughTheInternalApi() throws Exception {
        when(competition.synchronizeScores(any(), any())).thenReturn(3L);
        mvc.perform(
                        post("/internal/admin/jobs")
                                .header(AdminInternalApi.HEADER, TOKEN)
                                .contentType("application/json")
                                .content(
                                        "{\"kind\":\"SCORES\",\"startDate\":\"2020-01-30\",\"endDate\":\"2020-02-02\",\"requestedBy\":\"operator\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").exists());
        await().atMost(Duration.ofSeconds(5))
                .until(() -> repository.recent().size() == 1
                        && !repository.recent().getFirst().isActive());
        AdminJob job = repository.recent().getFirst();
        assertEquals("SUCCEEDED", job.status());
        assertEquals(2, job.completedChunks());
        assertTrue(job.message().contains("6건"));
        // 최근 달부터 수집한다(오래된 달에서 멈춰도 최근 공고가 먼저 반영되게).
        var order = inOrder(competition);
        order.verify(competition).synchronizeScores(LocalDate.of(2020, 2, 1), LocalDate.of(2020, 2, 2));
        order.verify(competition).synchronizeScores(LocalDate.of(2020, 1, 30), LocalDate.of(2020, 1, 31));
        verifyNoInteractions(announcements);
        // 관리자 사이트가 읽는 상태 응답에 완료 이력이 담긴다.
        mvc.perform(get("/internal/admin/state").header(AdminInternalApi.HEADER, TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.jobs[0].status").value("SUCCEEDED"))
                .andExpect(content().string(containsString("6건")));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(
            value = JobKind.class,
            names = {"ALL", "ANNOUNCEMENTS", "COMPETITION"})
    void dispatchesEveryCollectionType(JobKind kind) {
        LocalDate start = LocalDate.of(2020, 1, 1), end = LocalDate.of(2020, 1, 2);
        String id = jobs.submit(kind, start, end, "operator", "MANUAL");
        await().atMost(Duration.ofSeconds(5))
                .until(() -> !repository.find(id).orElseThrow().isActive());
        assertEquals("SUCCEEDED", repository.find(id).orElseThrow().status());
        verify(announcements, times(kind == JobKind.ALL || kind == JobKind.ANNOUNCEMENTS ? 1 : 0))
                .synchronize(start, end);
        verify(competition, times(kind == JobKind.ALL || kind == JobKind.COMPETITION ? 1 : 0))
                .synchronize(start, end);
        verify(competition, never()).synchronizeScores(any(), any());
    }

    @Test
    void manualRunsLongerThanAYearAreSplitIntoMonthlyChunks() {
        // 수동 실행은 1년이 넘어도 받는다. 2020-02-07 ~ 2025-07-21이면 월 단위 66개 구간으로 나눠 최근 달부터 모두 수집한다.
        LocalDate start = LocalDate.of(2020, 2, 7), end = LocalDate.of(2025, 7, 21);
        var chunks = AdminJobService.chunks(JobKind.ANNOUNCEMENTS, start, end);
        assertEquals(66, chunks.size());
        assertEquals(new AdminJobService.DateRange(start, LocalDate.of(2020, 2, 29)), chunks.get(0));
        assertEquals(new AdminJobService.DateRange(LocalDate.of(2025, 7, 1), end), chunks.get(65));
        String id = jobs.submit(JobKind.ANNOUNCEMENTS, start, end, "operator", "MANUAL");
        await().atMost(Duration.ofSeconds(10))
                .until(() -> !repository.find(id).orElseThrow().isActive());
        AdminJob job = repository.find(id).orElseThrow();
        assertEquals("SUCCEEDED", job.status());
        assertEquals(66, job.completedChunks());
        verify(announcements, times(66)).synchronize(any(), any());
        // 2017-01-01 이전과 오늘 + 7일 이후는 여전히 거절한다.
        assertThrows(
                IllegalArgumentException.class,
                () -> jobs.submit(JobKind.ALL, LocalDate.of(2016, 12, 31), end, "operator", "MANUAL"));
        assertThrows(
                IllegalArgumentException.class,
                () -> jobs.submit(
                        JobKind.ALL, start, AdminJobService.latestDate().plusDays(1), "operator", "MANUAL"));
    }

    @Test
    void retryCoversChunksWithPartialFailures() {
        LocalDate start = LocalDate.of(2020, 1, 1), end = LocalDate.of(2025, 7, 31);
        java.util.function.BiFunction<Integer, String, AdminJob> job = (completed, message) -> new AdminJob(
                "j",
                JobKind.ALL,
                "MANUAL",
                start,
                end,
                "FAILED",
                67,
                completed,
                false,
                "operator",
                message,
                null,
                null,
                null);
        // 모두 끝냈고 2025-07 구간 공고만 일부 실패: 그 구간만 다시 받는다(5년 전체를 다시 돌지 않는다).
        assertEquals(
                new AdminJobService.DateRange(LocalDate.of(2025, 7, 1), end),
                AdminJobService.retryRange(job.apply(67, "일부 공고만 실패했습니다(나머지는 저장됨). 2025-07-01~2025-07-31: 공고 3건 실패")));
        // 실패 구간이 여러 개면 가장 이른 시작 ~ 가장 늦은 끝.
        assertEquals(
                new AdminJobService.DateRange(LocalDate.of(2023, 3, 1), end),
                AdminJobService.retryRange(
                        job.apply(67, "일부 공고만 실패했습니다(나머지는 저장됨). 2025-07-01~2025-07-31: a / 2023-03-01~2023-03-31: b")));
        // 2023-04에서 한도로 멈춤(최근 28구간 완료) + 앞서 2025-07 일부 실패: 남은 앞쪽 기간과 실패 구간을 함께 다시 받는다.
        assertEquals(
                new AdminJobService.DateRange(start, end),
                AdminJobService.retryRange(
                        job.apply(
                                28,
                                "청약홈 API가 요청을 거절해 중단했습니다(HTTP 429). 남은 기간: 2020-01-01 ~ 2023-03-31(39개 구간). 일부 실패: 2025-07-01~2025-07-31: 공고 1건")));
        // 일부 실패 없이 멈췄으면 예전처럼 남은 기간만.
        assertEquals(
                new AdminJobService.DateRange(start, LocalDate.of(2023, 3, 31)),
                AdminJobService.retryRange(
                        job.apply(28, "청약홈 API가 요청을 거절해 중단했습니다(HTTP 429). 남은 기간: 2020-01-01 ~ 2023-03-31(39개 구간).")));
        // 문구가 잘렸으면 더 이른 실패 구간이 있을 수 있어 작업 시작일부터.
        assertEquals(
                new AdminJobService.DateRange(start, end),
                AdminJobService.retryRange(
                        job.apply(67, "일부 공고만 실패했습니다(나머지는 저장됨). 2025-07-01~2025-07-31: a / 2025-06-01~…")));
    }

    @Test
    void theLongestSavedScheduleCanBeRerunManually() {
        // 자동 일정이 저장할 수 있는 가장 긴 조회 일수의 기간(오늘 - N일 ~ 오늘)을 '다시 실행'(수동)해도 거절하지 않는다.
        AdminScheduleManager.validate(JobKind.COMPETITION, "0 15 4 * * *", AdminJobService.SCHEDULE_MAX_DAYS);
        assertThrows(
                IllegalArgumentException.class,
                () -> AdminScheduleManager.validate(
                        JobKind.COMPETITION, "0 15 4 * * *", AdminJobService.SCHEDULE_MAX_DAYS + 1));
        LocalDate today = AdminJobService.today();
        LocalDate start = AdminScheduleManager.scheduleStart(today, AdminJobService.SCHEDULE_MAX_DAYS);
        String id = jobs.submit(JobKind.ANNOUNCEMENTS, start, today, "operator", "MANUAL");
        await().atMost(Duration.ofSeconds(5))
                .until(() -> !repository.find(id).orElseThrow().isActive());
        assertEquals("SUCCEEDED", repository.find(id).orElseThrow().status());
    }

    @Test
    void recordsFailureAndAllowsALaterJob() {
        doThrow(new IllegalStateException("upstream unavailable"))
                .when(announcements)
                .synchronize(any(), any());
        String id = jobs.submit(
                JobKind.ANNOUNCEMENTS, LocalDate.of(2020, 1, 1), LocalDate.of(2020, 1, 2), "operator", "MANUAL");
        await().atMost(Duration.ofSeconds(5))
                .until(() -> !repository.find(id).orElseThrow().isActive());
        assertEquals("FAILED", repository.find(id).orElseThrow().status());
        assertTrue(repository.active().isEmpty());
    }

    @Test
    void aFailureLimitStopShowsTheFailedAnnouncementKeys() {
        doThrow(new com.toady.web.apt.service.ApplyhomeFailureLimitException(
                        "공고·주택형 수집",
                        20,
                        java.util.stream.IntStream.rangeClosed(1, 20)
                                .mapToObj(i -> "APT:H" + i + "/1")
                                .toList(),
                        new IllegalStateException("db down")))
                .when(announcements)
                .synchronize(any(), any());
        String id = jobs.submit(
                JobKind.ANNOUNCEMENTS, LocalDate.of(2020, 3, 1), LocalDate.of(2020, 3, 2), "operator", "MANUAL");
        await().atMost(Duration.ofSeconds(5))
                .until(() -> !repository.find(id).orElseThrow().isActive());
        String message = repository.find(id).orElseThrow().message();
        assertTrue(message.contains("APT:H1/1, APT:H2/1, APT:H3/1, APT:H4/1, APT:H5/1 외 15건"), message);
        assertFalse(message.contains("db down"), "원인 문구는 화면에 내보내지 않는다");
    }

    @Test
    void refusesParallelJobsAndCancelsAfterCurrentChunk() throws Exception {
        // 첫 구간을 의도적으로 멈춰 중복 접수 차단과 구간 종료 후 중지 처리를 검증한다.
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        when(competition.synchronizeScores(any(), any())).thenAnswer(invocation -> {
            entered.countDown();
            assertTrue(release.await(5, TimeUnit.SECONDS));
            return 1L;
        });
        String id =
                jobs.submit(JobKind.SCORES, LocalDate.of(2020, 1, 1), LocalDate.of(2020, 2, 1), "operator", "MANUAL");
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            assertThrows(
                    IllegalStateException.class,
                    () -> jobs.submit(
                            JobKind.ALL, LocalDate.of(2020, 1, 1), LocalDate.of(2020, 1, 2), "operator", "MANUAL"));
            assertTrue(repository.cancel(id));
        } finally {
            release.countDown();
        }
        await().atMost(Duration.ofSeconds(5))
                .until(() -> !repository.find(id).orElseThrow().isActive());
        var cancelled = repository.find(id).orElseThrow();
        assertEquals("CANCELLED", cancelled.status());
        verify(competition, times(1)).synchronizeScores(any(), any());
        // 최근 구간(2월)만 끝났으므로 남은 1월 구간을 문구에 적고, '다시 실행'은 남은 기간만 접수한다.
        assertTrue(cancelled.message().contains("남은 기간: 2020-01-01 ~ 2020-01-31(1개 구간)"), cancelled.message());
        mvc.perform(post("/internal/admin/jobs/" + id + "/retry")
                        .header(AdminInternalApi.HEADER, TOKEN)
                        .contentType("application/json")
                        .content("{\"requestedBy\":\"operator\"}"))
                .andExpect(status().isOk());
        await().atMost(Duration.ofSeconds(5)).until(() -> repository.active().isEmpty());
        var retried = repository.recent().stream()
                .filter(job -> !job.id().equals(id))
                .findFirst()
                .orElseThrow();
        assertEquals(LocalDate.of(2020, 1, 1), retried.startDate());
        assertEquals(LocalDate.of(2020, 1, 31), retried.endDate());
        verify(competition).synchronizeScores(LocalDate.of(2020, 1, 1), LocalDate.of(2020, 1, 31));
    }

    @Test
    void persistsScheduleSettingsAndRejectsExcessivelyFrequentCron() throws Exception {
        mvc.perform(post("/internal/admin/schedules/SCORES")
                        .header(AdminInternalApi.HEADER, TOKEN)
                        .contentType("application/json")
                        .content("{\"enabled\":false,\"cron\":\"0 30 6 * * *\",\"lookbackDays\":365}"))
                .andExpect(status().isOk());
        var score = schedules.list().stream()
                .filter(s -> s.kind() == JobKind.SCORES)
                .findFirst()
                .orElseThrow();
        assertFalse(score.enabled());
        assertEquals("0 30 6 * * *", score.cronExpression());
        assertEquals(365, score.lookbackDays());
        mvc.perform(post("/internal/admin/schedules/SCORES")
                        .header(AdminInternalApi.HEADER, TOKEN)
                        .contentType("application/json")
                        .content("{\"enabled\":true,\"cron\":\"* * * * * *\",\"lookbackDays\":365}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").exists());
        assertFalse(schedules.list().stream()
                .filter(s -> s.kind() == JobKind.SCORES)
                .findFirst()
                .orElseThrow()
                .enabled());
    }

    @Test
    void scheduledResultsLookbackIsLimitedOnSave() throws Exception {
        // 일정 맞춤 수집은 실행 시 31일을 넘는 기간을 거절하므로 저장 단계에서 막는다.
        mvc.perform(post("/internal/admin/schedules/SCHEDULED_RESULTS")
                        .header(AdminInternalApi.HEADER, TOKEN)
                        .contentType("application/json")
                        .content("{\"enabled\":false,\"cron\":\"0 0 * * * *\",\"lookbackDays\":32}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("31일")));
        mvc.perform(post("/internal/admin/schedules/SCHEDULED_RESULTS")
                        .header(AdminInternalApi.HEADER, TOKEN)
                        .contentType("application/json")
                        .content("{\"enabled\":false,\"cron\":\"0 0 * * * *\",\"lookbackDays\":31}"))
                .andExpect(status().isOk());
        assertEquals(
                31,
                schedules.list().stream()
                        .filter(s -> s.kind() == JobKind.SCHEDULED_RESULTS)
                        .findFirst()
                        .orElseThrow()
                        .lookbackDays());
        // 다른 종류는 기존처럼 366일까지 허용한다.
        AdminScheduleManager.validate(JobKind.COMPETITION, "0 15 4 * * *", 366);
        assertThrows(
                IllegalArgumentException.class,
                () -> AdminScheduleManager.validate(JobKind.SCHEDULED_RESULTS, "0 15 4 * * *", 32));
    }

    @Test
    void aRejectedScheduledRunIsRecordedAsAFailedJob() {
        // 이전 버전에서 저장된 긴 재조회 일수처럼 실행 단계에서 거절되면, 로그만이 아니라 실행 내역에 실패로 남긴다.
        schedules.trigger(
                new AdminSchedule(JobKind.SCHEDULED_RESULTS, true, "0 0 * * * *", 40, AdminJobService.now(), null),
                false);
        var recorded = repository.recent().stream()
                .filter(job -> job.kind() == JobKind.SCHEDULED_RESULTS)
                .toList();
        assertEquals(1, recorded.size());
        assertEquals("FAILED", recorded.getFirst().status());
        assertEquals("SCHEDULE", recorded.getFirst().source());
        assertFalse(recorded.getFirst().isActive());
        assertTrue(
                recorded.getFirst().message().contains("31일"),
                recorded.getFirst().message());
        assertTrue(repository.active().isEmpty(), "거절된 실행은 활성 슬롯을 잡지 않는다");
        verifyNoInteractions(competition);
    }

    @Test
    void recoversStaleHistoryAndPreventsDuplicateScheduleTriggers() {
        var old = AdminJobService.now().minusMinutes(11);
        repository.insert(
                "old", JobKind.SCORES, "SCHEDULE", LocalDate.of(2020, 1, 1), LocalDate.of(2020, 1, 2), 1, "auto", old);
        repository.recoverStale(AdminJobService.now().minusMinutes(10), AdminJobService.now());
        assertEquals("INTERRUPTED", repository.find("old").orElseThrow().status());
        // 활성 슬롯이 반환된 뒤에도 같은 분의 자동 실행 키는 재사용할 수 없어야 한다.
        assertThrows(
                org.springframework.dao.DuplicateKeyException.class,
                () -> repository.insert(
                        "repeat",
                        JobKind.SCORES,
                        "SCHEDULE",
                        LocalDate.of(2020, 1, 1),
                        LocalDate.of(2020, 1, 2),
                        1,
                        "auto",
                        old));
    }

    @Test
    void marksLeftoverActiveJobsFromAPreviousProcessAsInterruptedOnStartup() {
        // 생존 신호가 방금 갱신된 작업은 아직 살아 있는 다른 프로세스의 것일 수 있으므로 건드리지 않는다.
        repository.insert(
                "alive",
                JobKind.ANNOUNCEMENTS,
                "MANUAL",
                LocalDate.of(2020, 1, 1),
                LocalDate.of(2020, 1, 2),
                1,
                "auto",
                AdminJobService.now()
                        .minus(AdminJobService.LEFTOVER_STALE_AFTER)
                        .plusSeconds(20));
        assertEquals(0, jobs.interruptLeftovers());
        assertTrue(repository.find("alive").orElseThrow().isActive());
        repository.finish("alive", "CANCELLED", "test", AdminJobService.now());
        assertTrue(
                AdminScheduleManager.LEFTOVER_RECHECK_DELAY.compareTo(AdminJobService.LEFTOVER_STALE_AFTER) > 0,
                "시작 직후 재정리는 정리 기준 시간이 지난 뒤에 실행되어야 한다");
        // 생존 신호가 주기의 2.5배 넘게 끊겼다면(10분 미만이어도) 이전 프로세스의 작업으로 보고 정리한다.
        repository.insert(
                "leftover",
                JobKind.ANNOUNCEMENTS,
                "MANUAL",
                LocalDate.of(2020, 1, 1),
                LocalDate.of(2020, 1, 2),
                1,
                "auto",
                AdminJobService.now()
                        .minus(AdminJobService.LEFTOVER_STALE_AFTER)
                        .minusSeconds(5));
        assertEquals(1, jobs.interruptLeftovers());
        assertEquals("INTERRUPTED", repository.find("leftover").orElseThrow().status());
        assertTrue(repository.active().isEmpty());
        String id = jobs.submit(
                JobKind.ANNOUNCEMENTS, LocalDate.of(2020, 1, 1), LocalDate.of(2020, 1, 2), "operator", "MANUAL");
        await().atMost(Duration.ofSeconds(5))
                .until(() -> !repository.find(id).orElseThrow().isActive());
    }

    @Test
    void retriesOnlyTheBusyCompetitionStepOfAnAllJob() {
        LocalDate start = LocalDate.of(2020, 1, 1), end = LocalDate.of(2020, 1, 2);
        doThrow(new com.toady.web.apt.service.ApplyhomeSyncBusyException())
                .doNothing()
                .when(competition)
                .synchronize(start, end);
        String id = jobs.submit(JobKind.ALL, start, end, "operator", "MANUAL");
        await().atMost(Duration.ofSeconds(10))
                .until(() -> !repository.find(id).orElseThrow().isActive());
        assertEquals("SUCCEEDED", repository.find(id).orElseThrow().status());
        // 공고 단계는 이미 끝났으므로 경쟁률 잠금 대기 후 재시도에서 다시 실행하지 않는다.
        verify(announcements, times(1)).synchronize(start, end);
        verify(competition, times(2)).synchronize(start, end);
    }

    @Test
    void keepsAPartialAnnouncementFailureAcrossABusyCompetitionRetry() {
        LocalDate start = LocalDate.of(2019, 3, 1), end = LocalDate.of(2019, 3, 2);
        doThrow(new com.toady.web.apt.service.ApplyhomeSyncService.PartialFailureException(
                        "주택형 수집 중 1건 실패(나머지는 저장됨): A/1"))
                .when(announcements)
                .synchronize(start, end);
        doThrow(new com.toady.web.apt.service.ApplyhomeSyncBusyException())
                .doNothing()
                .when(competition)
                .synchronize(start, end);
        String id = jobs.submit(JobKind.ALL, start, end, "operator", "MANUAL");
        await().atMost(Duration.ofSeconds(10))
                .until(() -> !repository.find(id).orElseThrow().isActive());
        var job = repository.find(id).orElseThrow();
        // 경쟁률을 잠금 대기 후 다시 돌려도 앞 단계의 일부 실패를 성공으로 덮지 않는다.
        assertEquals("FAILED", job.status());
        assertTrue(job.message().contains("일부 공고만 실패") && job.message().contains("A/1"), job.message());
        verify(competition, times(2)).synchronize(start, end);
    }

    @Test
    void aPartialFailureInAnOldMonthDoesNotSkipLaterMonths() {
        LocalDate start = LocalDate.of(2018, 1, 20), end = LocalDate.of(2018, 2, 3);
        doThrow(new com.toady.web.apt.service.ApplyhomePartialFailureException("경쟁률 수집 중 1건 실패(나머지는 저장됨): B/2"))
                .when(competition)
                .synchronize(LocalDate.of(2018, 1, 20), LocalDate.of(2018, 1, 31));
        String id = jobs.submit(JobKind.COMPETITION, start, end, "operator", "MANUAL");
        await().atMost(Duration.ofSeconds(10))
                .until(() -> !repository.find(id).orElseThrow().isActive());
        // 1월 구간이 일부 실패해도 2월 구간을 수집하고, 끝에서 실패를 알린다.
        verify(competition).synchronize(LocalDate.of(2018, 2, 1), LocalDate.of(2018, 2, 3));
        assertEquals("FAILED", repository.find(id).orElseThrow().status());
        assertTrue(repository.find(id).orElseThrow().message().contains("2018-01-20~2018-01-31"));
    }

    @Test
    void internalApiRequiresTheSharedTokenAndControlsJobs() throws Exception {
        String token = TOKEN;
        // 토큰이 없거나 틀리면 거절한다(세션 로그인과 무관, CSRF 대상 아님).
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/internal/admin/state"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status()
                        .isForbidden());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/internal/admin/state")
                        .header("X-Admin-Token", "wrong"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status()
                        .isForbidden());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/internal/admin/state")
                        .header("X-Admin-Token", token))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status()
                        .isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.schedules")
                        .isArray());
        // 잘못된 기간은 사유와 함께 400
        mvc.perform(
                        org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/internal/admin/jobs")
                                .header("X-Admin-Token", token)
                                .contentType("application/json")
                                .content(
                                        "{\"kind\":\"SCORES\",\"startDate\":\"2016-01-01\",\"endDate\":\"2016-01-02\",\"requestedBy\":\"운영자\"}"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status()
                        .isBadRequest())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.message")
                        .exists());
        // 정상 요청은 작업을 접수하고 요청자를 이력에 남긴다.
        String body = mvc.perform(
                        org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/internal/admin/jobs")
                                .header("X-Admin-Token", token)
                                .contentType("application/json")
                                .content(
                                        "{\"kind\":\"SCORES\",\"startDate\":\"2018-05-01\",\"endDate\":\"2018-05-02\",\"requestedBy\":\"운영자\"}"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status()
                        .isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        String id = body.replaceAll(".*\"id\":\"([^\"]+)\".*", "$1");
        await().atMost(Duration.ofSeconds(10))
                .until(() -> !repository.find(id).orElseThrow().isActive());
        assertEquals("운영자", repository.find(id).orElseThrow().requestedBy());
        // 자동 일정 저장도 같은 검증(재조회 일수 상한)을 거친다.
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(
                                "/internal/admin/schedules/SCORES")
                        .header("X-Admin-Token", token)
                        .contentType("application/json")
                        .content("{\"enabled\":false,\"cron\":\"0 15 3 * * *\",\"lookbackDays\":3000}"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status()
                        .isBadRequest());
    }

    @Test
    void retriesABusyScheduledRunOnce() throws Exception {
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        when(competition.synchronizeScores(any(), any())).thenAnswer(invocation -> {
            entered.countDown();
            assertTrue(release.await(5, TimeUnit.SECONDS));
            return 1L;
        });
        String manual =
                jobs.submit(JobKind.SCORES, LocalDate.of(2020, 1, 1), LocalDate.of(2020, 1, 2), "operator", "MANUAL");
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            schedules.trigger(
                    new AdminSchedule(JobKind.COMPETITION, true, "0 15 4 * * *", 1, AdminJobService.now(), null),
                    false);
            assertTrue(
                    repository.recent().stream().noneMatch(job -> "SCHEDULE".equals(job.source())), "바쁜 동안에는 접수하지 않는다");
        } finally {
            release.countDown();
        }
        await().atMost(Duration.ofSeconds(5))
                .until(() -> !repository.find(manual).orElseThrow().isActive());
        // 설정한 대기(1초) 뒤 한 번 더 시도해 자동 실행이 접수되어야 한다.
        await().atMost(Duration.ofSeconds(10)).until(() -> repository.recent().stream()
                .anyMatch(job ->
                        "SCHEDULE".equals(job.source()) && job.kind() == JobKind.COMPETITION && !job.isActive()));
    }

    @Test
    void deletesExpiredLogsInBatchesAndKeepsAreaBaselines() {
        jdbc.update("DELETE FROM TB_PAGE_VIEW");
        jdbc.update("DELETE FROM TB_PUSH_AREA_SEEN");
        jdbc.update("DELETE FROM TB_USAGE_EVENT");
        jdbc.update("DELETE FROM TB_REMINDER_DELIVERY");
        java.time.LocalDateTime now = java.time.LocalDateTime.of(2026, 11, 12, 4, 40);
        LocalDate today = now.toLocalDate();
        for (int i = 0; i < 5; i++) pageView(i, i, i, today.minusDays(91 + i), null);
        pageView(9, 9, 9, today.minusDays(90), null);
        action(1, 1, "detail_view", "apt/A/1", today.minusDays(181));
        action(2, 1, "detail_view", "apt/A/1", today.minusDays(179));
        jdbc.update(
                "INSERT INTO TB_REMINDER_DELIVERY (USER_SEQ,SEND_DATE,STATUS,UPDATED_AT) VALUES (1,?,'SENT',?),(1,?,'SENT',?)",
                today.minusDays(91),
                now,
                today.minusDays(1),
                now);
        jdbc.update(
                "INSERT INTO TB_PUSH_AREA_SEEN (AREA_SLUG,ANNOUNCEMENT_ID,FIRST_SEEN_DT) VALUES ('a','*',?),('a','apt/B/1',?),('a','apt/C/1',?),('a','apt/D/1',?)",
                com.toady.web.retention.DataRetentionJob.PUSH_AREA_BASELINE,
                com.toady.web.retention.DataRetentionJob.PUSH_AREA_BASELINE,
                now.minusDays(400),
                now.minusDays(10));
        // 1년 넘게 열려 있지만 최근에도 보인 장기 공고는 마지막 확인 기준이라 남는다(database.sql 15번 LAST_SEEN_DT).
        jdbc.update(
                "INSERT INTO TB_PUSH_AREA_SEEN (AREA_SLUG,ANNOUNCEMENT_ID,FIRST_SEEN_DT,LAST_SEEN_DT) VALUES ('a','apt/E/1',?,?)",
                now.minusDays(500),
                now.minusDays(5));
        // 쪽지 180일: 오래된 쪽지와 마지막 쪽지가 오래된 대화방, 쪽지 없이 남은 빈 대화방(하루 경과)만 지운다(database.sql 25번).
        jdbc.update("DELETE FROM TB_DM_MESSAGE");
        jdbc.update("DELETE FROM TB_DM_THREAD");
        jdbc.update(
                "INSERT INTO TB_DM_THREAD (THREAD_SEQ,USER_LOW,USER_HIGH,STARTED_BY,LAST_MESSAGE_SEQ,LAST_MESSAGE_DT,REG_DT) VALUES (1,1,2,1,1,?,?),(2,1,3,1,3,?,?),(3,2,3,2,0,NULL,?)",
                now.minusDays(200),
                now.minusDays(200),
                now.minusDays(10),
                now.minusDays(200),
                now.minusDays(2));
        jdbc.update(
                "INSERT INTO TB_DM_MESSAGE (MESSAGE_SEQ,THREAD_SEQ,SENDER_SEQ,CONTENT,REG_DT) VALUES (1,1,1,'오래된 쪽지',?),(2,2,1,'오래된 쪽지',?),(3,2,3,'최근 쪽지',?)",
                now.minusDays(200),
                now.minusDays(181),
                now.minusDays(10));
        // 오래된 쪽지 중 처리 대기 신고가 걸린 것(4)은 남기고, 처리 후 1년 지난 신고만 지운다.
        jdbc.update("DELETE FROM TB_USER_REPORT");
        jdbc.update(
                "INSERT INTO TB_DM_MESSAGE (MESSAGE_SEQ,THREAD_SEQ,SENDER_SEQ,CONTENT,REG_DT) VALUES (4,1,2,'신고된 쪽지',?)",
                now.minusDays(200));
        jdbc.update(
                "INSERT INTO TB_USER_REPORT (REPORTER_SEQ,TARGET_USER_SEQ,TARGET_TYPE,TARGET_SEQ,REASON,STATUS,REG_DT) VALUES (1,2,'MESSAGE',4,'TRADE','OPEN',?)",
                now.minusDays(190));
        jdbc.update(
                "INSERT INTO TB_USER_REPORT (REPORTER_SEQ,TARGET_USER_SEQ,TARGET_TYPE,TARGET_SEQ,REASON,STATUS,HANDLED_DT,REG_DT) VALUES (1,2,'USER',2,'SPAM','DONE',?,?),(1,3,'USER',3,'SPAM','DONE',?,?)",
                now.minusDays(400),
                now.minusDays(401),
                now.minusDays(30),
                now.minusDays(31));
        // 끝난 일정 맞춤 수집 이력은 90일 지나면 지운다. 다른 종류의 이력과 최근 이력은 남긴다.
        jdbc.update("DELETE FROM TB_SCHEDULER_ADMIN_JOB");
        for (Object[] row : new Object[][] {
            {"old-scheduled", "SCHEDULED_RESULTS", now.minusDays(100)},
            {"new-scheduled", "SCHEDULED_RESULTS", now.minusDays(10)},
            {"old-competition", "COMPETITION", now.minusDays(100)}
        }) {
            jdbc.update(
                    "INSERT INTO TB_SCHEDULER_ADMIN_JOB (JOB_ID,JOB_KIND,JOB_SOURCE,START_DATE,END_DATE,STATUS,TOTAL_CHUNKS,COMPLETED_CHUNKS,CANCEL_REQUESTED,REQUESTED_BY,MESSAGE,CREATED_AT,HEARTBEAT_AT)"
                            + " VALUES (?,?,'SCHEDULE',?,?,'SUCCEEDED',1,1,FALSE,'자동 스케줄','완료',?,?)",
                    row[0],
                    row[1],
                    java.sql.Date.valueOf(now.toLocalDate()),
                    java.sql.Date.valueOf(now.toLocalDate()),
                    row[2],
                    row[2]);
        }
        var job = new com.toady.web.retention.DataRetentionJob(jdbc);
        var result = job.run(now);
        // 회원 방문 일자·결과 즉시 알림 기록(29번)은 이 테스트 DB에 데이터가 없어 0건(테이블이 없으면 -1).
        var expected = new java.util.HashMap<>(java.util.Map.of(
                "TB_PAGE_VIEW",
                5L,
                "TB_USAGE_EVENT",
                1L,
                "TB_REMINDER_DELIVERY",
                1L,
                "TB_PUSH_AREA_SEEN",
                1L,
                "TB_DM_MESSAGE",
                2L,
                "TB_DM_THREAD",
                1L,
                "TB_USER_REPORT",
                1L,
                "TB_ADMIN_AUDIT",
                0L,
                "TB_SEARCH_STAT",
                0L,
                "TB_SCHEDULER_ADMIN_JOB",
                1L));
        expected.put("TB_MEMBER_VISIT_DAY", 0L);
        expected.put("TB_PUSH_RESULT_SENT", 0L);
        assertEquals(expected, result);
        assertEquals(
                java.util.List.of("new-scheduled", "old-competition"),
                jdbc.queryForList("SELECT JOB_ID FROM TB_SCHEDULER_ADMIN_JOB ORDER BY JOB_ID", String.class));
        assertEquals(
                java.util.List.of(3L, 4L),
                jdbc.queryForList("SELECT MESSAGE_SEQ FROM TB_DM_MESSAGE ORDER BY MESSAGE_SEQ", Long.class));
        // 신고된 쪽지(4번)가 남은 1번 대화방은 증거 맥락으로 함께 남긴다. 빈 3번 대화방만 지운다.
        assertEquals(
                java.util.List.of(1L, 2L),
                jdbc.queryForList("SELECT THREAD_SEQ FROM TB_DM_THREAD ORDER BY THREAD_SEQ", Long.class));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM TB_PAGE_VIEW", Integer.class));
        // 생활권 기록 시작 표시('*')와 마지막 확인 시각이 아직 없는 기준 시각 행(B)은 남기고, 1년 넘게 보이지 않은 공고(C)만 지운다.
        assertEquals(
                java.util.List.of("*", "apt/B/1", "apt/D/1", "apt/E/1"),
                jdbc.queryForList(
                        "SELECT ANNOUNCEMENT_ID FROM TB_PUSH_AREA_SEEN ORDER BY ANNOUNCEMENT_ID", String.class));
    }

    @Test
    void clampsAutomaticHistoryToTheSupportedDateRange() {
        assertEquals(LocalDate.of(2017, 1, 1), AdminScheduleManager.scheduleStart(LocalDate.of(2026, 11, 12), 3660));
        assertEquals(LocalDate.of(2026, 11, 11), AdminScheduleManager.scheduleStart(LocalDate.of(2026, 11, 12), 1));
    }

    @Test
    void readinessIsPublicAfterAdminInitialization() throws Exception {
        mvc.perform(get("/internal/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void oldAdminScreensAreGoneAndOtherPathsAreDenied() throws Exception {
        // 화면은 관리자 사이트(toadyAdmin)로 옮겼다. 스케줄러는 로그인·화면 없이 내부 API만 연다.
        for (String path :
                java.util.List.of("/", "/admin", "/admin/", "/admin/login", "/admin/metrics", "/admin/style.css")) {
            mvc.perform(get(path)).andExpect(status().isForbidden());
        }
        mvc.perform(post("/admin/login").param("username", "operator").param("password", "local-test-password"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/admin/jobs")
                        .param("kind", "SCORES")
                        .param("startDate", "2020-01-01")
                        .param("endDate", "2020-01-02"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(competition);
        // 토큰을 맞게 보내도 내부 API 밖의 경로는 열리지 않으며, 내부 API는 세션 쿠키를 만들지 않는다.
        mvc.perform(get("/admin").header(AdminInternalApi.HEADER, TOKEN)).andExpect(status().isForbidden());
        var state = mvc.perform(get("/internal/admin/state").header(AdminInternalApi.HEADER, TOKEN))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andReturn();
        assertNull(state.getRequest().getSession(false));
    }

    private void pageView(int event, int visitor, int session, LocalDate date, String referrer) {
        jdbc.update(
                "INSERT INTO TB_PAGE_VIEW (EVENT_ID,VISITOR_ID,SESSION_ID,PAGE_PATH,VISIT_DATE,REG_DT,REFERRER_HOST) VALUES (?,?,?,?,?,?,?)",
                "%036d".formatted(event),
                "%036d".formatted(1000 + visitor),
                "%036d".formatted(2000 + session),
                "/",
                date,
                date.atStartOfDay(),
                referrer);
    }

    private void action(int event, int visitor, String action, String subject, LocalDate date) {
        jdbc.update(
                "INSERT INTO TB_USAGE_EVENT (EVENT_ID,VISITOR_ID,ACTION_NAME,SUBJECT_ID,VISIT_DATE,REG_DT) VALUES (?,?,?,?,?,?)",
                "%036d".formatted(500 + event),
                "%036d".formatted(1000 + visitor),
                action,
                subject,
                date,
                date.atStartOfDay());
    }
}
