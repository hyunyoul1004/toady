package com.toady.web.apt.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.toady.web.apt.api.ApplyhomeApiClient;
import com.toady.web.apt.api.ApplyhomeCompetitionApiClient;
import com.toady.web.apt.api.ApplyhomePageCollector;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * 공고별 경쟁률, 당첨가점, 특별공급 신청현황을 수집한다.
 * 순서: 공고 API로 기간 안의 공고 키를 찾고(discover) → 경쟁률 API(ApplyhomeInfoCmpetRtSvc)를 공고마다 불러 → 공고 단위로 교체 저장한다.
 * 테이블: TB_*_LTTOT_PBLANC_CMPET(유형별 경쟁률), TB_APT_LTTOT_PBLANC_SCORE(가점), TB_APT_SPSPLY_REQST_STUS(특별공급 신청현황).
 * 일정 맞춤 수집(synchronizeScheduled)은 외부 API 대신 DB에 저장된 공고 상세의 접수일·발표일로 대상을 고른다.
 * 호출: ApplyhomeSyncScheduler, AdminJobService.
 */
// @Service: 업무 로직 빈으로 등록한다.
@Service
public class ApplyhomeCompetitionSyncService {

    private static final Logger log = LoggerFactory.getLogger(ApplyhomeCompetitionSyncService.class);
    private static final DateTimeFormatter COMPACT_DATE = DateTimeFormatter.BASIC_ISO_DATE;

