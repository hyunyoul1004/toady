package com.toady.web;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.toady.web.app.planner.*;
import com.toady.web.app.user.entity.UserEntity;
import com.toady.web.app.user.repository.UserRepository;
import com.toady.web.core.util.email.EmailUtilService;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(
        properties = {
            "spring.datasource.url=jdbc:h2:mem:planneraudit;MODE=MariaDB;DB_CLOSE_DELAY=-1",
            "spring.datasource.driver-class-name=org.h2.Driver",
            "spring.datasource.username=sa",
            "spring.datasource.password=",
            "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
            "spring.jpa.hibernate.ddl-auto=create-drop",
            "toady.security.secret-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA==",
            "toady.planner.mail-limit=4",
            "toady.planner.auth-reserve=1"
        })
@AutoConfigureMockMvc
class PlannerIntegrationTest {
    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ObjectMapper json;

    @Autowired
    UserRepository users;

    @Autowired
    org.springframework.security.crypto.password.PasswordEncoder passwords;

    @Autowired
    MailBudget budget;

    @Autowired
    PlannerService planner;

    @Autowired
    ReminderUnsubscribe unsubscribe;

    @MockitoBean
    EmailUtilService mail;

    @Autowired
    com.toady.web.app.planner.ScoreBenchmarks benchmarks;

    @Autowired
    com.toady.web.app.planner.PublicAnnouncementIndex announcementIndex;

    @Autowired
    com.toady.web.app.planner.HiddenAnnouncements hiddenAnnouncements;

    @Autowired
    com.toady.web.app.operation.AnnouncementOverrides overrides;

    @Autowired
    org.springframework.context.ApplicationEventPublisher events;
    /** 운영 숨김 목록을 바로 다시 읽게 한다(AnnouncementOverrides.refresh는 operation 패키지 안에서만 보인다). */
    void reloadOverrides() {
        org.springframework.test.util.ReflectionTestUtils.invokeMethod(overrides, "refresh");
    }

    @BeforeEach
    void setup() {
        jdbc.execute(
                "CREATE TABLE IF NOT EXISTS TB_FAVORITE (USER_SEQ BIGINT,ANNOUNCEMENT_TYPE VARCHAR(20),HOUSE_MANAGE_NO VARCHAR(40),PBLANC_NO VARCHAR(40),NOTE VARCHAR(2000),CHECKLIST INT,EMAIL_ENABLED BOOLEAN,REG_DT TIMESTAMP,PRIMARY KEY(USER_SEQ,ANNOUNCEMENT_TYPE,HOUSE_MANAGE_NO,PBLANC_NO))");
        jdbc.execute("CREATE TABLE IF NOT EXISTS TB_MAIL_BUDGET (ID INT PRIMARY KEY)");
        jdbc.execute(
                "CREATE TABLE IF NOT EXISTS TB_MAIL_ATTEMPT (ID CHAR(36) PRIMARY KEY,MAIL_KIND VARCHAR(10),REG_DT TIMESTAMP)");
        jdbc.execute(
                "CREATE TABLE IF NOT EXISTS TB_REMINDER_DELIVERY (USER_SEQ BIGINT,SEND_DATE DATE,STATUS VARCHAR(12),UPDATED_AT TIMESTAMP,PRIMARY KEY(USER_SEQ,SEND_DATE))");
        jdbc.execute(
                "CREATE TABLE IF NOT EXISTS TB_CALENDAR_FEED (USER_SEQ BIGINT PRIMARY KEY,FEED_TOKEN CHAR(43) NOT NULL UNIQUE,REG_DT TIMESTAMP NOT NULL,LAST_READ_DT TIMESTAMP)");
        jdbc.execute(
                "CREATE TABLE IF NOT EXISTS TB_RATE_POLL (ANNOUNCEMENT_ID VARCHAR(110) NOT NULL,VISITOR_ID CHAR(36) NOT NULL,CHOICE TINYINT NOT NULL,REG_DT TIMESTAMP NOT NULL,PRIMARY KEY(ANNOUNCEMENT_ID,VISITOR_ID))");
        for (String table : List.of(
                "TB_RATE_POLL",
                "TB_APT_LTTOT_PBLANC_CMPET",
                "TB_REMNDR_LTTOT_PBLANC_DETAIL",
                "TB_CALENDAR_FEED",
                "TB_FAVORITE",
                "TB_MAIL_ATTEMPT",
                "TB_MAIL_BUDGET",
                "TB_REMINDER_DELIVERY",
                "TB_CERTIFY",
                "TB_USER",
                "TB_APT_LTTOT_PBLANC_SCORE",
                "TB_APT_LTTOT_PBLANC_DETAIL")) jdbc.update("DELETE FROM " + table);
        jdbc.update("INSERT INTO TB_MAIL_BUDGET VALUES (1)");
        jdbc.execute(
                "CREATE TABLE IF NOT EXISTS TB_ANNOUNCEMENT_OVERRIDE (ANNOUNCEMENT_TYPE VARCHAR(20) NOT NULL, HOUSE_MANAGE_NO VARCHAR(40) NOT NULL, PBLANC_NO VARCHAR(40) NOT NULL,"
                        + " HIDDEN_YN VARCHAR(1) DEFAULT 'N' NOT NULL, NOTICE VARCHAR(500), ADMIN_NAME VARCHAR(100) NOT NULL, UPDATE_DT TIMESTAMP NOT NULL, PRIMARY KEY (ANNOUNCEMENT_TYPE, HOUSE_MANAGE_NO, PBLANC_NO))");
        jdbc.update("DELETE FROM TB_ANNOUNCEMENT_OVERRIDE");
        reloadOverrides();
        jdbc.update(
                "INSERT INTO TB_APT_LTTOT_PBLANC_DETAIL (HOUSE_MANAGE_NO,PBLANC_NO,HOUSE_NM,HSSPLY_ADRES,RCEPT_BGNDE,RCEPT_ENDDE,PRZWNER_PRESNATN_DE) VALUES ('P1','N1','<운정 테스트>','경기도 파주시 동패동',?,?,?)",
                // 날짜는 오늘 기준(접수 8~7일 전, 발표 오늘). 고정 날짜는 공개 목록의 최근 365일에서 빠지는 날 테스트가 깨진다.
                java.time.LocalDate.now(java.time.ZoneId.of("Asia/Seoul"))
                        .minusDays(8)
                        .toString(),
                java.time.LocalDate.now(java.time.ZoneId.of("Asia/Seoul"))
                        .minusDays(7)
                        .toString(),
                java.time.LocalDate.now(java.time.ZoneId.of("Asia/Seoul")).toString());
        org.mockito.Mockito.reset(mail);
        com.toady.web.app.planner.PublicPagesCache.clear();
        // 앱 화면용 JSON 캐시(weekly-summary 등, 10분)도 테스트마다 비운다(앞 테스트의 공고가 남지 않게).
        events.publishEvent(new com.toady.web.app.planner.HiddenAnnouncements.Changed());
        com.toady.web.app.planner.PublicPagesCache.clear(benchmarks);
        com.toady.web.app.planner.PublicPagesCache.clear(announcementIndex);
        // 이번 주 청약·지역 요약 등 앱 화면용 캐시도 숨김 변경 때와 같은 방법으로 비운다(앞선 시험의 결과가 남지 않게).
        events.publishEvent(new com.toady.web.app.planner.HiddenAnnouncements.Changed());
    }

    UserEntity user(String email) {
        return users.save(UserEntity.builder()
                .userEmail(email)
                .userNicName(email.substring(0, email.indexOf('@')))
                .userPassword(passwords.encode("Password123!"))
                .emailCertifyYn("Y")
                .lockYn("N")
                .withdrawalYn("N")
                .build());
    }

