package com.toady.web.retention;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * API가 쌓는 익명 로그·발송 이력·쪽지 중 보관 기간이 지난 행을 매일 나눠 지운다.
 * 한 번에 지우는 행 수를 제한해 긴 잠금과 대용량 undo 로그를 피한다(MariaDB·H2 모두 DELETE ... LIMIT 지원).
 * 테이블이 아직 없거나 스케줄러 계정에 DELETE 권한이 없으면 경고만 남기고 다음 테이블을 정리한다.
 * TB_MAIL_ATTEMPT는 API가 발송량 확인 시 직접 정리하므로 대상에서 제외한다.
 * 관리 기능(applyhome.admin.enabled)과 상관없이 항상 등록된다.
 */
// @Component: 빈으로 등록해 아래 @Scheduled 메서드가 타이머에 걸리게 한다.
@Component
public class DataRetentionJob {
    private static final Logger log = LoggerFactory.getLogger(DataRetentionJob.class);
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    static final int BATCH_SIZE = 10_000;
    // 한 테이블을 한 번 실행에서 최대 100만 행까지만 지운다. 남은 행은 다음 날 이어서 정리한다.
    static final int MAX_BATCHES = 100;
    // API의 생활권 새 공고 판정(PushDigest.BASELINE)이 최초 기록에 쓰는 기준 시각. 이 행은 지우지 않는다.
    public static final LocalDateTime PUSH_AREA_BASELINE = LocalDateTime.of(2000, 1, 1, 0, 0);

    /** 정리 대상 하나. where의 ?에는 params가 순서대로 들어간다. */
    record Target(String table, String where, List<Object> params) {}

    private final JdbcTemplate jdbc;
    private final int batchSize;

    // 생성자가 두 개라 스프링이 쓸 쪽을 @Autowired로 지정한다. batchSize를 받는 생성자는 테스트용이다.
    @Autowired
    public DataRetentionJob(JdbcTemplate jdbc) {
        this(jdbc, BATCH_SIZE);
    }

    DataRetentionJob(JdbcTemplate jdbc, int batchSize) {
        this.jdbc = jdbc;
        this.batchSize = batchSize;
    }

    /** 기본 04:40(한국시간). 수집(03:15·04:15)과 겹치지 않는 시각이며 DATA_RETENTION_CRON=- 이면 끈다. */
    // @Scheduled(cron): 설정 cron에 맞춰 호출된다. 값이 "-"이면 스프링이 이 일정을 등록하지 않는다.
    @Scheduled(cron = "${data.retention.cron:0 40 4 * * *}", zone = "Asia/Seoul")
    public void runDaily() {
        run(LocalDateTime.now(SEOUL));
    }