    // 항목별 설정: 경쟁률 API 경로, 저장 테이블, 저장할 컬럼, 기본키 컬럼. 컬럼 이름은 API 응답 키와 같다.
    private static final TableSpec APT_RATE = new TableSpec(
            "getAPTLttotPblancCmpet",
            "TB_APT_LTTOT_PBLANC_CMPET",
            List.of(
                    "HOUSE_MANAGE_NO",
                    "PBLANC_NO",
                    "MODEL_NO",
                    "SUBSCRPT_RANK_CODE",
                    "RESIDE_SECD",
                    "HOUSE_TY",
                    "SUPLY_HSHLDCO",
                    "RESIDE_SENM",
                    "REQ_CNT",
                    "CMPET_RATE"),
            List.of("HOUSE_MANAGE_NO", "PBLANC_NO", "MODEL_NO", "SUBSCRPT_RANK_CODE", "RESIDE_SECD"));
    private static final TableSpec URBAN_RATE = new TableSpec(
            "getUrbtyOfctlLttotPblancCmpet",
            "TB_URBTY_OFCTL_LTTOT_PBLANC_CMPET",
            List.of(
                    "HOUSE_MANAGE_NO",
                    "PBLANC_NO",
                    "MODEL_NO",
                    "HOUSE_TY",
                    "SUPLY_HSHLDCO",
                    "RESIDNT_PRIOR_AT",
                    "RESIDENT_PRIOR_SENM",
                    "REQ_CNT",
                    "CMPET_RATE"),
            // 주택형마다 거주자 우선(Y)·기타(N) 두 줄이 와서 거주자 우선 여부까지 키에 넣는다(database.sql 31번).
            List.of("HOUSE_MANAGE_NO", "PBLANC_NO", "MODEL_NO", "RESIDNT_PRIOR_AT"));
    private static final TableSpec PRIVATE_RENT_RATE = new TableSpec(
            "getPblPvtRentLttotPblancCmpet",
            "TB_PBL_PVT_RENT_LTTOT_PBLANC_CMPET",
            List.of(
                    "HOUSE_MANAGE_NO",
                    "PBLANC_NO",
                    "MODEL_NO",
                    "SPSPLY_KND_CODE",
                    "HOUSE_TY",
                    "SUPLY_HSHLDCO",
                    "SPSPLY_KND_NM",
                    "SPSPLY_KND_HSHLDCO",
                    "REQ_CNT",
                    "CMPET_RATE"),
            List.of("HOUSE_MANAGE_NO", "PBLANC_NO", "MODEL_NO", "SPSPLY_KND_CODE"));
    private static final TableSpec CANCELLED_RATE = new TableSpec(
            "getCancResplLttotPblancCmpet",
            "TB_CANC_RESPL_LTTOT_PBLANC_CMPET",
            List.of(
                    "HOUSE_MANAGE_NO",
                    "PBLANC_NO",
                    "MODEL_NO",
                    "HOUSE_TY",
                    "SUPLY_HSHLDCO",
                    "NORMAL_HSHLDCO",
                    "MNYCH_HSHLDCO",
                    "NWWDS_HSHLDCO",
                    "LFE_FRST_HSHLDCO",
                    "OLD_PARNTS_SUPORT_HSHLDCO",
                    "INSTT_RECOMEND_HSHLDCO",
                    "NORMAL_REQ_CNT",
                    "MNYCH_REQ_CNT",
                    "NWWDS_REQ_CNT",
                    "LFE_FRST_REQ_CNT",
                    "OLD_PARNTS_SUPORT_REQ_CNT",
                    "INSTT_RECOMEND_REQ_CNT",
                    "NORMAL_CMPET_RATE",
                    "MNYCH_CMPET_RATE",
                    "NWWDS_CMPET_RATE",
                    "LFE_FRST_CMPET_RATE",
                    "OLD_PARNTS_SUPORT_CMPET_RATE",
                    "INSTT_RECOMEND_CMPET_RATE"),
            List.of("HOUSE_MANAGE_NO", "PBLANC_NO", "MODEL_NO"));
    private static final TableSpec REMNANT_RATE = new TableSpec(
            "getRemndrLttotPblancCmpet",
            "TB_REMNDR_LTTOT_PBLANC_CMPET",
            List.of(
                    "HOUSE_MANAGE_NO",
                    "PBLANC_NO",
                    "HOUSE_TY",
                    "REMNDR_HSHLD_PBLANC_TYCD",
                    "SUPLY_HSHLDCO",
                    "REQ_CNT",
                    "CMPET_RATE"),
            List.of("HOUSE_MANAGE_NO", "PBLANC_NO", "HOUSE_TY", "REMNDR_HSHLD_PBLANC_TYCD"));
    private static final TableSpec APT_SCORE = new TableSpec(
            "getAptLttotPblancScore",
            "TB_APT_LTTOT_PBLANC_SCORE",
            List.of(
                    "HOUSE_MANAGE_NO",
                    "PBLANC_NO",
                    "MODEL_NO",
                    "RESIDE_SECD",
                    "HOUSE_TY",
                    "RESIDE_SENM",
                    "LWET_SCORE",
                    "TOP_SCORE",
                    "AVRG_SCORE"),
            List.of("HOUSE_MANAGE_NO", "PBLANC_NO", "MODEL_NO", "RESIDE_SECD"));
    private static final TableSpec OPTIONAL_RATE = new TableSpec(
            "getOPTLttotPblancCmpet",
            "TB_OPT_LTTOT_PBLANC_CMPET",
            List.of("HOUSE_MANAGE_NO", "PBLANC_NO", "HOUSE_TY", "SUPLY_HSHLDCO", "REQ_CNT", "CMPET_RATE"),
            List.of("HOUSE_MANAGE_NO", "PBLANC_NO", "HOUSE_TY"));
    private static final TableSpec SPECIAL_SUPPLY_STATUS = new TableSpec(
            "getAPTSpsplyReqstStus",
            "TB_APT_SPSPLY_REQST_STUS",
            List.of(
                    "HOUSE_MANAGE_NO",
                    "PBLANC_NO",
                    "HOUSE_TY",
                    "SPSPLY_HSHLDCO",
                    "MNYCH_HSHLDCO",
                    "NWWDS_NMTW_HSHLDCO",
                    "LFE_FRST_HSHLDCO",
                    "YGMN_HSHLDCO",
                    "OLD_PARNTS_SUPORT_HSHLDCO",
                    "NWBB_NWBBSHR_HSHLDCO",
                    "INSTT_RECOMEND_HSHLDCO",
                    "TRANSR_INSTT_ENFSN_HSHLDCO",
                    "CRSPAREA_MNYCH_CNT",
                    "CTPRVN_MNYCH_CNT",
                    "ETC_AREA_MNYCH_CNT",
                    "CRSPAREA_NWWDS_NMTW_CNT",
                    "CTPRVN_NWWDS_NMTW_CNT",
                    "ETC_AREA_NWWDS_NMTW_CNT",
                    "CRSPAREA_LFE_FRST_CNT",
                    "CTPRVN_LFE_FRST_CNT",
                    "ETC_AREA_LFE_FRST_CNT",
                    "CRSPAREA_YGMN_CNT",
                    "CTPRVN_YGMN_CNT",
                    "ETC_AREA_YGMN_CNT",
                    "CRSPAREA_OPS_CNT",
                    "CTPRVN_OPS_CNT",
                    "ETC_AREA_OPS_CNT",
                    "CRSPAREA_NWBB_NWBBSHR_CNT",
                    "CTPRVN_NWBB_NWBBSHR_CNT",
                    "ETC_AREA_NWBB_NWBBSHR_CNT",
                    "INSTT_RECOMEND_DCSN_CNT",
                    "INSTT_RECOMEND_PREPAR_CNT",
                    "TRANSR_INSTT_ENFSN_CNT",
                    "SUBSCRPT_RESULT_NM"),
            List.of("HOUSE_MANAGE_NO", "PBLANC_NO", "HOUSE_TY"));