    String token(String email) throws Exception {
        String body = mvc.perform(post("/webApi/user/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("userEmail", email, "userPassword", "Password123!"))))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return "Bearer " + json.readTree(body).path("data").path("accessToken").asText();
    }

    static String feedToken(String body) {
        var matcher = java.util.regex.Pattern.compile("/calendar/([A-Za-z0-9_-]{43})\\.ics")
                .matcher(body);
        assertTrue(matcher.find(), body);
        return matcher.group(1);
    }
    /** 관심 공고 삭제도 저장과 같은 경로 값 검사(@Pattern)를 거친다. */
    /** 관심 공고 50개 한도는 화면에 보이는 관심 공고로 센다(숨긴 공고는 목록에 없으니 한도도 차지하지 않는다). */
    @Test
    void favoriteLimitIgnoresHiddenAnnouncements() throws Exception {
        UserEntity account = user("limit-hidden@example.test");
        for (int i = 0; i < 50; i++)
            jdbc.update(
                    "INSERT INTO TB_FAVORITE (USER_SEQ,ANNOUNCEMENT_TYPE,HOUSE_MANAGE_NO,PBLANC_NO,NOTE,CHECKLIST,EMAIL_ENABLED,REG_DT) VALUES (?,'apt',?,'N1','',0,FALSE,CURRENT_TIMESTAMP)",
                    account.getUserSeq(),
                    "LIM" + i);
        assertThrows(
                PlannerLimitException.class,
                () -> planner.save(account.getUserSeq(), "apt", "P1", "N1", "", 0, false, null));
        jdbc.update(
                "INSERT INTO TB_ANNOUNCEMENT_OVERRIDE VALUES ('APT','LIM0','N1','Y',NULL,'operator',CURRENT_TIMESTAMP)");
        reloadOverrides();
        try {
            planner.save(account.getUserSeq(), "apt", "P1", "N1", "", 0, false, null);
            assertEquals(50, planner.list(account.getUserSeq()).size(), "숨긴 1건을 뺀 49건 + 새로 저장한 1건");
        } finally {
            jdbc.update("DELETE FROM TB_ANNOUNCEMENT_OVERRIDE");
            reloadOverrides();
        }
    }

    @Test
    void favoriteDeleteValidatesPathLikeSave() throws Exception {
        user("delete-check@example.test");
        String auth = token("delete-check@example.test");
        mvc.perform(delete("/api/v1/me/favorites/house/P1/N1").header("Authorization", auth))
                .andExpect(status().isBadRequest());
        mvc.perform(delete("/api/v1/me/favorites/apt/P1/" + "N".repeat(41)).header("Authorization", auth))
                .andExpect(status().isBadRequest());
        mvc.perform(delete("/api/v1/me/favorites/apt/P1/N1").header("Authorization", auth))
                .andExpect(status().isOk());
    }

    @Test
    void calendarFeedIsPrivateRotatableAndStopsForWithdrawnAccounts() throws Exception {
        UserEntity owner = user("feed@example.test");
        String auth = token("feed@example.test");
        mvc.perform(get("/api/v1/me/calendar-feed")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/me/calendar-feed").header("Authorization", auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.subscribed").value(false));
        mvc.perform(post("/api/v1/me/favorites/apt/P1/N1")
                        .header("Authorization", auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"note\":\"비공개 메모\",\"checklist\":0,\"emailEnabled\":false}"))
                .andExpect(status().isOk());
        String first = feedToken(mvc.perform(post("/api/v1/me/calendar-feed").header("Authorization", auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.webcalUrl").value(org.hamcrest.Matchers.startsWith("webcal://")))
                .andExpect(jsonPath("$.data.googleUrl")
                        .value(org.hamcrest.Matchers.startsWith(
                                "https://calendar.google.com/calendar/r?cid=webcal%3A%2F%2F")))
                .andReturn()
                .getResponse()
                .getContentAsString());
        String ics = mvc.perform(get("/api/v1/public/calendar/" + first + ".ics"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", org.hamcrest.Matchers.startsWith("text/calendar")))
                .andReturn()
                .getResponse()
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8)
                .replace("\r\n ", "");
        assertTrue(ics.contains("SUMMARY:<운정 테스트> · "), ics);
        assertFalse(ics.contains("비공개 메모"), "메모는 캘린더로 내보내지 않는다");
        assertNotNull(jdbc.queryForObject("SELECT LAST_READ_DT FROM TB_CALENDAR_FEED", java.sql.Timestamp.class));
        String second = feedToken(mvc.perform(post("/api/v1/me/calendar-feed").header("Authorization", auth))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString());
        assertNotEquals(first, second);
        mvc.perform(get("/api/v1/public/calendar/" + first + ".ics")).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/public/calendar/" + second + ".ics")).andExpect(status().isOk());
        mvc.perform(get("/api/v1/public/calendar/short.ics")).andExpect(status().isNotFound());
        owner.setWithdrawalYn("Y");
        users.save(owner);
        mvc.perform(get("/api/v1/public/calendar/" + second + ".ics")).andExpect(status().isNotFound());
        owner.setWithdrawalYn("N");
        users.save(owner);
        mvc.perform(delete("/api/v1/me/calendar-feed").header("Authorization", auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.subscribed").value(false));
        mvc.perform(get("/api/v1/public/calendar/" + second + ".ics")).andExpect(status().isNotFound());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM TB_CALENDAR_FEED", Integer.class));
    }

    @Test
    void livingAreaAndAnnouncementPagesShareTheSameAreaRule() throws Exception {
        java.time.LocalDate today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Seoul"));
        jdbc.update(
                "INSERT INTO TB_APT_LTTOT_PBLANC_DETAIL (HOUSE_MANAGE_NO,PBLANC_NO,HOUSE_NM,HSSPLY_ADRES,RCEPT_BGNDE,RCEPT_ENDDE,PRZWNER_PRESNATN_DE) VALUES ('P2','N2','운정 예정 단지','경기도 파주시 야당동 10',?,?,?)",
                today.plusDays(5).toString(),
                today.plusDays(7).toString(),
                today.plusDays(14).toString());
        jdbc.update(
                "INSERT INTO TB_APT_LTTOT_PBLANC_DETAIL (HOUSE_MANAGE_NO,PBLANC_NO,HOUSE_NM,HSSPLY_ADRES,RCEPT_BGNDE,RCEPT_ENDDE,PRZWNER_PRESNATN_DE) VALUES ('P3','N3','강남 단지','서울특별시 강남구 역삼동 1',?,?,?)",
                today.plusDays(5).toString(),
                today.plusDays(7).toString(),
                today.plusDays(14).toString());
        String area = mvc.perform(get("/api/v1/public/areas/unjeong"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(area.contains("운정 청약 일정"));
        assertTrue(area.contains("/announcements/apt/P2/N2"), "주소의 동 이름으로 생활권 공고를 모은다");
        assertFalse(area.contains("/announcements/apt/P3/N3"));
        assertTrue(
                area.contains("/?area=unjeong&amp;month="
                        + today.plusDays(5).toString().substring(0, 7)),
                "앱 이동 시 가장 이른 접수월을 넘긴다");
        mvc.perform(get("/api/v1/public/areas/unknown")).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/public/areas"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("/areas/dongtan")));
        String detail = mvc.perform(get("/api/v1/public/announcements/apt/P2/N2"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(detail.contains("/areas/unjeong") && detail.contains("운정 생활권"), detail);
        assertTrue(detail.contains("data-app"), "공개 페이지에서 앱으로 갈 때 유입처를 넘길 링크를 표시한다");
        for (String page : java.util.List.of(detail, area)) {
            assertTrue(
                    page.contains("<header class='site'>")
                            && page.contains("<footer class='site-foot'>")
                            && page.contains("/brand/toady-mark.png"),
                    "공개 페이지는 앱과 같은 상단·하단을 쓴다");
            assertTrue(page.indexOf("</header>") < page.indexOf("<nav aria-label='현재 위치'>"), "빵부스러기는 상단 메뉴 아래에 둔다");
            assertFalse(page.contains("#0b6e64"), "예전 청록색을 쓰지 않는다");
        }
        mvc.perform(get("/api/v1/public/sitemaps/areas.xml"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("/areas/gwanggyo")));
    }

    static String html(org.springframework.test.web.servlet.ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
    }

    @Test
    void areaCalendarIsPublicContainsOnlyThatAreaAndHasNoAlarms() throws Exception {
        java.time.LocalDate today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Seoul"));
        jdbc.update(
                "INSERT INTO TB_APT_LTTOT_PBLANC_DETAIL (HOUSE_MANAGE_NO,PBLANC_NO,HOUSE_NM,HSSPLY_ADRES,RCEPT_BGNDE,RCEPT_ENDDE,PRZWNER_PRESNATN_DE) VALUES ('C1','N1','운정 구독 단지','경기도 파주시 와동동 1',?,?,?)",
                today.plusDays(3).toString(),
                today.plusDays(4).toString(),
                today.plusDays(10).toString());
        jdbc.update(
                "INSERT INTO TB_APT_LTTOT_PBLANC_DETAIL (HOUSE_MANAGE_NO,PBLANC_NO,HOUSE_NM,HSSPLY_ADRES,RCEPT_BGNDE,RCEPT_ENDDE,PRZWNER_PRESNATN_DE) VALUES ('C2','N2','동탄 단지','경기도 화성시 청계동 1',?,?,?)",
                today.plusDays(3).toString(),
                today.plusDays(4).toString(),
                today.plusDays(10).toString());
        String ics = html(mvc.perform(get("/api/v1/public/areas/unjeong/calendar.ics"))
                        .andExpect(status().isOk())
                        .andExpect(header().string("Content-Type", org.hamcrest.Matchers.startsWith("text/calendar"))))
                .replace("\r\n ", "");
        assertTrue(ics.contains("X-WR-CALNAME:TOADY 운정 청약") && ics.contains("SUMMARY:운정 구독 단지"), ics);
        assertFalse(ics.contains("동탄 단지"), "다른 생활권 공고는 넣지 않는다");
        assertFalse(ics.contains("BEGIN:VALARM"), "여러 공고가 들어오는 공개 구독에는 알림을 붙이지 않는다");
        mvc.perform(get("/api/v1/public/areas/unknown/calendar.ics")).andExpect(status().isNotFound());
        String page = html(mvc.perform(get("/api/v1/public/areas/unjeong")).andExpect(status().isOk()));
        assertTrue(
                page.contains("webcal://")
                        && page.contains("/calendar/areas/unjeong.ics")
                        && page.contains("calendar.google.com"),
                "생활권 페이지에 구독 버튼을 둔다");
    }

    @Test
    void scoreBenchmarksGroupPublishedScoresByAnnouncementAndArea() throws Exception {
        java.time.LocalDate today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Seoul"));
        jdbc.update(
                "INSERT INTO TB_APT_LTTOT_PBLANC_DETAIL (HOUSE_MANAGE_NO,PBLANC_NO,HOUSE_NM,HSSPLY_ADRES,RCEPT_BGNDE) VALUES ('S1','N1','운정 가점 단지','경기도 파주시 동패동 1',?)",
                today.minusMonths(2).toString());
        jdbc.update(
                "INSERT INTO TB_APT_LTTOT_PBLANC_DETAIL (HOUSE_MANAGE_NO,PBLANC_NO,HOUSE_NM,HSSPLY_ADRES,RCEPT_BGNDE) VALUES ('S2','N2','오래된 단지','경기도 파주시 동패동 2',?)",
                today.minusYears(4).toString().replace("-", ""));
        jdbc.update(
                "INSERT INTO TB_APT_LTTOT_PBLANC_SCORE (HOUSE_MANAGE_NO,PBLANC_NO,MODEL_NO,RESIDE_SECD,LWET_SCORE,TOP_SCORE) VALUES ('S1','N1','01','01','52','69'),('S1','N1','02','01','47','74'),('S1','N1','03','02','-','0'),('S2','N2','01','01','30','40')");
        String body = html(mvc.perform(get("/api/v1/public/score-benchmarks")).andExpect(status().isOk()));
        var tree = json.readTree(body);
        var unjeong = java.util.stream.StreamSupport.stream(tree.path("areas").spliterator(), false)
                .filter(a -> a.path("slug").asText().equals("unjeong"))
                .findFirst()
                .orElseThrow();
        assertEquals(1, unjeong.path("items").size(), "3년보다 오래된 공고는 빼고 공고별로 한 줄로 모은다");
        assertEquals(47.0, unjeong.path("items").get(0).path("low").asDouble());
        assertEquals(74.0, unjeong.path("items").get(0).path("high").asDouble());
        assertEquals("apt/S1/N1", tree.path("recent").get(0).path("id").asText());
        var found = json.readTree(html(mvc.perform(get("/api/v1/public/score-benchmarks/search")
                        .param("sido", "경기")
                        .param("district", "파주시"))
                .andExpect(status().isOk())));
        assertEquals("경기 파주시", found.path("scope").asText());
        assertEquals(0, found.path("years").asInt(), "최근 3년 1건뿐이라 전체 기간으로 넓힌다");
        assertEquals(2, found.path("total").asInt());
        var regions = json.readTree(
                html(mvc.perform(get("/api/v1/public/score-benchmarks/regions")).andExpect(status().isOk())));
        assertEquals("경기", regions.get(0).path("sido").asText());
        assertEquals("파주시", regions.get(0).path("districts").get(0).path("name").asText());
        assertEquals(2, regions.get(0).path("districts").get(0).path("count").asInt(), "years가 없으면 전체 기간 건수");
        var recentRegions = json.readTree(
                html(mvc.perform(get("/api/v1/public/score-benchmarks/regions").param("years", "3"))
                        .andExpect(status().isOk())));
        assertEquals(
                1, recentRegions.get(0).path("districts").get(0).path("count").asInt(), "드롭다운 숫자도 검색과 같은 최근 3년 기준");
        var recentFound = json.readTree(html(mvc.perform(get("/api/v1/public/score-benchmarks/search")
                        .param("sido", "경기")
                        .param("district", "파주시")
                        .param("years", "3"))
                .andExpect(status().isOk())));
        assertEquals(3, recentFound.path("requestedYears").asInt());
        com.toady.web.app.planner.PublicPagesCache.clear(benchmarks);
        com.toady.web.app.planner.PublicPagesCache.clear();
        String area = html(mvc.perform(get("/api/v1/public/areas/unjeong")).andExpect(status().isOk()));
        assertTrue(
                area.contains("운정 최근 공개 당첨가점")
                        && area.contains("최저 47점 · 최고 74점")
                        && area.contains("/announcements/apt/S1/N1'"),
                area);
    }

    @Test
    void eligibilityFeedListsActiveAnnouncementsWithSupplyConditions() throws Exception {
        java.time.LocalDate today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Seoul"));
        jdbc.update("DELETE FROM TB_APT_LTTOT_PBLANC_DETAIL");
        jdbc.update("DELETE FROM TB_APT_LTTOT_PBLANC_MDL");
        jdbc.update(
                "INSERT INTO TB_APT_LTTOT_PBLANC_DETAIL (HOUSE_MANAGE_NO,PBLANC_NO,HOUSE_NM,HSSPLY_ADRES,SUBSCRPT_AREA_CODE_NM,HOUSE_DTL_SECD_NM,SPECLT_RDN_EARTH_AT,MDAT_TRGET_AREA_SECD,RCEPT_BGNDE,RCEPT_ENDDE,GNRL_RNK1_ETC_AREA_RCPTDE,CNTRCT_CNCLS_BGNDE,MVN_PREARNGE_YM) VALUES ('E1','N1','자격 단지','서울특별시 강동구 1','서울','민영','Y','N',?,?,?,?,'202906')",
                today.minusDays(1).toString().replace("-", ""),
                today.plusDays(2).toString(),
                today.toString(),
                today.plusMonths(2).toString());
        jdbc.update(
                "INSERT INTO TB_APT_LTTOT_PBLANC_DETAIL (HOUSE_MANAGE_NO,PBLANC_NO,HOUSE_NM,HSSPLY_ADRES,RCEPT_BGNDE,RCEPT_ENDDE) VALUES ('E2','N2','지난 단지','서울특별시 강동구 2',?,?)",
                today.minusDays(30).toString(),
                today.minusDays(28).toString());
        jdbc.update(
                "INSERT INTO TB_APT_LTTOT_PBLANC_MDL (HOUSE_MANAGE_NO,PBLANC_NO,MODEL_NO,HOUSE_TY,SUPLY_HSHLDCO,SPSPLY_HSHLDCO,NWWDS_HSHLDCO,LFE_FRST_HSHLDCO,MNYCH_HSHLDCO,LTTOT_TOP_AMOUNT) VALUES ('E1','N1','01','084.9500A','10','5','3','2','0','95,000'),('E1','N1','02','059.9800','7','4','1','1','2','-')");
        jdbc.update(
                "INSERT INTO TB_REMNDR_LTTOT_PBLANC_DETAIL (HOUSE_MANAGE_NO,PBLANC_NO,HOUSE_NM,HSSPLY_ADRES,SUBSCRPT_RCEPT_BGNDE,SUBSCRPT_RCEPT_ENDDE) VALUES ('R9','N9','줍줍 예정','경기도 화성시 1',?,?)",
                today.plusDays(3).toString(),
                today.plusDays(3).toString());
        var body = json.readTree(html(
                mvc.perform(get("/api/v1/public/eligibility/announcements")).andExpect(status().isOk())));
        var items = body.path("items");
        assertEquals(2, items.size(), items.toString());
        var apt = items.get(0);
        assertEquals("apt/E1/N1", apt.path("id").asText());
        assertEquals("OPEN", apt.path("status").asText());
        assertEquals(today.minusDays(1).toString(), apt.path("start").asText(), "압축 날짜도 ISO로 맞춘다");
        assertTrue(apt.path("speculative").asBoolean());
        assertFalse(apt.path("adjusted").asBoolean());
        assertFalse(apt.path("national").asBoolean());
        assertEquals("서울", apt.path("region").asText());
        assertEquals(4, apt.path("special").path("newlywed").asInt());
        assertEquals(2, apt.path("special").path("multiChild").asInt());
        assertEquals(95000, apt.path("units").get(0).path("amountManwon").asInt());
        assertEquals(84.95, apt.path("units").get(0).path("area").asDouble(), 0.001);
        assertTrue(apt.path("units").get(1).path("amountManwon").isNull(), "금액이 없는 주택형은 비워 둔다");
        assertEquals("2029-06", apt.path("moveIn").asText());
        var remaining = items.get(1);
        assertEquals("remaining/R9/N9", remaining.path("id").asText());
        assertEquals("UPCOMING", remaining.path("status").asText());
    }

    @Test
    void faqPageServesQuestionsWithStructuredData() throws Exception {
        String html = html(mvc.perform(get("/api/v1/public/faq")).andExpect(status().isOk()));
        assertTrue(html.contains("<h1>청약, 이것부터 확인하세요</h1>") && html.contains("<details id='deposit'>"), html);
        assertTrue(html.contains("/faq'>자주 묻는 질문</a>"), "공개 페이지 공통 꼬리말에 FAQ 링크가 있다");
        assertTrue(
                html.contains("<a data-app href='") && html.contains("/score'>가점 계산기</a>"), "답 안의 앱 화면 링크는 유입처를 넘긴다");
        assertTrue(
                html.contains("href='https://www.applyhome.co.kr'") && html.contains("rel='noopener noreferrer'"),
                "외부 링크는 청약홈만 새 창으로 연다");
        assertFalse(html.contains("[가점 계산기]"), "링크 표기는 화면에 남기지 않는다");
        int start =
                html.indexOf("<script type='application/ld+json'>") + "<script type='application/ld+json'>".length();
        var ld = json.readTree(html.substring(start, html.indexOf("</script>", start)));
        assertEquals("FAQPage", ld.path("@type").asText());
        assertEquals(
                com.toady.web.app.planner.PublicFaqPageAccess.count(),
                ld.path("mainEntity").size());
        assertFalse(ld.toString().contains("](/"), "구조화 데이터에는 링크 표기 없이 문장만 넣는다");
        assertTrue(
                html.contains("<link rel='canonical' href='") && html.contains("/help/faq'>"),
                "검색용 서버 HTML의 대표 주소는 /help/faq");
        String sitemap =
                html(mvc.perform(get("/api/v1/public/sitemaps/areas.xml")).andExpect(status().isOk()));
        assertTrue(sitemap.contains("/help/faq</loc>") && sitemap.contains("/match</loc>"), sitemap);
        assertTrue(sitemap.contains("<url><loc>http") && sitemap.indexOf("/</loc>") > 0, "홈 주소도 사이트맵에 넣는다");
        // 앱 화면(/faq)은 같은 문장을 JSON으로 받는다.
        var items =
                json.readTree(html(mvc.perform(get("/api/v1/public/faq-items")).andExpect(status().isOk())));
        assertEquals(
                com.toady.web.app.planner.PublicFaqPageAccess.count(),
                java.util.stream.StreamSupport.stream(items.spliterator(), false)
                        .mapToInt(group -> group.path("items").size())
                        .sum());
        assertEquals("basics", items.get(0).path("id").asText());
        assertFalse(items.get(0).path("items").get(0).path("question").asText().isBlank());
    }

    @Test
    void applyTodayFollowsRankDaysAndCalendarCanAskForOverlappingPeriods() throws Exception {
        java.time.LocalDate today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Seoul"));
        // 1순위는 어제, 2순위는 닷새 뒤: 접수 기간 중(OPEN)이지만 오늘은 신청일이 아니다.
        jdbc.update(
                "INSERT INTO TB_APT_LTTOT_PBLANC_DETAIL (HOUSE_MANAGE_NO,PBLANC_NO,HOUSE_NM,HSSPLY_ADRES,RCEPT_BGNDE,RCEPT_ENDDE,GNRL_RNK1_CRSPAREA_RCPTDE,GNRL_RNK2_CRSPAREA_RCPTDE) VALUES ('GAP1','N1','순위 사이 단지','경기도 안산시 1',?,?,?,?)",
                today.minusDays(1).toString(),
                today.plusDays(5).toString(),
                today.minusDays(1).toString(),
                today.plusDays(5).toString());
        // 열흘 전에 시작해 내일까지 접수하는 무순위: 오늘도 신청할 수 있다.
        jdbc.update(
                "INSERT INTO TB_REMNDR_LTTOT_PBLANC_DETAIL (HOUSE_MANAGE_NO,PBLANC_NO,HOUSE_NM,HSSPLY_ADRES,SUBSCRPT_RCEPT_BGNDE,SUBSCRPT_RCEPT_ENDDE) VALUES ('LONG1','N1','긴 무순위 단지','서울특별시 강동구 2',?,?)",
                today.minusDays(10).toString(),
                today.plusDays(1).toString());
        // 300일 전에 시작해 사흘 뒤까지 접수하는 공고는 '오늘 접수'에도 들어가고(예전 120일 한도에서는 빠졌다),
        // 500일 전에 시작했는데 종료일이 99991231로 들어온 공고는 400일 한도 밖이라 조회하지 않는다.
        jdbc.update(
                "INSERT INTO TB_REMNDR_LTTOT_PBLANC_DETAIL (HOUSE_MANAGE_NO,PBLANC_NO,HOUSE_NM,HSSPLY_ADRES,SUBSCRPT_RCEPT_BGNDE,SUBSCRPT_RCEPT_ENDDE) VALUES ('OLD300','N1','오래 접수하는 단지','서울특별시 강동구 3',?,?)",
                today.minusDays(300).toString(),
                today.plusDays(3).toString());
        jdbc.update(
                "INSERT INTO TB_REMNDR_LTTOT_PBLANC_DETAIL (HOUSE_MANAGE_NO,PBLANC_NO,HOUSE_NM,HSSPLY_ADRES,SUBSCRPT_RCEPT_BGNDE,SUBSCRPT_RCEPT_ENDDE) VALUES ('ANCIENT1','N1','종료일 오류 단지','서울특별시 강동구 4',?,'99991231')",
                today.minusDays(500).toString());
        com.toady.web.app.planner.PublicPagesCache.clear();
        var summary = json.readTree(
                html(mvc.perform(get("/api/v1/public/weekly-summary")).andExpect(status().isOk())));
        var byId = new java.util.HashMap<String, com.fasterxml.jackson.databind.JsonNode>();
        summary.path("current").forEach(item -> byId.put(item.path("id").asText(), item));
        var gap = byId.get("apt/GAP1/N1");
        assertNotNull(gap, summary.toString());
        assertEquals("OPEN", gap.path("status").asText(), "접수중 뱃지 기준(접수 기간)은 그대로다");
        assertFalse(gap.path("applyToday").asBoolean(), "순위 접수일 사이에는 오늘 신청할 수 없다");
        assertEquals(today.plusDays(5).toString(), gap.path("nextApplyDay").asText());
        assertTrue(byId.get("remaining/LONG1/N1").path("applyToday").asBoolean());
        assertTrue(byId.get("remaining/OLD300/N1").path("applyToday").asBoolean(), "400일 안에 시작한 접수 중 공고는 오늘 접수에 들어간다");
        assertFalse(byId.containsKey("remaining/ANCIENT1/N1"), "400일보다 먼저 시작한 공고는 종료일이 남아 있어도 넣지 않는다");
        // 달력 조회: 기본은 접수 시작일 기준, overlap=true면 접수 기간이 조회 범위와 겹치는 공고도 준다(지난달 시작 공고가 이번 달 칸에 보이게).
        String from = today.toString(), to = today.plusDays(20).toString();
        String byStart = html(mvc.perform(get("/api/v1/announcements")
                        .param("startDate", from)
                        .param("endDate", to)
                        .param("size", "100"))
                .andExpect(status().isOk()));
        String overlapping = html(mvc.perform(get("/api/v1/announcements")
                        .param("startDate", from)
                        .param("endDate", to)
                        .param("size", "100")
                        .param("overlap", "true"))
                .andExpect(status().isOk()));
        assertFalse(byStart.contains("LONG1"), byStart);
        assertTrue(
                overlapping.contains("LONG1") && overlapping.contains("GAP1") && overlapping.contains("OLD300"),
                overlapping);
        assertFalse(overlapping.contains("ANCIENT1"), "기간 겹침 조회도 시작일을 400일까지만 거슬러 올라간다");
        assertTrue(overlapping.contains("spsplyRceptBgnde"), "목록에 특별공급 접수일을 함께 준다");
    }

    @Test
    void unrankedAndWeeklyPagesAreGeneratedFromAnnouncements() throws Exception {
        java.time.LocalDate today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Seoul"));
        jdbc.update(
                "INSERT INTO TB_REMNDR_LTTOT_PBLANC_DETAIL (HOUSE_MANAGE_NO,PBLANC_NO,HOUSE_NM,HSSPLY_ADRES,SUBSCRPT_RCEPT_BGNDE,SUBSCRPT_RCEPT_ENDDE) VALUES ('R1','N1','<줍줍 단지>','서울특별시 강동구 1',?,?)",
                today.toString(),
                today.plusDays(1).toString());
        jdbc.update(
                "INSERT INTO TB_APT_LTTOT_PBLANC_DETAIL (HOUSE_MANAGE_NO,PBLANC_NO,HOUSE_NM,HSSPLY_ADRES,RCEPT_BGNDE,RCEPT_ENDDE,PRZWNER_PRESNATN_DE) VALUES ('W1','N1','이번주 발표 단지','서울특별시 송파구 1',?,?,?)",
                today.minusDays(20).toString(),
                today.minusDays(18).toString(),
                today.toString());
        String unranked = html(mvc.perform(get("/api/v1/public/zupzup")).andExpect(status().isOk()));
        assertTrue(unranked.contains("무순위·줍줍 청약 일정") && unranked.contains("/announcements/remaining/R1/N1"), unranked);
        assertTrue(unranked.contains("&lt;줍줍 단지&gt;") && !unranked.contains("<줍줍 단지>"), "단지명은 이스케이프한다");
        assertFalse(unranked.contains("이번주 발표 단지"), "무순위 페이지에는 일반 아파트 공고를 넣지 않는다");
        assertTrue(unranked.contains("/match/zupzup"));
        String weekly = html(mvc.perform(get("/api/v1/public/weekly")).andExpect(status().isOk()));
        assertTrue(weekly.contains("이번 주 청약 일정") && weekly.contains("/announcements/remaining/R1/N1"), weekly);
        assertTrue(
                weekly.contains("aria-current='page' href='http")
                        && weekly.contains("/weekly'>이번 주</a>")
                        && unranked.contains("/zupzup'>무순위</a>"),
                "상단 메뉴에 지금 페이지를 표시한다");
        assertTrue(weekly.contains("/announcements/apt/W1/N1?tabType=rate"), "이번 주 발표 공고는 경쟁률 탭으로 연결한다");
        // 이번 주에 마감된 공고가 12건을 넘어도 접수 건수를 자르지 않는다(생활권 페이지의 최근 마감 12건 제한과 별개).
        java.time.LocalDate monday =
                today.with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY));
        for (int i = 0; i < 15; i++)
            jdbc.update(
                    "INSERT INTO TB_APT_LTTOT_PBLANC_DETAIL (HOUSE_MANAGE_NO,PBLANC_NO,HOUSE_NM,HSSPLY_ADRES,RCEPT_BGNDE,RCEPT_ENDDE) VALUES (?,?,?,?,?,?)",
                    "K" + i,
                    "N1",
                    "주간 단지 " + i,
                    "서울특별시 강서구 " + i,
                    monday.minusDays(60).toString(),
                    monday.toString());
        com.toady.web.app.planner.PublicPagesCache.clear();
        String many = html(mvc.perform(get("/api/v1/public/weekly")).andExpect(status().isOk()));
        for (int i = 0; i < 15; i++)
            assertTrue(many.contains("/announcements/apt/K" + i + "/N1"), "60일 전에 시작해 이번 주까지 접수하는 공고도 모두 넣는다: K" + i);
        // 앱 안 '이번 주 청약' 화면은 같은 기준의 JSON을 쓴다.
        var summary = json.readTree(
                html(mvc.perform(get("/api/v1/public/weekly-summary")).andExpect(status().isOk())));
        assertEquals(monday.toString(), summary.path("monday").asText());
        var ids = new java.util.ArrayList<String>();
        summary.path("current").forEach(item -> ids.add(item.path("id").asText()));
        assertTrue(ids.contains("remaining/R1/N1") && ids.contains("apt/K0/N1"), ids.toString());
        // 큰 숫자는 접수 중·예정, 전체 일정은 상태별로 나눈다. 앱(counts)과 HTML이 같은 weeklyData에서 센다.
        var counts = summary.path("counts");
        assertEquals(ids.size(), counts.path("total").asInt());
        assertEquals(
                counts.path("total").asInt(),
                counts.path("open").asInt()
                        + counts.path("upcoming").asInt()
                        + counts.path("closed").asInt());
        assertTrue(counts.path("open").asInt() >= 1, "오늘 시작한 무순위는 접수 중");
        int activeCount = counts.path("open").asInt() + counts.path("upcoming").asInt();
        assertTrue(
                many.contains("<strong>" + activeCount + "</strong><span>접수 중·예정</span>")
                        && many.contains("이번 주 일정 " + ids.size() + "건 · 접수 중 "
                                + counts.path("open").asInt()),
                many);
        // '오늘 접수'는 접수 기간이 아니라 그날 신청할 수 있는지(applyToday)로 센다. 무순위는 기간 내내, APT는 순위 접수일에만.
        summary.path("current").forEach(item -> {
            if (item.path("id").asText().equals("remaining/R1/N1")) {
                assertTrue(item.path("applyToday").asBoolean());
                assertEquals(today.toString(), item.path("nextApplyDay").asText());
            }
        });
        // 같은 날 발표하는 다른 공고(P1, 발표 오늘)가 있어 순서가 아니라 W1을 찾아 본다.
        var winnerW1 = java.util.stream.StreamSupport.stream(
                        summary.path("winners").spliterator(), false)
                .filter(w -> w.path("id").asText().equals("apt/W1/N1"))
                .findFirst()
                .orElseThrow();
        assertEquals(today.toString(), winnerW1.path("date").asText());
        // 앱 '지역별 청약'은 전국 접수 중·예정 공고를 받아 화면에서 지역으로 묶는다(마감 공고는 넣지 않는다).
        var active = json.readTree(
                html(mvc.perform(get("/api/v1/public/active-announcements")).andExpect(status().isOk())));
        var activeIds = new java.util.ArrayList<String>();
        active.forEach(item -> activeIds.add(item.path("id").asText()));
        assertTrue(activeIds.contains("remaining/R1/N1") && !activeIds.contains("apt/W1/N1"), activeIds.toString());
        assertTrue(active.get(0).has("address") && active.get(0).has("region"));
        var areas = json.readTree(
                html(mvc.perform(get("/api/v1/public/area-summaries")).andExpect(status().isOk())));
        assertEquals(com.toady.web.app.planner.LivingAreas.all().size(), areas.size());
        assertEquals("unjeong", areas.get(0).path("slug").asText());
        assertTrue(areas.get(0).has("open") && areas.get(0).has("upcoming"));
        String sitemap =
                html(mvc.perform(get("/api/v1/public/sitemaps/areas.xml")).andExpect(status().isOk()));
        assertTrue(sitemap.contains("/zupzup") && sitemap.contains("/weekly") && sitemap.contains("/score"));
        assertFalse(sitemap.contains("/match/zupzup"), "같은 내용의 앱 주소는 사이트맵에 따로 넣지 않는다");
    }

    void apt(
            String house,
            String name,
            String address,
            java.time.LocalDate start,
            java.time.LocalDate end,
            java.time.LocalDate winner) {
        jdbc.update(
                "INSERT INTO TB_APT_LTTOT_PBLANC_DETAIL (HOUSE_MANAGE_NO,PBLANC_NO,HOUSE_NM,HSSPLY_ADRES,RCEPT_BGNDE,RCEPT_ENDDE,PRZWNER_PRESNATN_DE,RCRIT_PBLANC_DE) VALUES (?,?,?,?,?,?,?,?)",
                house,
                "N1",
                name,
                address,
                start.toString(),
                end.toString(),
                winner == null ? null : winner.toString(),
                start.minusDays(7).toString());
    }

    static String enc(String value) {
        return java.net.URLEncoder.encode(value, java.nio.charset.StandardCharsets.UTF_8);
    }

    @Test
    void regionHubsLinkRecentAnnouncementsAndAnnouncementPagesLinkBack() throws Exception {
        java.time.LocalDate today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Seoul"));
        apt("H1", "파주 예정 단지", "경기도 파주시 야당동 10", today.plusDays(5), today.plusDays(7), today.plusDays(14));
        apt("H2", "파주 지난 단지", "경기도 파주시 문산읍 1", today.minusDays(40), today.minusDays(38), today.minusDays(30));
        apt("H3", "강남 예정 단지", "서울특별시 강남구 역삼동 1", today.plusDays(5), today.plusDays(7), today.plusDays(14));
        // 시·도 없이 시로 시작하는 주소는 공급지역명으로 시·도를 정한다(경기 광주시 ≠ 광주광역시).
        jdbc.update(
                "INSERT INTO TB_APT_LTTOT_PBLANC_DETAIL (HOUSE_MANAGE_NO,PBLANC_NO,HOUSE_NM,HSSPLY_ADRES,SUBSCRPT_AREA_CODE_NM,RCEPT_BGNDE,RCEPT_ENDDE) VALUES ('H4','N1','오포 단지','광주시 오포읍 1','경기',?,?)",
                today.plusDays(3).toString(),
                today.plusDays(4).toString());
        for (int i = 0; i < 25; i++)
            apt("S" + i, "강서 지난 단지 " + i, "서울특별시 강서구 마곡동 " + i, today.minusDays(30 + i), today.minusDays(29 + i), null);
        com.toady.web.app.planner.PublicPagesCache.clear(announcementIndex);

        String index = html(mvc.perform(get("/api/v1/public/regions")).andExpect(status().isOk()));
        assertTrue(
                index.contains("/regions/" + enc("경기도") + "'")
                        && index.contains("/regions/" + enc("경기도") + "/" + enc("파주시") + "'"),
                index);
        assertTrue(
                index.contains("/regions/" + enc("경기도") + "/" + enc("광주시"))
                        && !index.contains("/regions/" + enc("광주광역시")),
                "경기 광주시를 광주광역시로 보지 않는다");
        assertTrue(
                index.contains("경기도 청약</a> <span class='muted'>접수 중 ") && index.contains("· 최근 1년 "),
                "앱 지역 카드와 같은 접수 중·예정 숫자를 앞에 두고 1년 건수는 이름을 붙인다");
        assertTrue(index.contains("\"BreadcrumbList\"") && index.contains("\"ItemList\""));

        String paju = html(mvc.perform(get("/api/v1/public/regions/{sido}/{district}", "경기도", "파주시"))
                .andExpect(status().isOk()));
        assertTrue(
                paju.contains("/announcements/apt/H1/N1")
                        && paju.contains("/announcements/apt/H2/N1")
                        && paju.contains("/announcements/apt/P1/N1"),
                paju);
        assertFalse(
                paju.contains("/announcements/apt/H3/N1") || paju.contains("/announcements/apt/H4/N1"),
                "다른 지역 공고는 넣지 않는다");
        assertTrue(paju.contains("<title>경기도 파주시 청약 일정·분양 공고 · 접수 중·예정 1건 · TOADY</title>"), paju);
        assertTrue(paju.contains(
                "rel='canonical' href='https://www.toady.co.kr/regions/" + enc("경기도") + "/" + enc("파주시") + "'"));
        assertTrue(
                paju.indexOf("/announcements/apt/H1/N1") < paju.indexOf("/announcements/apt/H2/N1"),
                "접수 예정 공고를 지난 공고보다 먼저");
        assertTrue(
                paju.contains("/?search=" + enc("경기도").replace("+", "%20") + "%20" + enc("파주시")), "앱 캘린더 지역 검색으로 잇는다");
        assertTrue(paju.contains("\"BreadcrumbList\"") && paju.contains("\"ItemList\""));
        mvc.perform(get("/api/v1/public/regions/{sido}/{district}", "경기", "파주시"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/public/regions/{sido}/{district}", "경기도", "없는시"))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/public/regions/{sido}", "없는도")).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/public/regions/{sido}/{district}", "경기도", "파주시")
                        .param("page", "2"))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/public/regions/{sido}/{district}", "경기도", "파주시")
                        .param("page", "x"))
                .andExpect(status().isNotFound());
        // 지난 공고는 20건씩 최신순으로 나눈다.
        String gangseo = html(mvc.perform(get("/api/v1/public/regions/{sido}/{district}", "서울특별시", "강서구"))
                .andExpect(status().isOk()));
        assertTrue(
                gangseo.contains("/announcements/apt/S0/N1")
                        && !gangseo.contains("/announcements/apt/S24/N1")
                        && gangseo.contains("rel='next'"),
                gangseo);
        String second = html(mvc.perform(get("/api/v1/public/regions/{sido}/{district}", "서울특별시", "강서구")
                        .param("page", "2"))
                .andExpect(status().isOk()));
        assertTrue(
                second.contains("/announcements/apt/S24/N1")
                        && second.contains("rel='prev'")
                        && second.contains("?page=2'"),
                second);
        mvc.perform(get("/api/v1/public/regions/{sido}/{district}", "서울특별시", "강서구")
                        .param("page", "3"))
                .andExpect(status().isNotFound());
        String seoul =
                html(mvc.perform(get("/api/v1/public/regions/{sido}", "서울특별시")).andExpect(status().isOk()));
        assertTrue(seoul.contains("/regions/" + enc("서울특별시") + "/" + enc("강남구"))
                && seoul.contains("/announcements/apt/H3/N1"));
        // 생활권 목록에서도 지역 페이지로 이어진다.
        assertTrue(html(mvc.perform(get("/api/v1/public/areas"))).contains("/regions/" + enc("경기도")));

        String detail =
                html(mvc.perform(get("/api/v1/public/announcements/apt/H1/N1")).andExpect(status().isOk()));
        assertTrue(
                detail.contains(
                        "<a href='https://www.toady.co.kr/regions/" + enc("경기도") + "/" + enc("파주시") + "'>파주시</a>"),
                "빵부스러기에 시·군·구");
        assertTrue(
                detail.contains("같은 시·군·구의 다른 공고")
                        && detail.contains("/announcements/apt/H2/N1")
                        && detail.contains("/announcements/apt/P1/N1"),
                detail);
        assertFalse(detail.contains("/announcements/apt/H3/N1"));
        assertTrue(detail.contains("\"BreadcrumbList\""));
        assertFalse(detail.contains("subscriptSeq"), "앱 링크도 공고 대표 주소를 쓴다");
        assertTrue(detail.contains("data-app href='https://www.toady.co.kr/announcements/apt/H1/N1'"), detail);

        String sitemap =
                html(mvc.perform(get("/api/v1/public/sitemaps/regions.xml")).andExpect(status().isOk()));
        assertTrue(sitemap.contains("/regions/" + enc("경기도") + "/" + enc("파주시") + "</loc>"), sitemap);
        assertTrue(
                html(mvc.perform(get("/api/v1/public/sitemaps/apt/0.xml"))).contains("<lastmod>"), "공고 사이트맵에 lastmod");
    }

    @Test
    void publishedResultsTargetResultSearchesWithPerHouseTypeTable() throws Exception {
        jdbc.update(
                "INSERT INTO TB_APT_LTTOT_PBLANC_CMPET (HOUSE_MANAGE_NO,PBLANC_NO,MODEL_NO,SUBSCRPT_RANK_CODE,RESIDE_SECD,HOUSE_TY,SUPLY_HSHLDCO,REQ_CNT,CMPET_RATE) VALUES "
                        + "('P1','N1','01','1','01','084.9800A','120','1,500','12.5'),('P1','N1','01','1','03','084.9800A','120','300','30.1'),('P1','N1','02','1','01','059.9900B','40','10','(△2)'),('P1','N1','01','2','01','084.9800A','120','9','80')");
        jdbc.update(
                "INSERT INTO TB_APT_LTTOT_PBLANC_SCORE (HOUSE_MANAGE_NO,PBLANC_NO,MODEL_NO,RESIDE_SECD,HOUSE_TY,LWET_SCORE,TOP_SCORE) VALUES ('P1','N1','01','01','084.9800A','48','69')");
        String detail =
                html(mvc.perform(get("/api/v1/public/announcements/apt/P1/N1")).andExpect(status().isOk()));
        assertTrue(detail.contains("<title>&lt;운정 테스트&gt; 청약 경쟁률·당첨가점 결과 · TOADY</title>"), detail);
        assertTrue(detail.contains("content='1순위 최고 30.1 대 1 · 당첨가점 최저 48점 · 최고 69점 · "), "검색 설명 앞에 결과");
        assertTrue(
                detail.contains("주택형별 1순위 경쟁률·당첨가점")
                        && detail.contains(
                                "<th scope='row'>084.9800A</th><td>120세대</td><td>1,800건</td><td>30.1 : 1</td><td>48~69점</td>"),
                detail);
        assertTrue(
                detail.contains("<th scope='row'>059.9900B</th><td>40세대</td><td>10건</td><td>미달</td><td>-</td>"),
                "전부 미달 표기면 미달");
    }

    @Test
    void botHomeScoreAndMatchPagesHaveTheirOwnTitlesAndAnnouncementLinks() throws Exception {
        java.time.LocalDate today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Seoul"));
        apt("WK", "이번주 접수 단지", "인천광역시 서구 불로동 1", today, today.plusDays(1), today.plusDays(8));
        com.toady.web.app.planner.PublicPagesCache.clear(announcementIndex);
        String home = html(mvc.perform(get("/api/v1/public/home")).andExpect(status().isOk()));
        assertTrue(
                home.contains("/announcements/apt/WK/N1")
                        && home.contains("rel='canonical' href='https://www.toady.co.kr/'"),
                home);
        for (String link :
                List.of("/regions'", "/weekly'", "/zupzup'", "/areas'", "/help/faq'", "/regions/" + enc("인천광역시")))
            assertTrue(home.contains("https://www.toady.co.kr" + link), link);
        assertTrue(home.contains("\"SearchAction\""));
        String score = html(mvc.perform(get("/api/v1/public/score")).andExpect(status().isOk()));
        String match = html(mvc.perform(get("/api/v1/public/match")).andExpect(status().isOk()));
        assertTrue(score.contains("rel='canonical' href='https://www.toady.co.kr/score'")
                && score.contains("<h1>청약 가점 계산기</h1>"));
        assertTrue(match.contains("rel='canonical' href='https://www.toady.co.kr/match'")
                && match.contains("/announcements/apt/WK/N1"));
        java.util.Set<String> titles = new java.util.HashSet<>();
        for (String page : List.of(home, score, match))
            titles.add(page.substring(page.indexOf("<title>"), page.indexOf("</title>")));
        assertEquals(3, titles.size(), "주소마다 다른 제목");
    }

    @Test
    void livingAreaWithoutActiveAnnouncementsDescribesRecentClosings() throws Exception {
        java.time.LocalDate today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Seoul"));
        jdbc.update("DELETE FROM TB_APT_LTTOT_PBLANC_DETAIL");
        apt("D1", "동탄 마감 단지", "경기도 화성시 청계동 1", today.minusDays(20), today.minusDays(18), today.minusDays(10));
        String page = html(mvc.perform(get("/api/v1/public/areas/dongtan")).andExpect(status().isOk()));
        assertFalse(page.contains("접수 중 0건"), "진행 공고가 없으면 0건으로 알리지 않는다");
        assertTrue(page.contains("최근 6개월 마감 1건 · 최근 동탄 마감 단지"), page);
    }

    @Test
    void ratePollAcceptsOneChangeableVoteUntilCloseAndRevealsActualBucket() throws Exception {
        java.time.LocalDate today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Seoul"));
        jdbc.update(
                "INSERT INTO TB_APT_LTTOT_PBLANC_DETAIL (HOUSE_MANAGE_NO,PBLANC_NO,HOUSE_NM,HSSPLY_ADRES,RCEPT_BGNDE,RCEPT_ENDDE) VALUES ('V1','N1','투표 단지','서울특별시 송파구 1',?,?)",
                today.toString(),
                today.plusDays(2).toString());
        jdbc.update(
                "INSERT INTO TB_APT_LTTOT_PBLANC_DETAIL (HOUSE_MANAGE_NO,PBLANC_NO,HOUSE_NM,HSSPLY_ADRES,RCEPT_BGNDE,RCEPT_ENDDE) VALUES ('V2','N2','마감 단지','서울특별시 송파구 2',?,?)",
                today.minusDays(9).toString(),
                today.minusDays(7).toString());
        String a = UUID.randomUUID().toString(), b = UUID.randomUUID().toString();
        mvc.perform(get("/api/v1/polls/rate/apt/V1/N1").param("visitorId", a))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.open").value(true))
                .andExpect(jsonPath("$.total").value(0));
        mvc.perform(post("/api/v1/polls/rate/apt/V1/N1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"visitorId\":\"" + a + "\",\"choice\":2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.myChoice").value(2));
        mvc.perform(post("/api/v1/polls/rate/apt/V1/N1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"visitorId\":\"" + a + "\",\"choice\":4}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.counts[4]").value(1))
                .andExpect(jsonPath("$.counts[2]").value(0));
        mvc.perform(post("/api/v1/polls/rate/apt/V1/N1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"visitorId\":\"" + b + "\",\"choice\":6}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/polls/rate/apt/V1/N1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"visitorId\":\"" + b + "\",\"choice\":5}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2));
        mvc.perform(get("/api/v1/polls/rate/apt/V1/N1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.myChoice").doesNotExist());
        mvc.perform(post("/api/v1/polls/rate/apt/V2/N2")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"visitorId\":\"" + a + "\",\"choice\":1}"))
                .andExpect(status().isConflict());
        // 경쟁률이 공개되면 투표를 닫고 실제 구간을 알려 준다.
        jdbc.update(
                "INSERT INTO TB_APT_LTTOT_PBLANC_CMPET (HOUSE_MANAGE_NO,PBLANC_NO,MODEL_NO,SUBSCRPT_RANK_CODE,RESIDE_SECD,CMPET_RATE) VALUES ('V1','N1','01','1','01','45.2'),('V1','N1','02','1','01','(△3)'),('V1','N1','01','2','01','300')");
        mvc.perform(get("/api/v1/polls/rate/apt/V1/N1").param("visitorId", a))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.open").value(false))
                .andExpect(jsonPath("$.actualRate").value(45.2))
                .andExpect(jsonPath("$.actualChoice").value(4))
                .andExpect(jsonPath("$.myChoice").value(4));
        // 1순위가 모두 미달(△)로만 공개되면 숫자 경쟁률이 없어도 투표를 닫고 정답을 '미달'로 보여 준다.
        jdbc.update(
                "INSERT INTO TB_APT_LTTOT_PBLANC_CMPET (HOUSE_MANAGE_NO,PBLANC_NO,MODEL_NO,SUBSCRPT_RANK_CODE,RESIDE_SECD,CMPET_RATE) VALUES ('V2','N2','01','1','01','(△5)')");
        mvc.perform(get("/api/v1/polls/rate/apt/V2/N2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.open").value(false))
                .andExpect(jsonPath("$.actualChoice").value(0))
                .andExpect(jsonPath("$.actualRate").doesNotExist());
        mvc.perform(get("/api/v1/polls/rate/apt/NOPE/N1")).andExpect(status().isNotFound());
    }

    @Test
    void favoriteStageIsKeptWhenOmittedAndIgnoredUntilColumnExists() throws Exception {
        user("stage@example.test");
        String bearer = token("stage@example.test");
        jdbc.execute("ALTER TABLE TB_FAVORITE DROP COLUMN IF EXISTS STAGE");
        // database.sql 16번 적용 전: 단계는 저장하지 않지만 나머지 저장은 그대로 동작한다.
        mvc.perform(post("/api/v1/me/favorites/apt/P1/N1")
                        .header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"note\":\"\",\"checklist\":1,\"emailEnabled\":false,\"stage\":2}"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/me/favorites").header("Authorization", bearer))
                .andExpect(jsonPath("$.data[0].stage").value(0))
                .andExpect(jsonPath("$.data[0].checklist").value(1));
        jdbc.execute("ALTER TABLE TB_FAVORITE ADD COLUMN IF NOT EXISTS STAGE TINYINT NOT NULL DEFAULT 0");
        mvc.perform(post("/api/v1/me/favorites/apt/P1/N1")
                        .header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"note\":\"\",\"checklist\":1,\"emailEnabled\":false,\"stage\":2}"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/me/favorites").header("Authorization", bearer))
                .andExpect(jsonPath("$.data[0].stage").value(2));
        // 단계를 보내지 않는 저장(메모만 수정)은 기존 단계를 지우지 않는다.
        mvc.perform(post("/api/v1/me/favorites/apt/P1/N1")
                        .header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"note\":\"메모\",\"checklist\":1,\"emailEnabled\":false}"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/me/favorites").header("Authorization", bearer))
                .andExpect(jsonPath("$.data[0].stage").value(2))
                .andExpect(jsonPath("$.data[0].note").value("메모"));
        mvc.perform(post("/api/v1/me/favorites/apt/P1/N1")
                        .header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"note\":\"\",\"checklist\":1,\"emailEnabled\":false,\"stage\":6}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void plannerResultsSummarizePublishedRatesAndScores() throws Exception {
        jdbc.update(
                "INSERT INTO TB_APT_LTTOT_PBLANC_CMPET (HOUSE_MANAGE_NO,PBLANC_NO,MODEL_NO,SUBSCRPT_RANK_CODE,RESIDE_SECD,CMPET_RATE) VALUES ('P1','N1','01','1','01','12.5'),('P1','N1','02','1','01','(△2)'),('P1','N1','01','2','01','80')");
        jdbc.update(
                "INSERT INTO TB_APT_LTTOT_PBLANC_SCORE (HOUSE_MANAGE_NO,PBLANC_NO,MODEL_NO,RESIDE_SECD,LWET_SCORE,TOP_SCORE) VALUES ('P1','N1','01','01','48','69'),('P1','N1','02','01','-','0')");
        mvc.perform(post("/api/v1/planner/results")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ids\":[\"apt/P1/N1\",\"apt/NONE/X\",\"remaining/R1/N1\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].id").value("apt/P1/N1"))
                .andExpect(jsonPath("$[0].ratePublished").value(true))
                .andExpect(jsonPath("$[0].topRate").value(12.5))
                .andExpect(jsonPath("$[0].scoreLow").value("48"))
                .andExpect(jsonPath("$[0].scoreHigh").value("69"))
                .andExpect(jsonPath("$[0].scorePublished").value(true))
                .andExpect(jsonPath("$[1].ratePublished").value(false))
                .andExpect(jsonPath("$[1].scorePublished").value(false));
        mvc.perform(post("/api/v1/planner/results")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ids\":[\"../etc\"]}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void favoritesArePrivateValidatedAndUseAuthoritativeSummary() throws Exception {
        user("owner@example.test");
        user("other@example.test");
        String owner = token("owner@example.test"), other = token("other@example.test");
        mvc.perform(post("/api/v1/me/favorites/apt/P1/N1")
                        .header("Authorization", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"note\":\"비공개 조사\",\"checklist\":5,\"emailEnabled\":true}"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/me/favorites").header("Authorization", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].summary.houseNm").value("<운정 테스트>"));
        mvc.perform(get("/api/v1/me/favorites").header("Authorization", other))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));
        mvc.perform(delete("/api/v1/me/favorites/apt/P1/N1").header("Authorization", other))
                .andExpect(status().isOk());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM TB_FAVORITE", Integer.class));
        long ownerId = users.findByUserEmail("owner@example.test").getUserSeq();
        planner.save(ownerId, "apt", "P1", "N1", "비공개 조사", 5, true, null); // 동일 값 재저장도 새 INSERT가 아니다.
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM TB_FAVORITE", Integer.class));
        mvc.perform(post("/api/v1/me/favorites/apt/P1/N1")
                        .header("Authorization", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"note\":\"x\",\"checklist\":32}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/me/favorites/disable-emails").header("Authorization", owner))
                .andExpect(status().isOk());
        assertFalse(jdbc.queryForObject("SELECT EMAIL_ENABLED FROM TB_FAVORITE", Boolean.class));
        mvc.perform(post("/api/v1/me/favorites/apt/P1/N1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"note\":\"x\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void publicRequestsAndAuthenticationErrorsNeverChallengeTheBrowserForBasicCredentials() throws Exception {
        mvc.perform(get("/api/v1/planner/settings").accept(MediaType.ALL))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("WWW-Authenticate"));
        mvc.perform(get("/api/v1/announcements").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("WWW-Authenticate"));
        mvc.perform(get("/api/v1/me/favorites").accept(MediaType.TEXT_HTML))
                .andExpect(status().isUnauthorized())
                .andExpect(header().doesNotExist("WWW-Authenticate"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.resultCode").value("AUTH_REQUIRED"));
        mvc.perform(get("/api/v1/planner/settings").header("Authorization", "Bearer invalid-token"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().doesNotExist("WWW-Authenticate"))
                .andExpect(jsonPath("$.resultCode").value("AUTH_REQUIRED"));
        mvc.perform(get("/api/v1/planner/settings").header("Authorization", "Basic dXNlcjpwYXNz"))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("WWW-Authenticate"));
    }

    @Test
    void livingAreaSearchFindsAddressWithoutDistrictWideFalseMatchAndHtmlIsEscaped() throws Exception {
        jdbc.update(
                "INSERT INTO TB_APT_LTTOT_PBLANC_DETAIL (HOUSE_MANAGE_NO,PBLANC_NO,HOUSE_NM,HSSPLY_ADRES,RCEPT_BGNDE) VALUES ('P2','N2','파주 다른 공고','경기도 파주시 문산읍',?)",
                java.time.LocalDate.now(java.time.ZoneId.of("Asia/Seoul"))
                        .minusDays(8)
                        .toString());
        mvc.perform(get("/api/v1/announcements/suggestions").param("keyword", "운정역"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1));
        mvc.perform(get("/api/v1/announcements").param("keyword", "운정"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1));
        String html = mvc.perform(get("/api/v1/public/announcements/apt/P1/N1"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        mvc.perform(get("/api/v1/public/sitemaps/apt/0.xml")).andExpect(status().isOk());
        mvc.perform(get("/api/v1/public/sitemap.xml")).andExpect(status().isOk());
        mvc.perform(post("/api/v1/planner/summaries")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ids\":[\"apt/P1/N1\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].houseNm").value("<운정 테스트>"));
        mvc.perform(post("/api/v1/planner/summaries")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ids\":[null]}"))
                .andExpect(status().isBadRequest());
        assertTrue(html.contains("&lt;운정 테스트&gt;"));
        assertFalse(html.contains("<운정 테스트>"));
        assertTrue(html.contains("rel='canonical'"));
    }

    @Test
    void allPublicAccountEndpointsRejectInvalidInputWithoutBrowserChallenge() throws Exception {
        for (String path : List.of(
                "/webApi/user/regUser",
                "/webApi/user/login",
                "/webApi/certify/certify-check",
                "/webApi/certify/resend-account-verification",
                "/webApi/certify/find-password-request-certify",
                "/webApi/certify/certify-confrim-and-password-change")) {
            mvc.perform(post(path)
                            .accept(MediaType.TEXT_HTML, MediaType.APPLICATION_JSON)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{}"))
                    .andExpect(status().is4xxClientError())
                    .andExpect(header().doesNotExist("WWW-Authenticate"));
        }
    }

    @Test
    void shareMetadataAndPngDependOnAnnouncementAndSelectedTab() throws Exception {
        String detail = mvc.perform(get("/api/v1/public/announcements/apt/P1/N1"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String rate = mvc.perform(get("/api/v1/public/announcements/apt/P1/N1").param("tabType", "rate"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertTrue(detail.contains("청약 일정·분양 정보"));
        assertTrue(rate.contains("청약 경쟁률"));
        assertTrue(rate.contains("?tabType=rate"));
        assertTrue(rate.contains("twitter:card"));
        assertTrue(rate.contains("summary_large_image"));
        assertTrue(rate.contains("announcement-images/apt/P1/N1.png?tabType=rate&amp;v=2"));
        assertFalse(rate.contains("<운정 테스트>"));
        byte[] image = mvc.perform(
                        get("/api/v1/public/announcement-images/apt/P1/N1.png").param("tabType", "rate"))
                .andExpect(status().isOk())
                .andExpect(content().contentType("image/png"))
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
        var decoded = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(image));
        assertEquals(1200, decoded.getWidth());
        assertEquals(630, decoded.getHeight());
        mvc.perform(get("/api/v1/public/announcement-images/apt/missing/missing.png"))
                .andExpect(status().isNotFound());
        String unknown = mvc.perform(
                        get("/api/v1/public/announcements/apt/P1/N1").param("tabType", "<script>oops</script>"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertFalse(unknown.contains("oops"));
    }

    @Test
    void sharedCompetitionMetadataAndImageIncludeOnlyPublishedScoreRange() throws Exception {
        byte[] before = mvc.perform(
                        get("/api/v1/public/announcement-images/apt/P1/N1.png").param("tabType", "rate"))
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
        jdbc.update(
                "INSERT INTO TB_APT_LTTOT_PBLANC_SCORE (HOUSE_MANAGE_NO,PBLANC_NO,MODEL_NO,RESIDE_SECD,LWET_SCORE,TOP_SCORE,AVRG_SCORE) VALUES ('P1','N1','01','01','56','74','65')");
        String html = mvc.perform(get("/api/v1/public/announcements/apt/P1/N1").param("tabType", "rate"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertTrue(html.contains("청약 경쟁률·당첨가점"));
        assertTrue(html.contains("최저 56점 / 최고 74점"));
        assertTrue(html.contains("공개 주택형·지역 전체 기준"));
        byte[] after = mvc.perform(
                        get("/api/v1/public/announcement-images/apt/P1/N1.png").param("tabType", "rate"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
        assertFalse(java.util.Arrays.equals(before, after));
        String detail = mvc.perform(get("/api/v1/public/announcements/apt/P1/N1"))
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertFalse(detail.contains("공개 당첨가점 · 최저 56점"), "일정 탭의 검색 설명에는 가점을 넣지 않는다");
        assertTrue(detail.contains("<h2>청약 결과</h2>") && detail.contains("최저 56점 · 최고 74점"), "공개된 결과는 본문 카드로 보여준다");
        assertTrue(detail.contains("/match'>이 공고, 내가 넣을 수 있을까?"), "자격 진단으로 연결한다");
    }

    @Test
    void rollingQuotaIsAtomicAndReservesAuthenticationCapacity() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(6);
        try {
            List<Callable<Boolean>> tasks = new ArrayList<>();
            for (int i = 0; i < 6; i++) tasks.add(() -> budget.reserve(true));
            int accepted = 0;
            for (Future<Boolean> result : pool.invokeAll(tasks)) if (result.get()) accepted++;
            assertEquals(3, accepted);
            assertTrue(budget.reserve(false));
            assertFalse(budget.reserve(false));
            jdbc.update(
                    "UPDATE TB_MAIL_ATTEMPT SET REG_DT=?",
                    java.sql.Timestamp.valueOf(java.time.LocalDateTime.now(java.time.ZoneOffset.UTC)
                            .minusHours(25)));
            assertTrue(budget.reserve(false));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void signupMailHasItsOwnCapSoPasswordResetStillWorks() {
        // mail-limit=4 → 가입 메일 상한은 절반인 2통. 무작위 가입을 반복해도 비밀번호 찾기(AUTH) 몫이 남는다.
        assertTrue(budget.reserve(MailBudget.Kind.SIGNUP));
        assertTrue(budget.reserve(MailBudget.Kind.SIGNUP));
        assertFalse(budget.reserve(MailBudget.Kind.SIGNUP));
        assertTrue(budget.reserve(MailBudget.Kind.AUTH));
    }

    @Test
    void remindersAndSignupsTogetherCannotUseTheAuthenticationReserve() {
        // mail-limit=4, auth-reserve=1: 일정 알림 2통 + 가입 메일 1통으로 3통(=4-1)이 차면, 가입 메일 상한(2)이 남았어도 더 못 보낸다.
        assertTrue(budget.reserve(MailBudget.Kind.REMINDER));
        assertTrue(budget.reserve(MailBudget.Kind.REMINDER));
        assertTrue(budget.reserve(MailBudget.Kind.SIGNUP));
        assertFalse(budget.reserve(MailBudget.Kind.SIGNUP), "합계가 예약분에 닿으면 가입 메일도 막는다");
        assertFalse(budget.reserve(MailBudget.Kind.REMINDER));
        assertTrue(budget.reserve(MailBudget.Kind.AUTH), "비밀번호 찾기 메일 몫은 남아 있다");
    }
    /** 숨긴 공고는 비회원 요약에서 원본 없는 공고와 같은 모양이고, 주소로 열어도 관심 공고로 새로 저장되지 않는다. */
    @Test
    void hiddenAnnouncementIsNotSummarizedOrNewlySaved() throws Exception {
        user("hidden-save@example.test");
        String auth = token("hidden-save@example.test");
        jdbc.update(
                "INSERT INTO TB_ANNOUNCEMENT_OVERRIDE VALUES ('APT','P1','N1','Y',NULL,'operator',CURRENT_TIMESTAMP)");
        reloadOverrides();
        try {
            mvc.perform(post("/api/v1/planner/summaries")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"ids\":[\"apt/P1/N1\"]}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].id").value("apt/P1/N1"))
                    .andExpect(jsonPath("$[0].unavailable").value(true))
                    .andExpect(jsonPath("$[0].houseNm").value("원본을 찾을 수 없는 공고"))
                    .andExpect(jsonPath("$[0].events.length()").value(0));
            mvc.perform(post("/api/v1/me/favorites/apt/P1/N1")
                            .header("Authorization", auth)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"note\":\"\",\"checklist\":0}"))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.resultCode").value("NOT_FOUND"));
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM TB_FAVORITE", Integer.class));
        } finally {
            jdbc.update("DELETE FROM TB_ANNOUNCEMENT_OVERRIDE");
            reloadOverrides();
        }
        // 숨김을 풀면 다시 요약·저장된다.
        mvc.perform(post("/api/v1/planner/summaries")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ids\":[\"apt/P1/N1\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].houseNm").value("<운정 테스트>"))
                .andExpect(jsonPath("$[0].unavailable").value(false));
        mvc.perform(post("/api/v1/me/favorites/apt/P1/N1")
                        .header("Authorization", auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"note\":\"\",\"checklist\":0}"))
                .andExpect(status().isOk());
    }
    /** 관심 공고 요약(회원 목록·비회원 요약)에 목록과 같은 접수처 판정(receiptChannel)을 넣는다. */
    @Test
    void favoriteSummariesCarryReceiptChannel() throws Exception {
        jdbc.update(
                "INSERT INTO TB_APT_LTTOT_PBLANC_DETAIL (HOUSE_MANAGE_NO,PBLANC_NO,HOUSE_NM,HSSPLY_ADRES,RCEPT_BGNDE,RCEPT_ENDDE,BSNS_MBY_NM,HMPG_ADRES) VALUES ('LH1','N1','LH 접수 단지','경기도 파주시 야당동 1',?,?,'한국토지주택공사','https://apply.lh.or.kr')",
                java.time.LocalDate.now(java.time.ZoneId.of("Asia/Seoul"))
                        .minusDays(8)
                        .toString(),
                java.time.LocalDate.now(java.time.ZoneId.of("Asia/Seoul"))
                        .minusDays(7)
                        .toString());
        var both = json.readTree(mvc.perform(post("/api/v1/planner/summaries")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ids\":[\"apt/LH1/N1\",\"apt/P1/N1\"]}"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString());
        assertEquals("LH", both.path(0).path("receiptChannel").asText());
        assertTrue(
                both.path(1).path("receiptChannel").isNull()
                        || both.path(1).path("receiptChannel").isMissingNode(),
                "청약홈 접수는 null");
        var account = user("receipt@example.test");
        String auth = token("receipt@example.test");
        planner.save(account.getUserSeq(), "apt", "LH1", "N1", "", 0, false, null);
        mvc.perform(get("/api/v1/me/favorites").header("Authorization", auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].summary.receiptChannel").value("LH"));
    }
    /** 공고 페이지의 '같은 지역의 다른 공고'는 지역 페이지와 같은 범위(listed)만 쓴다. 180일보다 먼 예정 공고는 넣지 않는다. */
    @Test
    void nearbyAnnouncementsSkipFarUpcomingAndDoNotLinkToEmptyDistrictPages() throws Exception {
        java.time.LocalDate today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Seoul"));
        apt("H1", "파주 예정 단지", "경기도 파주시 야당동 10", today.plusDays(5), today.plusDays(7), today.plusDays(14));
        apt("F1", "파주 먼 예정 단지", "경기도 파주시 야당동 20", today.plusDays(200), today.plusDays(202), today.plusDays(210));
        apt("F2", "연천 먼 예정 단지", "경기도 연천군 전곡읍 1", today.plusDays(200), today.plusDays(202), today.plusDays(210));
        com.toady.web.app.planner.PublicPagesCache.clear(announcementIndex);
        String detail =
                html(mvc.perform(get("/api/v1/public/announcements/apt/H1/N1")).andExpect(status().isOk()));
        assertTrue(detail.contains("같은 시·군·구의 다른 공고") && detail.contains("/announcements/apt/P1/N1"), detail);
        assertFalse(detail.contains("/announcements/apt/F1/N1"), "180일보다 먼 예정 공고는 넣지 않는다");
        assertTrue(detail.contains("/regions/" + enc("경기도") + "/" + enc("파주시") + "'>"), "목록이 있는 지역은 전체 보기로 잇는다");
        String far =
                html(mvc.perform(get("/api/v1/public/announcements/apt/F2/N1")).andExpect(status().isOk()));
        mvc.perform(get("/api/v1/public/regions/{sido}/{district}", "경기도", "연천군"))
                .andExpect(status().isNotFound());
        assertFalse(
                far.contains(
                        "cta secondary' href='https://www.toady.co.kr/regions/" + enc("경기도") + "/" + enc("연천군") + "'"),
                "404인 시·군·구 페이지로 잇지 않는다");
        // 앱 상세의 '같은 지역 다른 공고'도 공개 페이지와 같은 목록·순서·지역 링크 판정을 쓴다.
        var near = json.readTree(mvc.perform(get("/api/v1/public/nearby-announcements/apt/H1/N1"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString());
        assertEquals("경기도 파주시", near.path("regionLabel").asText());
        assertEquals("district", near.path("scope").asText());
        assertEquals(
                "/regions/" + enc("경기도").replace("+", "%20") + "/" + enc("파주시").replace("+", "%20"),
                near.path("regionPath").asText());
        java.util.List<String> ids = new java.util.ArrayList<>();
        near.path("items").forEach(item -> ids.add(item.path("id").asText()));
        assertTrue(
                ids.contains("apt/P1/N1") && !ids.contains("apt/H1/N1") && !ids.contains("apt/F1/N1"), ids.toString());
        var farJson = json.readTree(mvc.perform(get("/api/v1/public/nearby-announcements/apt/F2/N1"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString());
        assertTrue(farJson.path("regionPath").isNull(), "404인 시·군·구 페이지 주소는 주지 않는다");
        mvc.perform(get("/api/v1/public/nearby-announcements/apt/none/none")).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/public/nearby-announcements/bad/H1/N1")).andExpect(status().isNotFound());
    }

    @Test
    void missingAnnouncementCannotBeSaved() throws Exception {
        var account = user("missing@example.test");
        assertThrows(
                jakarta.persistence.EntityNotFoundException.class,
                () -> planner.save(account.getUserSeq(), "apt", "missing", "missing", "", 0, false, null));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM TB_FAVORITE", Integer.class));
    }

    @Test
    void reminderEmailCanBeTurnedOffFromTheSignedLinkWithoutLoggingIn() throws Exception {
        var account = user("optout@example.test");
        planner.save(account.getUserSeq(), "apt", "P1", "N1", "메모", 0, true, null);
        String url = unsubscribe.url(account.getUserSeq());
        String query = url.substring(url.indexOf('?'));
        // 링크를 여는 것(GET, 메일 보안 검사기 포함)만으로는 끄지 않고 확인 화면만 보여 준다.
        String confirm = mvc.perform(get("/api/v1/public/reminders/unsubscribe" + query))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertTrue(confirm.contains("<form method='post'") && confirm.contains("noindex"), confirm);
        assertEquals(
                1,
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM TB_FAVORITE WHERE USER_SEQ=? AND EMAIL_ENABLED=TRUE",
                        Integer.class,
                        account.getUserSeq()));
        // 서명이 다르거나 다른 회원 번호면 거절한다.
        String token = query.substring(query.indexOf("&t=") + 3);
        mvc.perform(post("/api/v1/public/reminders/unsubscribe")
                        .param("u", String.valueOf(account.getUserSeq()))
                        .param("t", token.substring(1) + "A"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/public/reminders/unsubscribe")
                        .param("u", String.valueOf(account.getUserSeq() + 1))
                        .param("t", token))
                .andExpect(status().isBadRequest());
        assertEquals(
                1,
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM TB_FAVORITE WHERE USER_SEQ=? AND EMAIL_ENABLED=TRUE",
                        Integer.class,
                        account.getUserSeq()));
        // 메일 앱의 원클릭 해제(RFC 8058)와 같은 POST로 끈다. 관심 공고·메모는 남는다.
        mvc.perform(post("/api/v1/public/reminders/unsubscribe" + query)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .content("List-Unsubscribe=One-Click"))
                .andExpect(status().isOk());
        assertEquals(
                0,
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM TB_FAVORITE WHERE USER_SEQ=? AND EMAIL_ENABLED=TRUE",
                        Integer.class,
                        account.getUserSeq()));
        assertEquals(
                1,
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM TB_FAVORITE WHERE USER_SEQ=?", Integer.class, account.getUserSeq()));
    }

    @Test
    void reminderBundlesEventsAndDoesNotSendTwiceOrAfterOptOut() throws Exception {
        var account = user("reminder@example.test");
        var today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Seoul"));
        jdbc.update(
                "UPDATE TB_APT_LTTOT_PBLANC_DETAIL SET RCEPT_BGNDE=?,RCEPT_ENDDE=?",
                today.toString(),
                today.plusDays(1).toString());
        planner.save(account.getUserSeq(), "apt", "P1", "N1", "개인 메모는 이메일에 넣지 않음", 3, true, null);
        var reminder = new PlannerReminder(jdbc, planner, users, mail, "https://www.toady.co.kr", unsubscribe);
        reminder.send();
        reminder.send();
        org.mockito.Mockito.verify(mail, org.mockito.Mockito.times(1))
                .sendReminder(
                        org.mockito.ArgumentMatchers.eq("reminder@example.test"),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.argThat(body -> body.contains("접수 시작")
                                && body.contains("접수 마감")
                                && !body.contains("개인 메모")
                                && body.contains("/api/v1/public/reminders/unsubscribe?u=")),
                        org.mockito.ArgumentMatchers.contains("/api/v1/public/reminders/unsubscribe?u="));
        assertEquals("SENT", jdbc.queryForObject("SELECT STATUS FROM TB_REMINDER_DELIVERY", String.class));
        jdbc.update("DELETE FROM TB_REMINDER_DELIVERY");
        planner.disableEmails(account.getUserSeq());
        reminder.send();
        org.mockito.Mockito.verifyNoMoreInteractions(mail);
    }

    @Test
    void reminderQuotaDefersBeforeSendAndAmbiguousSmtpFailureDoesNotRetry() throws Exception {
        var account = user("quota@example.test");
        var today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Seoul"));
        jdbc.update("UPDATE TB_APT_LTTOT_PBLANC_DETAIL SET RCEPT_BGNDE=?", today.toString());
        planner.save(account.getUserSeq(), "apt", "P1", "N1", "", 0, true, null);
        var reminder = new PlannerReminder(jdbc, planner, users, mail, "https://www.toady.co.kr", unsubscribe);
        org.mockito.Mockito.doThrow(new MailQuotaException())
                .when(mail)
                .sendReminder(
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString());
        reminder.send();
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM TB_REMINDER_DELIVERY", Integer.class));
        org.mockito.Mockito.doThrow(new org.springframework.mail.MailSendException("unknown"))
                .when(mail)
                .sendReminder(
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString());
        reminder.send();
        reminder.send();
        assertEquals("UNKNOWN", jdbc.queryForObject("SELECT STATUS FROM TB_REMINDER_DELIVERY", String.class));
        org.mockito.Mockito.verify(mail, org.mockito.Mockito.times(2))
                .sendReminder(
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString());
    }

    /** 운영자가 숨긴 공고는 이번 주 발표·당첨가점 기준·알림 메일·구독 캘린더·공유 이미지에서 빠지고, 숨김이 바뀌면 공개 캐시를 바로 비운다. */
    @Test
    void hiddenAnnouncementsStayOutOfWeeklyScoresRemindersCalendarAndShareImages() throws Exception {
        var today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Seoul"));
        apt("W1", "보이는 발표 단지", "서울특별시 송파구 1", today.minusDays(20), today.minusDays(18), today);
        apt("W2", "숨긴 발표 단지", "서울특별시 송파구 2", today.minusDays(20), today.minusDays(18), today);
        jdbc.update(
                "INSERT INTO TB_APT_LTTOT_PBLANC_SCORE (HOUSE_MANAGE_NO,PBLANC_NO,MODEL_NO,RESIDE_SECD,LWET_SCORE,TOP_SCORE) VALUES ('W1','N1','01','01','50','60'),('W2','N1','01','01','20','30')");
        jdbc.update(
                "UPDATE TB_APT_LTTOT_PBLANC_DETAIL SET RCEPT_BGNDE=?,RCEPT_ENDDE=? WHERE HOUSE_MANAGE_NO='P1'",
                today.toString(),
                today.plusDays(1).toString());
        UserEntity account = user("hidden@example.test");
        String auth = token("hidden@example.test");
        planner.save(account.getUserSeq(), "apt", "P1", "N1", "", 0, true, null);
        String feed = feedToken(mvc.perform(post("/api/v1/me/calendar-feed").header("Authorization", auth))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString());
        // 숨기기 전 상태를 캐시에 올려 둔다.
        hiddenAnnouncements.watch();
        assertTrue(html(mvc.perform(get("/api/v1/public/weekly-summary"))).contains("apt/W2/N1"));
        assertTrue(html(mvc.perform(get("/api/v1/public/weekly"))).contains("/announcements/apt/W2/N1"));
        assertTrue(announcementIndex.find("apt/W2/N1").isPresent());

        jdbc.update(
                "INSERT INTO TB_ANNOUNCEMENT_OVERRIDE VALUES ('APT','W2','N1','Y',NULL,'operator',CURRENT_TIMESTAMP),('APT','P1','N1','Y',NULL,'operator',CURRENT_TIMESTAMP)");
        reloadOverrides();
        hiddenAnnouncements.watch();
        // 캐시를 직접 비우지 않아도 숨김 변경 감지로 이번 주 청약·사이트맵 목록에서 빠진다.
        var summary = json.readTree(
                html(mvc.perform(get("/api/v1/public/weekly-summary")).andExpect(status().isOk())));
        var winners = new ArrayList<String>();
        summary.path("winners").forEach(w -> winners.add(w.path("id").asText()));
        assertTrue(winners.contains("apt/W1/N1") && !winners.contains("apt/W2/N1"), winners.toString());
        String weekly = html(mvc.perform(get("/api/v1/public/weekly")).andExpect(status().isOk()));
        assertTrue(weekly.contains("/announcements/apt/W1/N1") && !weekly.contains("/announcements/apt/W2/N1"), weekly);
        assertTrue(announcementIndex.find("apt/W2/N1").isEmpty(), "사이트맵·지역 페이지 목록도 바로 다시 만든다");
        var scores = json.readTree(html(mvc.perform(get("/api/v1/public/score-benchmarks/search")
                        .param("sido", "서울")
                        .param("years", "0"))
                .andExpect(status().isOk())));
        var scoreIds = new ArrayList<String>();
        scores.path("items").forEach(i -> scoreIds.add(i.path("id").asText()));
        assertEquals(List.of("apt/W1/N1"), scoreIds, "숨긴 공고의 가점은 기준에 넣지 않는다");
        mvc.perform(get("/api/v1/public/announcement-images/apt/P1/N1.png")).andExpect(status().isGone());
        String ics = mvc.perform(get("/api/v1/public/calendar/" + feed + ".ics"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertFalse(ics.contains("운정 테스트"), "숨긴 공고는 구독 캘린더에 넣지 않는다");
        assertTrue(planner.list(account.getUserSeq()).isEmpty(), "숨긴 공고는 관심 공고 목록에서도 빠진다");
        var mine = json.readTree(html(mvc.perform(get("/api/v1/me/favorites").header("Authorization", auth))
                .andExpect(status().isOk())));
        assertEquals(0, mine.path("data").size(), "나의 청약 화면 목록도 같은 기준");
        var reminder = new PlannerReminder(jdbc, planner, users, mail, "https://www.toady.co.kr", unsubscribe);
        reminder.useHidden(hiddenAnnouncements);
        reminder.send();
        org.mockito.Mockito.verifyNoInteractions(mail);
    }
}