    /** 테이블별 정리 조건과 보관 기간. 기간을 바꿀 때는 개인정보처리방침의 보관 기간도 함께 맞춘다. */
    static List<Target> targets(LocalDateTime now) {
        LocalDate today = now.toLocalDate();
        return List.of(
                // 지표 화면은 최근 9주만 읽는다. 90일이 지나면 방문 로그를 지운다.
                new Target("TB_PAGE_VIEW", "VISIT_DATE < ?", List.of(Date.valueOf(today.minusDays(90)))),
                new Target("TB_USAGE_EVENT", "VISIT_DATE < ?", List.of(Date.valueOf(today.minusDays(180)))),
                // 일정 알림 중복 방지는 당일 기준이라 오래된 발송 이력은 필요 없다.
                new Target("TB_REMINDER_DELIVERY", "SEND_DATE < ?", List.of(Date.valueOf(today.minusDays(90)))),
                // 생활권 새 공고 판정: 1년 넘게 보이지 않은(마지막 확인 기준) 공고만 지운다. 아직 접수 중인 장기 공고를 지웠다가
                // '새 공고'로 다시 알리는 일을 막는다. 생활권별 기록 시작 표시('*')는 남긴다. LAST_SEEN_DT는 database.sql 15번이며,
                // 없으면 이 테이블만 건너뛴다(경고 로그).
                // LAST_SEEN_DT가 아직 없는 행(컬럼 추가 직후)은 기준 시각(2000-01-01) 행을 지우지 않는다. 기준 시각 행은 생활권 기록을
                // 시작할 때 이미 접수 중이던 공고라, 지우면 다음 묶음 알림에서 '새 공고'로 대량 발송된다.
                new Target(
                        "TB_PUSH_AREA_SEEN",
                        "ANNOUNCEMENT_ID <> '*' AND ((LAST_SEEN_DT IS NOT NULL AND LAST_SEEN_DT < ?)"
                                + " OR (LAST_SEEN_DT IS NULL AND FIRST_SEEN_DT > ? AND FIRST_SEEN_DT < ?))",
                        List.of(
                                Timestamp.valueOf(now.minusDays(365)),
                                Timestamp.valueOf(PUSH_AREA_BASELINE),
                                Timestamp.valueOf(now.minusDays(365)))),
                // 쪽지는 180일 보관한다(개인정보처리방침). 마지막 쪽지가 180일 지난 대화방도 함께 지운다.
                // 쪽지를 저장하지 못하고 남은 빈 대화방(LAST_MESSAGE_DT 없음)은 하루 뒤에 지운다. 테이블은 database.sql 25번.
                // 처리를 기다리는 신고가 걸린 쪽지는 운영자가 확인할 때까지 남긴다(증거 보존).
                new Target(
                        "TB_DM_MESSAGE",
                        "REG_DT < ? AND NOT EXISTS (SELECT 1 FROM TB_USER_REPORT R WHERE R.TARGET_TYPE='MESSAGE'"
                                + " AND R.TARGET_SEQ=TB_DM_MESSAGE.MESSAGE_SEQ AND R.STATUS='OPEN')",
                        List.of(Timestamp.valueOf(now.minusDays(180)))),
                // 신고 때문에 남겨 둔 쪽지가 있는 대화방은 함께 남긴다(대화 상대·시작 시각이 증거 맥락이다).
                new Target(
                        "TB_DM_THREAD",
                        "((LAST_MESSAGE_DT IS NOT NULL AND LAST_MESSAGE_DT < ?) OR (LAST_MESSAGE_DT IS NULL AND REG_DT < ?))"
                                + " AND NOT EXISTS (SELECT 1 FROM TB_DM_MESSAGE M WHERE M.THREAD_SEQ=TB_DM_THREAD.THREAD_SEQ)",
                        List.of(Timestamp.valueOf(now.minusDays(180)), Timestamp.valueOf(now.minusDays(1)))),
                // 처리가 끝난 신고는 1년 보관한다(대기 중인 신고는 지우지 않는다).
                new Target(
                        "TB_USER_REPORT",
                        "STATUS <> 'OPEN' AND HANDLED_DT < ?",
                        List.of(Timestamp.valueOf(now.minusDays(365)))),
                // 관리자 작업 기록·검색어 통계는 1년 보관한다(database.sql 26·27번, 개인정보처리방침 2번).
                new Target("TB_ADMIN_AUDIT", "REG_DT < ?", List.of(Timestamp.valueOf(now.minusDays(365)))),
                new Target(
                        "TB_SEARCH_STAT",
                        "STAT_DATE < ?",
                        List.of(java.sql.Date.valueOf(now.toLocalDate().minusDays(365)))),
                // 결과 즉시 알림 발송 기록은 같은 결과를 두 번 보내지 않는 데만 쓴다. 결과 알림 대상(접수 마감 30일 안)보다 넉넉히 60일 둔다.
                new Target("TB_PUSH_RESULT_SENT", "SENT_DT < ?", List.of(Timestamp.valueOf(now.minusDays(60)))),
                // 회원 방문 일자는 30일 재방문 통계용이라 400일만 둔다(database.sql 29번, 개인정보처리방침 2번).
                new Target("TB_MEMBER_VISIT_DAY", "VISIT_DATE < ?", List.of(Date.valueOf(today.minusDays(400)))),
                // 일정 맞춤 수집은 하루 수십 번 돌아 실행 이력이 빠르게 쌓인다. 끝난 실행만 90일 보관한다(database.sql 28번 권한).
                new Target(
                        "TB_SCHEDULER_ADMIN_JOB",
                        "JOB_KIND = 'SCHEDULED_RESULTS' AND STATUS IN ('SUCCEEDED','FAILED','CANCELLED','INTERRUPTED') AND CREATED_AT < ?",
                        List.of(Timestamp.valueOf(now.minusDays(90)))));
    }

    /** 테이블별 삭제 행 수를 돌려준다. 실패한 테이블은 -1이다. */
    public Map<String, Long> run(LocalDateTime now) {
        return run(targets(now));
    }

    /**
     * DELETE ... LIMIT로 batchSize행씩 반복해서 지운다. 지운 행이 batchSize보다 적으면 남은 게 없다는 뜻이라 멈춘다.
     * 각 DELETE는 자동 커밋이라 중간에 실패해도 앞에서 지운 묶음은 그대로 남는다.
     */
    Map<String, Long> run(List<Target> targets) {
        Map<String, Long> result = new LinkedHashMap<>();
        for (Target target : targets) {
            long total = 0;
            try {
                String sql = "DELETE FROM " + target.table() + " WHERE " + target.where() + " LIMIT " + batchSize;
                for (int batch = 0; batch < MAX_BATCHES; batch++) {
                    int deleted = jdbc.update(sql, target.params().toArray());
                    total += deleted;
                    if (deleted < batchSize) break;
                }
                result.put(target.table(), total);
                if (total > 0) log.info("Data retention deleted {} row(s) from {}", total, target.table());
            } catch (DataAccessException failure) {
                // 테이블 미생성·권한 부족은 서비스에 영향이 없으므로 경고만 남긴다. 이미 지운 배치는 유지된다.
                result.put(target.table(), -1L);
                log.warn(
                        "Data retention skipped {} after {} row(s): {}",
                        target.table(),
                        total,
                        failure.getMostSpecificCause().getMessage());
            }
        }
        return result;
    }
}