    private final ApplyhomeApiClient announcementApiClient;
    private final ApplyhomeCompetitionApiClient competitionApiClient;
    private final ApplyhomeCompetitionPersistenceService persistenceService;
    private final ApplyhomeSyncLock syncLock;
    private final JdbcTemplate jdbc;

    public ApplyhomeCompetitionSyncService(
            ApplyhomeApiClient announcementApiClient,
            ApplyhomeCompetitionApiClient competitionApiClient,
            ApplyhomeCompetitionPersistenceService persistenceService,
            ApplyhomeSyncLock syncLock,
            JdbcTemplate jdbc) {
        this.announcementApiClient = announcementApiClient;
        this.competitionApiClient = competitionApiClient;
        this.persistenceService = persistenceService;
        this.syncLock = syncLock;
        this.jdbc = jdbc;
    }

    /*
     * 일정 기반 수집: 저장된 공고 일정을 보고 결과가 나올 때가 된 공고만 조회한다.
     * - 경쟁률·특별공급 신청현황: 접수 기간이 범위와 겹치는 공고. 접수가 끝난 다음 날까지는 매번 다시 받고
     *   (순위별 접수가 이어지며 값이 바뀐다), 그 뒤에는 아직 한 건도 없을 때만 받는다.
     * - 당첨 가점: 당첨자 발표일이 범위 안이고 아직 한 건도 없는 공고. 한번 공개된 가점은 바뀌지 않는다.
     * 범위 밖이거나 이미 받은 공고는 호출하지 않으므로, 자주 실행해도 공공데이터 호출량이 작다.
     * 결과가 나올 날(접수일·접수 다음 날, 발표 당일)의 공고는 실행마다 받고, 그 뒤 비어 있는 공고(원래 결과가 없는
     * 국민주택 가점·특별공급 없는 공고 등)는 COLD_RETRY 간격으로만 다시 확인한다(10분마다 같은 빈 공고를 부르지 않게).
     * 저장은 기존 경쟁률 수집과 같은 공고 단위 교체라 여러 번 받아도 중복되지 않는다. 놓친 결과는 매일 도는
     * 기존 경쟁률 수집(모집공고일 기준 최근 90일 전체)이 다시 채운다.
     * 날짜 컬럼은 유형마다 'yyyy-MM-dd'와 'yyyyMMdd'가 섞여 있어 하이픈을 지우고 비교한다.
     */
    // APT는 특별공급 접수가 먼저 시작하므로 특별공급 접수 시작일을 우선 쓰고, 없으면 일반 접수 시작일을 쓴다.
    private static final String APT_RECEIPT_BEGIN = "COALESCE(NULLIF(d.SPSPLY_RCEPT_BGNDE, ''), d.RCEPT_BGNDE)";
    // 일정 맞춤 수집에서 돌 항목 목록. 잔여세대 테이블은 주택구분코드(04 잔여세대, 06 취소후재공급)로 나눠 본다.
    static final List<ResultPhase> RESULT_PHASES = List.of(
            ResultPhase.rate(APT_RATE, "TB_APT_LTTOT_PBLANC_DETAIL", null, APT_RECEIPT_BEGIN, "d.RCEPT_ENDDE"),
            ResultPhase.rate(
                    SPECIAL_SUPPLY_STATUS, "TB_APT_LTTOT_PBLANC_DETAIL", null, APT_RECEIPT_BEGIN, "d.RCEPT_ENDDE"),
            ResultPhase.score(APT_SCORE, "TB_APT_LTTOT_PBLANC_DETAIL"),
            ResultPhase.rate(
                    CANCELLED_RATE,
                    "TB_REMNDR_LTTOT_PBLANC_DETAIL",
                    "06",
                    "d.SUBSCRPT_RCEPT_BGNDE",
                    "d.SUBSCRPT_RCEPT_ENDDE"),
            ResultPhase.rate(
                    REMNANT_RATE,
                    "TB_REMNDR_LTTOT_PBLANC_DETAIL",
                    "04",
                    "d.SUBSCRPT_RCEPT_BGNDE",
                    "d.SUBSCRPT_RCEPT_ENDDE"),
            ResultPhase.rate(
                    URBAN_RATE,
                    "TB_URBTY_OFCTL_LTTOT_PBLANC_DETAIL",
                    null,
                    "d.SUBSCRPT_RCEPT_BGNDE",
                    "d.SUBSCRPT_RCEPT_ENDDE"),
            ResultPhase.rate(
                    PRIVATE_RENT_RATE,
                    "TB_PBL_PVT_RENT_LTTOT_PBLANC_DETAIL",
                    null,
                    "d.SUBSCRPT_RCEPT_BGNDE",
                    "d.SUBSCRPT_RCEPT_ENDDE"),
            ResultPhase.rate(
                    OPTIONAL_RATE,
                    "TB_OPT_LTTOT_PBLANC_DETAIL",
                    null,
                    "d.SUBSCRPT_RCEPT_BGNDE",
                    "d.SUBSCRPT_RCEPT_ENDDE"));

    /**
     * 일정 기준 범위(접수일·당첨자 발표일)에 걸린 공고의 경쟁률·특별공급·가점만 갱신한다. 반환값은 조회한 공고×항목 수다.
     * @param startDate 범위 시작(보통 오늘에서 재시도 일수를 뺀 날)
     * @param endDate 범위 끝(보통 오늘)
     */
    public ScheduledResult synchronizeScheduled(LocalDate startDate, LocalDate endDate) {
        if (startDate == null || endDate == null || startDate.isAfter(endDate)) {
            throw new IllegalArgumentException("A valid start and end date range is required");
        }
        var result = new java.util.concurrent.atomic.AtomicReference<ScheduledResult>();
        List<String> failures = new ArrayList<>();
        syncLock.execute(() -> {
            int calls = 0;
            Set<AnnouncementKey> announcements = new LinkedHashSet<>();
            long now = clock.getAsLong();
            coldChecked.values().removeIf(at -> now - at > COLD_RETRY.toMillis());
            // 하루 넘게 다시 실패하지 않은 기록(대상에서 빠진 공고 등)은 지운다.
            failureBackoff
                    .values()
                    .removeIf(backoff -> now - backoff.failedAt()
                            > java.time.Duration.ofDays(1).toMillis());
            for (ResultPhase phase : RESULT_PHASES) {
                List<AnnouncementKey> due = new ArrayList<>();
                Set<AnnouncementKey> cold = new java.util.HashSet<>();
                for (ScheduledTarget target : scheduledTargets(phase, startDate, endDate)) {
                    // 연속으로 실패한 공고는 대기 시간이 지날 때까지 건너뛴다(hot이어도 같다).
                    FailureBackoff backoff = failureBackoff.get(coldKey(phase, target.key()));
                    if (backoff != null && now < backoff.retryAt()) continue;
                    // 비어 있는 공고의 재확인은 최근에 확인했으면 건너뛴다(값 대신 '확인 시각'만 이 JVM에 기억).
                    if (!target.hot()) {
                        if (coldChecked.containsKey(coldKey(phase, target.key()))) continue;
                        cold.add(target.key());
                    }
                    due.add(target.key());
                }
                announcements.addAll(due);
                calls += due.size();
                // 확인 시각은 조회·저장이 끝난 공고에만 남긴다. 실패한 공고는 실패 대기 규칙(recordScheduledFailure)을 따른다.
                syncForAnnouncements(
                        phase.table(),
                        due,
                        failures,
                        key -> {
                            failureBackoff.remove(coldKey(phase, key));
                            if (cold.contains(key)) coldChecked.put(coldKey(phase, key), clock.getAsLong());
                        },
                        key -> recordScheduledFailure(coldKey(phase, key)));
            }
            result.set(new ScheduledResult(announcements.size(), calls));
        });
        if (!failures.isEmpty()) {
            throw new ApplyhomePartialFailureException("일정 기반 수집 중 " + failures.size() + "건 실패(나머지는 저장됨): "
                    + String.join(", ", failures.subList(0, Math.min(5, failures.size())))
                    + (failures.size() > 5 ? " 외" : ""));
        }
        return result.get();
    }

    /** 일정 기반 수집 결과: 대상 공고 수와 공고×항목 조회 수(대상이 없으면 둘 다 0, 외부 호출 없음). */
    public record ScheduledResult(int announcements, int calls) {}

    /** 비어 있는 공고를 다시 확인하는 간격. */
    static final java.time.Duration COLD_RETRY = java.time.Duration.ofHours(3);
    /** 비어 있는 공고(항목|공고)를 마지막으로 확인한 시각. 재시작하면 비지만 하루 몇 번 더 부를 뿐이다. */
    private final Map<String, Long> coldChecked = new java.util.concurrent.ConcurrentHashMap<>();

    /** 연속 실패 두 번째부터 기다리는 시간(두 배씩 늘린다)과 그 상한. */
    static final java.time.Duration FAILURE_BACKOFF_START = java.time.Duration.ofMinutes(30);

    static final java.time.Duration FAILURE_BACKOFF_MAX = java.time.Duration.ofHours(3);
    /**
     * 일정 맞춤 수집에서 실패한 공고(항목|공고)의 연속 실패 횟수와 다음 재시도 시각. coldChecked처럼 이 JVM에만 둔다.
     * 첫 실패는 다음 실행(10분 뒤)에 바로 다시 받고, 연속 실패하면 30분·1시간·2시간·3시간(상한) 간격으로 늦춘다.
     * 계속 실패하는 공고 하나가 10분마다 호출되며 매 실행을 실패로 표시해 다른 실패를 가리지 않게 하기 위해서다.
     */
    private final Map<String, FailureBackoff> failureBackoff = new java.util.concurrent.ConcurrentHashMap<>();
    /** 현재 시각(밀리초). 테스트에서 시간 경과를 흉내 내려고 바꿀 수 있게 둔다. */
    java.util.function.LongSupplier clock = System::currentTimeMillis;

    /** 연속 실패 횟수, 마지막 실패 시각, 다음 재시도 시각. */
    record FailureBackoff(int failures, long failedAt, long retryAt) {}

    /** 실패를 한 번 더 세고 다음 재시도 시각을 정한다. */
    private void recordScheduledFailure(String key) {
        long now = clock.getAsLong();
        failureBackoff.compute(key, (k, previous) -> {
            int count = previous == null ? 1 : previous.failures() + 1;
            if (count == 1) return new FailureBackoff(1, now, now);
            long delay = FAILURE_BACKOFF_START.toMillis() << Math.min(count - 2, 10);
            return new FailureBackoff(count, now, now + Math.min(delay, FAILURE_BACKOFF_MAX.toMillis()));
        });
    }

    /** 비어 있는 공고 재확인 기록의 키(항목 테이블|공고). */
    private static String coldKey(ResultPhase phase, AnnouncementKey key) {
        return phase.table().table() + "|" + key;
    }

    /** hot: 결과가 나올 날이라 실행마다 받는다. 아니면 비어 있어서 다시 확인하는 공고다. */
    record ScheduledTarget(AnnouncementKey key, boolean hot) {}

    /**
     * 항목 하나에 대해 지금 조회할 공고를 DB에서 고른다. SQL을 조건에 따라 이어 붙이고,
     * hot 여부를 계산하는 CASE 식은 SELECT 절에 끼워 넣기 때문에 그 파라미터는 args 맨 앞(0번)에 넣는다.
     */
    List<ScheduledTarget> scheduledTargets(ResultPhase phase, LocalDate startDate, LocalDate endDate) {
        String start = startDate.format(COMPACT_DATE);
        String end = endDate.format(COMPACT_DATE);
        // hot 판정 기준일은 실제 오늘을 넘지 않는다. 수동 실행이 오늘 이후까지 범위를 잡아도
        // 어제 접수가 끝난 공고를 cold로 잘못 보거나 오늘 발표를 놓치지 않게 한다(자동 실행은 끝이 오늘이라 같다).
        LocalDate today = LocalDate.now(java.time.ZoneId.of("Asia/Seoul"));
        LocalDate hotDay = endDate.isAfter(today) ? today : endDate;
        String missing = "NOT EXISTS (SELECT 1 FROM " + phase.table().table()
                + " r WHERE r.HOUSE_MANAGE_NO = d.HOUSE_MANAGE_NO AND r.PBLANC_NO = d.PBLANC_NO)";
        StringBuilder sql = new StringBuilder(
                "SELECT DISTINCT d.HOUSE_MANAGE_NO, d.PBLANC_NO FROM " + phase.detailTable() + " d WHERE ");
        List<Object> args = new ArrayList<>();
        if (phase.houseSecd() != null) {
            sql.append("d.HOUSE_SECD = ? AND ");
            args.add(phase.houseSecd());
        }
        if (phase.score()) {
            // 발표 당일은 hot(10분마다), 지난 발표일은 비어 있을 때만 간격을 두고 다시 확인한다.
            sql.insert(
                    sql.indexOf(" FROM "), ", CASE WHEN REPLACE(d.PRZWNER_PRESNATN_DE, '-', '') = ? THEN 1 ELSE 0 END");
            args.add(0, hotDay.format(COMPACT_DATE));
            sql.append("REPLACE(d.PRZWNER_PRESNATN_DE, '-', '') BETWEEN ? AND ? AND ")
                    .append(missing);
            args.add(start);
            args.add(end);
        } else {
            // 접수 기간이 범위와 겹치고, 접수가 끝난 다음 날까지는 매번 다시 받는다. 그 뒤로는 비어 있을 때만 받는다.
            String begin = "REPLACE(" + phase.beginColumn() + ", '-', '')";
            String finish = "REPLACE(" + phase.endColumn() + ", '-', '')";
            // 접수 중이거나 접수 다음 날이면 hot.
            sql.insert(sql.indexOf(" FROM "), ", CASE WHEN " + finish + " >= ? THEN 1 ELSE 0 END");
            args.add(0, hotDay.minusDays(1).format(COMPACT_DATE));
            sql.append(begin)
                    .append(" <= ? AND ")
                    .append(finish)
                    .append(" >= ? AND (")
                    .append(finish)
                    .append(" >= ? OR ")
                    .append(missing)
                    .append(")");
            args.add(end);
            args.add(start);
            args.add(hotDay.minusDays(1).format(COMPACT_DATE));
        }
        sql.append(" ORDER BY d.HOUSE_MANAGE_NO, d.PBLANC_NO");
        return jdbc.query(
                sql.toString(),
                (rs, n) ->
                        new ScheduledTarget(new AnnouncementKey(rs.getString(1), rs.getString(2)), rs.getInt(3) == 1),
                args.toArray());
    }

    /** 일정 맞춤 수집의 항목 하나: 저장 테이블, 일정을 읽을 공고 상세 테이블, 주택구분 조건, 접수 시작·종료 컬럼, 가점 여부. */
    record ResultPhase(
            TableSpec table,
            String detailTable,
            String houseSecd,
            String beginColumn,
            String endColumn,
            boolean score) {
        static ResultPhase rate(TableSpec table, String detailTable, String houseSecd, String begin, String end) {
            return new ResultPhase(table, detailTable, houseSecd, begin, end, false);
        }

        static ResultPhase score(TableSpec table, String detailTable) {
            return new ResultPhase(table, detailTable, null, null, null, true);
        }
    }

    /** 모집공고일이 기간 안인 모든 공고의 경쟁률·가점·특별공급을 다시 받는다. 다른 수집과 겹치지 않게 DB 잠금 안에서 돈다. */
    public void synchronize(LocalDate startDate, LocalDate endDate) {
        if (startDate == null || endDate == null || startDate.isAfter(endDate)) {
            throw new IllegalArgumentException("A valid start and end date range is required");
        }
        syncLock.execute(() -> synchronizeLocked(startDate, endDate));
    }

    /** 과거 가점만 재수집할 때 불필요한 경쟁률 API 호출을 피한다. 기간은 모집공고일 기준이다. */
    // 반환값은 조회해 upsert한 응답 행 수다. 같은 키를 갱신한 행도 포함한다.
    public long synchronizeScores(LocalDate startDate, LocalDate endDate) {
        if (startDate == null || endDate == null || startDate.isAfter(endDate)) {
            throw new IllegalArgumentException("A valid start and end date range is required");
        }
        var count = new AtomicLong();
        List<String> failures = new ArrayList<>();
        syncLock.execute(() -> count.set(syncForAnnouncements(
                APT_SCORE, discover("getAPTLttotPblancDetail", startDate, endDate, false), failures)));
        if (!failures.isEmpty())
            throw new ApplyhomePartialFailureException(
                    "가점 수집 중 " + failures.size() + "건 실패(나머지는 저장됨): "
                            + String.join(", ", failures.subList(0, Math.min(5, failures.size()))),
                    count.get());
        return count.get();
    }

    /** 잠금을 얻은 뒤 실제로 도는 부분. 유형별 공고 키를 먼저 모두 찾고 항목별로 수집한다. */
    private void synchronizeLocked(LocalDate startDate, LocalDate endDate) {
        List<AnnouncementKey> aptAnnouncements = discover("getAPTLttotPblancDetail", startDate, endDate, false);
        List<AnnouncementKey> urbanAnnouncements =
                discover("getUrbtyOfctlLttotPblancDetail", startDate, endDate, false);
        List<AnnouncementKey> remnantAnnouncements =
                discover("getRemndrLttotPblancDetail", startDate, endDate, false, "04");
        List<AnnouncementKey> cancelledAnnouncements =
                discover("getRemndrLttotPblancDetail", startDate, endDate, false, "06");
        List<AnnouncementKey> privateRentAnnouncements =
                discover("getPblPvtRentLttotPblancDetail", startDate, endDate, true);
        List<AnnouncementKey> optionalAnnouncements = discover("getOPTLttotPblancDetail", startDate, endDate, true);

        // 공고 하나의 실패(키 누락·중복·일시 오류)가 나머지 공고·유형의 수집을 막지 않게 끝까지 진행하고, 실패는 모아서 알린다.
        List<String> failures = new ArrayList<>();
        syncForAnnouncements(APT_RATE, aptAnnouncements, failures);
        syncForAnnouncements(CANCELLED_RATE, cancelledAnnouncements, failures);
        syncForAnnouncements(APT_SCORE, aptAnnouncements, failures);
        syncForAnnouncements(SPECIAL_SUPPLY_STATUS, aptAnnouncements, failures);
        syncForAnnouncements(URBAN_RATE, urbanAnnouncements, failures);
        syncForAnnouncements(REMNANT_RATE, remnantAnnouncements, failures);
        syncForAnnouncements(PRIVATE_RENT_RATE, privateRentAnnouncements, failures);
        syncForAnnouncements(OPTIONAL_RATE, optionalAnnouncements, failures);
        if (!failures.isEmpty()) {
            throw new ApplyhomePartialFailureException("경쟁률 수집 중 " + failures.size() + "건 실패(나머지는 저장됨): "
                    + String.join(", ", failures.subList(0, Math.min(5, failures.size())))
                    + (failures.size() > 5 ? " 외" : ""));
        }
    }
    /** 이보다 많이 실패하면 인증·쿼터 같은 공통 장애로 보고 나머지 호출을 멈춘다. */
    static final int MAX_FAILURES = 20;

    private List<AnnouncementKey> discover(
            String endpoint, LocalDate startDate, LocalDate endDate, boolean compactDate) {
        return discover(endpoint, startDate, endDate, compactDate, null);
    }

    /**
     * 공고 API로 모집공고일이 기간 안인 공고 키를 모은다. 민간임대·임의공급은 날짜를 yyyyMMdd로 보내야 해서 compactDate로 고른다.
     * houseSecd를 주면 주택구분코드로 한 번 더 거른다(잔여세대 04, 취소후재공급 06).
     */
    private List<AnnouncementKey> discover(
            String endpoint, LocalDate startDate, LocalDate endDate, boolean compactDate, String houseSecd) {
        DateTimeFormatter formatter = compactDate ? COMPACT_DATE : DateTimeFormatter.ISO_LOCAL_DATE;
        Map<String, String> filters = new LinkedHashMap<>(Map.of(
                "cond[RCRIT_PBLANC_DE::GTE]", startDate.format(formatter),
                "cond[RCRIT_PBLANC_DE::LTE]", endDate.format(formatter)));
        if (houseSecd != null) filters.put("cond[HOUSE_SECD::EQ]", houseSecd);
        List<JsonNode> rows = fetchAllPages(announcementApiClient, endpoint, filters);
        Set<AnnouncementKey> keys = new LinkedHashSet<>();
        for (JsonNode row : rows) {
            JsonNode houseManageNo = field(row, "HOUSE_MANAGE_NO");
            JsonNode pblancNo = field(row, "PBLANC_NO");
            if (houseManageNo == null || houseManageNo.isNull() || pblancNo == null || pblancNo.isNull()) {
                throw new IllegalStateException("Applyhome announcement response is missing keys: " + endpoint);
            }
            keys.add(new AnnouncementKey(houseManageNo.asText(), pblancNo.asText()));
        }
        log.info("Discovered Applyhome announcements endpoint={} count={}", endpoint, keys.size());
        return List.copyOf(keys);
    }

    /**
     * 공고마다 경쟁률 API를 불러 공고 단위로 교체 저장한다. 공고 하나가 실패하면 failures에 적고 넘어가며,
     * 인증·한도 오류나 실패가 MAX_FAILURES를 넘으면 바로 멈춘다. 반환값은 저장한 응답 행 수다.
     */
    private long syncForAnnouncements(TableSpec table, List<AnnouncementKey> announcements, List<String> failures) {
        return syncForAnnouncements(table, announcements, failures, key -> {}, key -> {});
    }

    /**
     * onSaved: 공고 하나의 조회·저장이 끝났을 때만 호출된다(실패한 공고는 호출하지 않음).
     * onFailed: 그 공고만의 실패로 기록될 때 호출된다(인증·한도 오류, 중단 요청은 공고 탓이 아니라 호출하지 않음).
     */
    private long syncForAnnouncements(
            TableSpec table,
            List<AnnouncementKey> announcements,
            List<String> failures,
            java.util.function.Consumer<AnnouncementKey> onSaved,
            java.util.function.Consumer<AnnouncementKey> onFailed) {
        long totalRows = 0;
        for (AnnouncementKey key : announcements) {
            Map<String, String> filters = Map.of(
                    "cond[HOUSE_MANAGE_NO::EQ]", key.houseManageNo(),
                    "cond[PBLANC_NO::EQ]", key.pblancNo());
            try {
                List<JsonNode> rows = fetchAllPages(competitionApiClient, table, filters);
                persistenceService.replace(
                        table.table(), table.columns(), table.keys(), key.houseManageNo(), key.pblancNo(), rows);
                totalRows += rows.size();
                onSaved.accept(key);
            } catch (RuntimeException failure) {
                // 중단 요청(배포·관리자 중지)은 그대로 멈춘다.
                if (Thread.currentThread().isInterrupted()) throw failure;
                // 인증키 오류·일일 한도 초과는 남은 공고도 모두 실패하므로 바로 멈추고 원인을 남긴다.
                if (failure instanceof ApplyhomeApiClient.ProviderRejectedException) throw failure;
                failures.add(table.table() + ":" + key.houseManageNo() + "/" + key.pblancNo());
                onFailed.accept(key);
                log.warn(
                        "Applyhome competition sync failed for one announcement table={} key={}/{} error={}",
                        table.table(),
                        key.houseManageNo(),
                        key.pblancNo(),
                        failure.getMessage());
                if (failures.size() >= MAX_FAILURES) {
                    throw new ApplyhomeFailureLimitException("경쟁률 수집", MAX_FAILURES, failures, failure);
                }
            }
        }
        log.info(
                "Synchronized Applyhome endpoint={} announcements={} rows={}",
                table.endpoint(),
                announcements.size(),
                totalRows);
        return totalRows;
    }

    private List<JsonNode> fetchAllPages(ApplyhomeApiClient client, String endpoint, Map<String, String> filters) {
        return ApplyhomePageCollector.fetchAll(
                endpoint, page -> client.getPage(endpoint, page, filters), List.of("HOUSE_MANAGE_NO", "PBLANC_NO"));
    }

    private List<JsonNode> fetchAllPages(
            ApplyhomeCompetitionApiClient client, TableSpec table, Map<String, String> filters) {
        return ApplyhomePageCollector.fetchAll(
                table.endpoint(), page -> client.getPage(table.endpoint(), page, filters), table.keys());
    }

    private JsonNode field(JsonNode row, String name) {
        JsonNode value = row.get(name);
        return value != null ? value : row.get(name.toLowerCase(Locale.ROOT));
    }

    /** 경쟁률 항목 하나의 설정(API 경로, 테이블, 컬럼, 기본키 컬럼). */
    record TableSpec(String endpoint, String table, List<String> columns, List<String> keys) {}
}
