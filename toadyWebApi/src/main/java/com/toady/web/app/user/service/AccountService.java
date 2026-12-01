package com.toady.web.app.user.service;

import com.toady.web.app.community.Community;
import com.toady.web.app.planner.HiddenAnnouncements;
import com.toady.web.app.user.entity.UserEntity;
import com.toady.web.app.user.repository.UserRepository;
import com.toady.web.core.constants.ResultCode;
import com.toady.web.core.security.service.CustomUserDetails;
import com.toady.web.core.security.service.SimpleUserDetailsService;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 로그인한 회원의 '내 정보': 계정 요약, 닉네임·비밀번호 변경, 탈퇴.
 * 닉네임·비밀번호를 바꾸면 토큰의 내용(닉네임, 비밀번호 기반 확인값)이 달라지므로 새 토큰을 돌려준다.
 * 비밀번호를 바꾸면 다른 기기의 기존 토큰은 확인값이 맞지 않아 자동으로 로그아웃된다.
 * 흐름: AccountController(회원) / InternalAdminController(운영자 탈퇴 처리) → AccountService.
 * 계정은 UserRepository(JPA, TB_USER)로, 목록·개수·정리는 JdbcTemplate SQL로 다룬다
 * (TB_LTTOT_PBLANC_COMMENT, TB_FAVORITE, TB_PUSH_SUBSCRIPTION, TB_CALENDAR_FEED, TB_CERTIFY 등).
 */
// @Slf4j: log 필드 생성
@Slf4j
// @Service: 서비스 빈. 생성자가 하나라 스프링이 그 생성자로 의존성을 넣는다
@Service
public class AccountService {
    /** 가입과 같은 규칙: 닉네임은 한글·영문·숫자 2~15자, 비밀번호는 6~20자이며 영문과 숫자 또는 특수문자를 함께 쓴다. */
    static final Pattern NICKNAME = Pattern.compile("^[0-9a-zA-Zㄱ-ㅎ가-힣]{2,15}$");

    static final Pattern PASSWORD = Pattern.compile("^(?=.*[A-Za-z])((?=.*\\d)|(?=.*\\W)).{6,20}$");
    /** 탈퇴를 실수로 누르지 않게 그대로 입력받는 확인 문구. */
    public static final String WITHDRAW_PHRASE = "탈퇴합니다";

    /** 결과: 성공이면 새 토큰(탈퇴는 null), 실패면 화면에 보여 줄 코드·문구. */
    public record Outcome(boolean ok, String code, String message, String accessToken) {
        static Outcome fail(ResultCode code, String message) {
            return new Outcome(false, code.getCode(), message, null);
        }

        static Outcome done(String message, String token) {
            return new Outcome(true, ResultCode.SUCCESS.getCode(), message, token);
        }
    }

    private final UserRepository users;
    private final UserService userService;
    private final SimpleUserDetailsService details;
    private final PasswordEncoder encoder;
    private final JdbcTemplate jdbc;
    private final ProfileIcons profileIcons;
    private final WithdrawnSanctions withdrawnSanctions;
    private final Community community;

    public AccountService(
            UserRepository users,
            UserService userService,
            SimpleUserDetailsService details,
            PasswordEncoder encoder,
            JdbcTemplate jdbc,
            ProfileIcons profileIcons,
            WithdrawnSanctions withdrawnSanctions,
            Community community) {
        this.users = users;
        this.userService = userService;
        this.details = details;
        this.encoder = encoder;
        this.jdbc = jdbc;
        this.profileIcons = profileIcons;
        this.withdrawnSanctions = withdrawnSanctions;
        this.community = community;
    }

    /**
     * 내가 차단한 회원의 답글을 빼는 조건(쪽지 안 읽은 수와 같은 기준: 내가 차단한 쪽의 글만 숨긴다, DmService.NOT_BLOCKED_SENDER).
     * 받은 답글 목록·새 답글 수(메뉴 배지)·내 이야기별 답글 수가 같은 조건을 써서 숫자가 어긋나지 않게 한다.
     * 차단 테이블(database.sql 25번)이 없으면 빈 조건을 돌려준다. column은 답글 작성자 컬럼, 자리표시자(?) 하나에 내 회원 번호를 넣는다.
     */
    private String notBlockedAuthor(String column) {
        return community.ready()
                ? " AND " + column + " NOT IN (SELECT BLOCKED_USER_SEQ FROM TB_USER_BLOCK WHERE USER_SEQ=?)"
                : "";
    }

    /** 운영자가 숨긴 공고. 관심 공고 수, 내 이야기 수·목록, 받은 답글(목록·새 답글 수)에서 뺀다. 빈이 없으면 숨김 없이 동작한다. */
    // @Autowired(required=false): 빈이 있을 때만 넣는다(생성자를 늘리지 않는다).
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    HiddenAnnouncements hidden;
    /** 댓글 테이블(유형 이름 'APT' 형식) 컬럼 기준 숨김 제외 조건. prefix는 테이블 별칭('c.' 등, 없으면 ""). */
    private HiddenAnnouncements.SqlFilter notHiddenComment(String prefix) {
        return hidden == null
                ? HiddenAnnouncements.SqlFilter.NONE
                : hidden.notHiddenSql(
                        prefix + "ANNOUNCEMENT_TYPE",
                        prefix + "HOUSE_MANAGE_NO",
                        prefix + "PBLANC_NO",
                        HiddenAnnouncements.TypeFormat.NAME);
    }
    /** 관심 공고 테이블(유형 경로값 'apt' 형식) 기준 숨김 제외 조건. */
    private HiddenAnnouncements.SqlFilter notHiddenFavorite() {
        return hidden == null
                ? HiddenAnnouncements.SqlFilter.NONE
                : hidden.notHiddenSql(
                        "ANNOUNCEMENT_TYPE", "HOUSE_MANAGE_NO", "PBLANC_NO", HiddenAnnouncements.TypeFormat.PATH);
    }

    /** 공고 유형(댓글 테이블의 enum 이름) → 화면 주소의 유형과 상세 테이블 */
    private static final Map<String, String[]> TYPES = Map.of(
            "APT", new String[] {"apt", "TB_APT_LTTOT_PBLANC_DETAIL"},
            "URBAN", new String[] {"urban", "TB_URBTY_OFCTL_LTTOT_PBLANC_DETAIL"},
            "REMAINING", new String[] {"remaining", "TB_REMNDR_LTTOT_PBLANC_DETAIL"},
            "PUBLIC_RENTAL", new String[] {"public-rental", "TB_PBL_PVT_RENT_LTTOT_PBLANC_DETAIL"},
            "OPTIONAL", new String[] {"optional", "TB_OPT_LTTOT_PBLANC_DETAIL"});

    static final int MY_COMMENTS_PAGE = 10;

    /**
     * 회원별 현재 비밀번호 틀린 횟수(15분). IP별 요청 제한만으로는 토큰을 가진 사람이 IP를 바꿔 가며 대입할 수 있어
     * 비밀번호 변경·탈퇴의 비밀번호 확인을 회원 기준으로도 막는다. 서버 여러 대로 늘리면 공용 저장소로 옮긴다.
     */
    static final int MAX_PASSWORD_GUESSES = 5;

    static final String TOO_MANY_GUESSES = "비밀번호를 여러 번 틀려서 잠시 막아 두었어요. 15분 뒤에 다시 시도하거나 비밀번호 찾기를 이용해 주세요.";
    // 메모리(Guava Cache)에만 둔다. 마지막으로 틀린 뒤 15분이 지나면 자동으로 사라지고, 재시작하면 초기화된다
    private final com.google.common.cache.Cache<Long, java.util.concurrent.atomic.AtomicInteger> passwordGuesses =
            com.google.common.cache.CacheBuilder.newBuilder()
                    .maximumSize(10_000)
                    .expireAfterWrite(java.time.Duration.ofMinutes(15))
                    .build();

    private boolean passwordGuessBlocked(long userSeq) {
        var count = passwordGuesses.getIfPresent(userSeq);
        return count != null && count.get() >= MAX_PASSWORD_GUESSES;
    }

    private Outcome wrongPassword(long userSeq, String message) {
        try {
            passwordGuesses
                    .get(userSeq, java.util.concurrent.atomic.AtomicInteger::new)
                    .incrementAndGet();
        } catch (java.util.concurrent.ExecutionException impossible) {
            /* 기본값 생성은 실패하지 않는다 */
        }
        return Outcome.fail(ResultCode.BAD_CREDENTIALS_ERROR, message);
    }

    /** 프로필 캐릭터를 바꾼다(null이면 닉네임 첫 글자로 되돌림). */
    public Outcome changeProfileIcon(long userSeq, String icon) {
        String key = icon == null || icon.isBlank() ? null : icon.trim();
        if (key != null && !ProfileIcons.KEYS.contains(key))
            return Outcome.fail(ResultCode.VALID_ERROR, "고를 수 없는 캐릭터예요.");
        if (!profileIcons.set(userSeq, key))
            return Outcome.fail(ResultCode.SYSTEM_ERROR, "프로필 캐릭터 기능을 준비하고 있어요. 잠시 뒤에 다시 시도해 주세요.");
        return Outcome.done(key == null ? "프로필을 닉네임 첫 글자로 되돌렸어요." : "프로필 캐릭터를 바꿨어요. 내가 쓴 이야기에도 함께 보여요.", null);
    }

    /**
     * 내가 쓴 이야기(삭제하지 않은 것) 최신순 10개씩. 공고 이름과, 화면에서 그 공고의 이야기 탭으로 갈 수 있는 정보를 함께 준다.
     * 운영자가 숨긴 공고의 이야기는 수와 목록 모두에서 뺀다(요약 숫자 summary.comments와 같은 조건).
     */
    // @Transactional(readOnly = true): 읽기 전용 트랜잭션. 변경 감지를 하지 않아 가볍고, 여러 SELECT가 같은 연결에서 실행된다
    @Transactional(readOnly = true)
    public Map<String, Object> myComments(long userSeq, int page) {
        int safePage = Math.max(0, Math.min(page, 1000));
        var notHidden = notHiddenComment("");
        Long total = count(
                "SELECT COUNT(*) FROM TB_LTTOT_PBLANC_COMMENT WHERE CREATE_USER_SEQ=? AND DELETE_YN='N'"
                        + notHidden.sql(),
                notHidden.with(userSeq));
        List<Map<String, Object>> items = new ArrayList<>();
        if (total != null && total > 0) {
            // LIMIT ? OFFSET ?: page번째 10개. 테이블 이름은 TYPES의 고정 값만 쓰므로 문자열로 붙여도 SQL 주입 걱정이 없다
            jdbc.query(
                    "SELECT COMMENT_SEQ, ANNOUNCEMENT_TYPE, HOUSE_MANAGE_NO, PBLANC_NO, PARENT_COMMENT_SEQ, CONTENT, REG_DT, UPDATE_DT"
                            + " FROM TB_LTTOT_PBLANC_COMMENT WHERE CREATE_USER_SEQ=? AND DELETE_YN='N'"
                            + notHidden.sql() + " ORDER BY COMMENT_SEQ DESC LIMIT ? OFFSET ?",
                    rs -> {
                        String[] type = TYPES.get(rs.getString("ANNOUNCEMENT_TYPE"));
                        if (type == null) return;
                        String content = rs.getString("CONTENT");
                        Map<String, Object> item = new LinkedHashMap<>();
                        item.put("commentSeq", rs.getLong("COMMENT_SEQ"));
                        item.put(
                                "announcementId",
                                type[0] + "/" + rs.getString("HOUSE_MANAGE_NO") + "/" + rs.getString("PBLANC_NO"));
                        item.put("reply", rs.getObject("PARENT_COMMENT_SEQ") != null);
                        item.put(
                                "content",
                                content == null
                                        ? ""
                                        : content.length() > 300 ? content.substring(0, 300) + "…" : content);
                        item.put(
                                "regDt",
                                rs.getTimestamp("REG_DT") == null
                                        ? null
                                        : rs.getTimestamp("REG_DT").toLocalDateTime());
                        item.put("edited", rs.getTimestamp("UPDATE_DT") != null);
                        item.put("detailTable", type[1]);
                        items.add(item);
                    },
                    with(with(notHidden.with(userSeq), MY_COMMENTS_PAGE), safePage * MY_COMMENTS_PAGE));
            // 공고 이름은 유형별 상세 테이블에서 한 번씩 읽는다(공고가 지워졌으면 이름 없이 둔다).
            for (Map<String, Object> item : items) {
                String table = (String) item.remove("detailTable");
                String[] id = ((String) item.get("announcementId")).split("/");
                try {
                    item.put(
                            "houseNm",
                            jdbc.query(
                                    "SELECT HOUSE_NM FROM " + table
                                            + " WHERE HOUSE_MANAGE_NO=? AND PBLANC_NO=? LIMIT 1",
                                    rs -> rs.next() ? rs.getString(1) : null,
                                    id[1],
                                    id[2]));
                } catch (DataAccessException missing) {
                    item.put("houseNm", null);
                }
            }
        }
        attachReplyCounts(userSeq, items);
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("items", items);
        view.put("total", total == null ? 0 : total);
        view.put("page", safePage);
        view.put("hasMore", total != null && (long) (safePage + 1) * MY_COMMENTS_PAGE < total);
        return view;
    }

    /**
     * 내 이야기마다 답글 수(replyCount)와 다른 회원의 마지막 답글 번호(lastReplySeq).
     * replyCount는 공고 이야기 탭의 '답글 달기 (N)'과 같은 기준이다: 지우지 않은 답글 전체(내 답글, 내가 차단한 회원의 답글 포함.
     * 이야기 탭은 차단한 회원의 답글을 접어 두지만 수에는 넣는다).
     * lastReplySeq는 '새 답글' 표시에만 쓰므로 내 답글과 내가 차단한 회원의 답글은 빼고 고른다(받은 답글 목록과 같은 기준).
     */
    private void attachReplyCounts(long userSeq, List<Map<String, Object>> items) {
        List<Object> seqs = items.stream()
                .filter(item -> !Boolean.TRUE.equals(item.get("reply")))
                .map(item -> item.get("commentSeq"))
                .collect(java.util.stream.Collectors.toList());
        items.forEach(item -> {
            item.put("replyCount", 0L);
            item.put("lastReplySeq", null);
        });
        if (seqs.isEmpty()) return;
        Map<Long, Object[]> counts = new java.util.HashMap<>();
        String marks = String.join(",", java.util.Collections.nCopies(seqs.size(), "?"));
        String notBlocked = notBlockedAuthor("CREATE_USER_SEQ");
        List<Object> args = new ArrayList<>();
        args.add(userSeq);
        if (!notBlocked.isEmpty()) args.add(userSeq);
        args.addAll(seqs);
        try {
            jdbc.query(
                    "SELECT PARENT_COMMENT_SEQ, COUNT(*), MAX(CASE WHEN CREATE_USER_SEQ<>?" + notBlocked
                            + " THEN COMMENT_SEQ END)" + " FROM TB_LTTOT_PBLANC_COMMENT WHERE PARENT_COMMENT_SEQ IN ("
                            + marks + ") AND DELETE_YN='N' GROUP BY PARENT_COMMENT_SEQ",
                    rs -> {
                        long last = rs.getLong(3);
                        Long lastSeq = rs.wasNull() ? null : last;
                        counts.put(rs.getLong(1), new Object[] {rs.getLong(2), lastSeq});
                    },
                    args.toArray());
        } catch (DataAccessException missing) {
            return;
        }
        items.forEach(item -> {
            Object[] found = counts.get((Long) item.get("commentSeq"));
            if (found != null) {
                item.put("replyCount", found[0]);
                item.put("lastReplySeq", found[1]);
            }
        });
    }

    static final int REPLY_LIMIT = 20;
    /**
     * 내 이야기에 다른 회원이 단 답글 최신순 20개와 새 답글 수.
     * afterSeq(이 기기에서 마지막으로 본 답글 번호)보다 큰 답글이 새 답글이다. 처음(afterSeq 없음)에는 최근 7일 답글을 새 답글로 본다.
     * 번호로 비교하므로 서버·DB 시간대와 관계없이 순서가 맞다.
     * 운영자가 숨긴 공고에 달린 답글은 목록과 새 답글 수(메뉴 배지) 모두에서 뺀다.
     */
    @Transactional(readOnly = true)
    public Map<String, Object> replies(long userSeq, Long afterSeq) {
        LocalDateTime weekAgo =
                LocalDateTime.now(java.time.ZoneId.of("Asia/Seoul")).minusDays(7);
        List<Map<String, Object>> items = new ArrayList<>();
        List<Long> authors = new ArrayList<>();
        long unread = 0;
        try {
            // 내가 차단한 회원의 답글은 목록과 새 답글 수(배지) 모두에서 뺀다(같은 from을 써서 두 숫자가 어긋나지 않게).
            String notBlocked = notBlockedAuthor("c.CREATE_USER_SEQ");
            var notHidden = notHiddenComment("p.");
            Object[] base = notHidden.with(
                    notBlocked.isEmpty() ? new Object[] {userSeq, userSeq} : new Object[] {userSeq, userSeq, userSeq});
            String from =
                    " FROM TB_LTTOT_PBLANC_COMMENT c JOIN TB_LTTOT_PBLANC_COMMENT p ON p.COMMENT_SEQ=c.PARENT_COMMENT_SEQ"
                            + " WHERE p.CREATE_USER_SEQ=? AND p.DELETE_YN='N' AND c.DELETE_YN='N' AND c.CREATE_USER_SEQ<>?"
                            + notBlocked + notHidden.sql();
            Long counted = afterSeq != null
                    ? jdbc.queryForObject(
                            "SELECT COUNT(*)" + from + " AND c.COMMENT_SEQ>?", Long.class, with(base, afterSeq))
                    : jdbc.queryForObject(
                            "SELECT COUNT(*)" + from + " AND c.REG_DT>=?", Long.class, with(base, weekAgo));
            unread = counted == null ? 0 : counted;
            jdbc.query(
                    "SELECT c.COMMENT_SEQ, c.PARENT_COMMENT_SEQ, c.ANNOUNCEMENT_TYPE, c.HOUSE_MANAGE_NO, c.PBLANC_NO, c.CONTENT, c.REG_DT, c.CREATE_USER_SEQ, u.USER_NIC_NAME, u.WITHDRAWAL_YN, p.CONTENT AS PARENT_CONTENT"
                            + from.replaceFirst(" WHERE", " LEFT JOIN TB_USER u ON u.USER_SEQ=c.CREATE_USER_SEQ WHERE")
                            + " ORDER BY c.COMMENT_SEQ DESC LIMIT ?",
                    rs -> {
                        String[] type = TYPES.get(rs.getString("ANNOUNCEMENT_TYPE"));
                        if (type == null) return;
                        long seq = rs.getLong("COMMENT_SEQ");
                        LocalDateTime regDt = rs.getTimestamp("REG_DT") == null
                                ? null
                                : rs.getTimestamp("REG_DT").toLocalDateTime();
                        Map<String, Object> item = new LinkedHashMap<>();
                        item.put("commentSeq", seq);
                        item.put("parentSeq", rs.getLong("PARENT_COMMENT_SEQ"));
                        item.put(
                                "announcementId",
                                type[0] + "/" + rs.getString("HOUSE_MANAGE_NO") + "/" + rs.getString("PBLANC_NO"));
                        // 탈퇴한 회원은 저장된 닉네임(탈퇴회원_번호) 대신 '탈퇴한 회원'으로 보여 준다(회원 번호가 드러나지 않게).
                        item.put(
                                "nickname",
                                "Y".equals(rs.getString("WITHDRAWAL_YN")) ? "탈퇴한 회원" : rs.getString("USER_NIC_NAME"));
                        item.put("content", clip(rs.getString("CONTENT"), 120));
                        item.put("parentContent", clip(rs.getString("PARENT_CONTENT"), 60));
                        item.put("regDt", regDt);
                        item.put(
                                "isNew", afterSeq != null ? seq > afterSeq : regDt != null && !regDt.isBefore(weekAgo));
                        item.put("detailTable", type[1]);
                        authors.add(rs.getLong("CREATE_USER_SEQ"));
                        items.add(item);
                    },
                    with(base, REPLY_LIMIT));
        } catch (DataAccessException missing) {
            log.warn("받은 답글을 읽지 못함: {}", missing.getMostSpecificCause().getMessage());
        }
        Map<Long, String> icons = profileIcons.of(authors);
        for (int i = 0; i < items.size(); i++) {
            Map<String, Object> item = items.get(i);
            item.put("profileIcon", icons.get(authors.get(i)));
            String table = (String) item.remove("detailTable");
            String[] id = ((String) item.get("announcementId")).split("/");
            try {
                item.put(
                        "houseNm",
                        jdbc.query(
                                "SELECT HOUSE_NM FROM " + table + " WHERE HOUSE_MANAGE_NO=? AND PBLANC_NO=? LIMIT 1",
                                rs -> rs.next() ? rs.getString(1) : null,
                                id[1],
                                id[2]));
            } catch (DataAccessException missing) {
                item.put("houseNm", null);
            }
        }
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("unread", unread);
        view.put("latestSeq", items.isEmpty() ? null : items.get(0).get("commentSeq"));
        view.put("items", items);
        return view;
    }

    // SQL 인자 배열 뒤에 값 하나를 붙인다
    private static Object[] with(Object[] base, Object last) {
        Object[] args = java.util.Arrays.copyOf(base, base.length + 1);
        args[base.length] = last;
        return args;
    }

    // 줄바꿈·연속 공백을 한 칸으로 줄이고 max자를 넘으면 자른다
    private static String clip(String text, int max) {
        if (text == null) return "";
        String flat = text.replaceAll("\\s+", " ").trim();
        return flat.length() > max ? flat.substring(0, max) + "…" : flat;
    }

    /** 내 정보 화면의 요약. 관심 공고·이야기·알림 구독 수는 테이블이 없으면 null(화면은 '—'). 관심 공고·이야기 수는 숨긴 공고를 뺀다(목록과 같은 조건). */
    @Transactional(readOnly = true)
    public Map<String, Object> summary(long userSeq) {
        UserEntity user = users.findById(userSeq).orElseThrow();
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("email", user.getUserEmail());
        view.put("nickname", user.getUserNicName());
        view.put("createdAt", user.getCreateDt());
        var favorite = notHiddenFavorite();
        var comment = notHiddenComment("");
        view.put(
                "favorites",
                count("SELECT COUNT(*) FROM TB_FAVORITE WHERE USER_SEQ=?" + favorite.sql(), favorite.with(userSeq)));
        view.put(
                "emailAlerts",
                count(
                        "SELECT COUNT(*) FROM TB_FAVORITE WHERE USER_SEQ=? AND EMAIL_ENABLED=TRUE" + favorite.sql(),
                        favorite.with(userSeq)));
        view.put(
                "comments",
                count(
                        "SELECT COUNT(*) FROM TB_LTTOT_PBLANC_COMMENT WHERE CREATE_USER_SEQ=? AND DELETE_YN='N'"
                                + comment.sql(),
                        comment.with(userSeq)));
        view.put("pushDevices", count("SELECT COUNT(*) FROM TB_PUSH_SUBSCRIPTION WHERE USER_SEQ=?", userSeq));
        view.put("calendarFeed", count("SELECT COUNT(*) FROM TB_CALENDAR_FEED WHERE USER_SEQ=?", userSeq));
        view.put("profileIcon", profileIcons.of(userSeq));
        view.put("withdrawPhrase", WITHDRAW_PHRASE);
        return view;
    }

    /**
     * 닉네임 변경. 새 토큰은 지금 토큰의 최초 로그인 시각을 이어받는다(request가 있을 때).
     * 비밀번호 없이 되는 변경이라, 새로 로그인한 것처럼 시각을 새로 정하면 닉네임만 바꿔 가며 최대 로그인 유지 기간을 끝없이 늘릴 수 있다.
     */
    @Transactional
    public Outcome changeNickname(long userSeq, String requested, jakarta.servlet.http.HttpServletRequest request) {
        String nickname = requested == null ? "" : requested.trim();
        if (!NICKNAME.matcher(nickname).matches()) {
            return Outcome.fail(ResultCode.VALID_ERROR, "닉네임은 한글·영문·숫자로 2~15자까지 쓸 수 있어요(공백·특수문자 제외).");
        }
        // 운영자·서비스 이름을 흉내 내는 닉네임은 막는다(가입과 같은 규칙, NicknameRules)
        if (NicknameRules.reserved(nickname))
            return Outcome.fail(ResultCode.VALID_ERROR, NicknameRules.RESERVED_MESSAGE);
        UserEntity user = lockedUser(userSeq);
        if (user == null) return gone();
        if (nickname.equals(user.getUserNicName())) return Outcome.fail(ResultCode.VALID_ERROR, "지금 쓰고 있는 닉네임이에요.");
        UserEntity owner = users.findByUserNicName(nickname);
        if (owner != null && !owner.getUserSeq().equals(userSeq) && !userService.releaseStaleNickname(owner)) {
            return Outcome.fail(ResultCode.ALREADY_NIC_NAME, ResultCode.ALREADY_NIC_NAME.getMessage());
        }
        user.setUserNicName(nickname);
        user.setUpdateDt(LocalDateTime.now());
        try {
            users.saveAndFlush(user);
        } catch (DataIntegrityViolationException raced) {
            // 같은 닉네임을 동시에 고른 경우 유니크 제약이 먼저 막는다. 트랜잭션은 이미 롤백 표시가 됐으므로
            // 정상 응답으로 끝내도 커밋 단계에서 오류(500)가 나지 않게 롤백만 하도록 알린다.
            org.springframework.transaction.interceptor.TransactionAspectSupport.currentTransactionStatus()
                    .setRollbackOnly();
            return Outcome.fail(ResultCode.ALREADY_NIC_NAME, ResultCode.ALREADY_NIC_NAME.getMessage());
        }
        log.info("닉네임 변경: userSeq={}", userSeq);
        return Outcome.done("닉네임을 바꿨어요. 내가 쓴 이야기에도 새 닉네임으로 보여요.", renewedToken(user, request));
    }

    /**
     * 비밀번호 변경. 현재 비밀번호 확인 → 새 비밀번호 규칙 확인 → 저장 → 남은 재설정 코드 폐기 → 새 토큰 발급.
     * 계정 행을 잠근 채 처리해 같은 계정의 다른 변경·재설정과 겹치지 않게 한다. 72자 제한은 BCrypt가 72바이트까지만 보기 때문이다.
     */
    @Transactional
    public Outcome changePassword(long userSeq, String current, String next, String confirm) {
        if (passwordGuessBlocked(userSeq)) return Outcome.fail(ResultCode.BAD_CREDENTIALS_ERROR, TOO_MANY_GUESSES);
        UserEntity user = lockedUser(userSeq);
        if (user == null) return gone();
        // 잠금을 기다리는 동안 다른 요청이 틀린 횟수를 채웠을 수 있으므로 잠금 뒤에 한 번 더 본다(동시 요청으로 제한을 넘기지 못하게).
        if (passwordGuessBlocked(userSeq)) return Outcome.fail(ResultCode.BAD_CREDENTIALS_ERROR, TOO_MANY_GUESSES);
        if (current == null || current.length() > 72 || !encoder.matches(current, user.getUserPassword())) {
            return wrongPassword(userSeq, "현재 비밀번호가 맞지 않아요.");
        }
        passwordGuesses.invalidate(userSeq);
        if (next == null || !next.equals(confirm))
            return Outcome.fail(ResultCode.PASSWORD_MISMATCH_ERROR, "새 비밀번호와 확인이 서로 달라요.");
        if (!PASSWORD.matcher(next).matches()) {
            return Outcome.fail(ResultCode.PASSWORD_PATTERN_VALID1_ERROR, "새 비밀번호는 6~20자로, 영문과 숫자 또는 특수문자를 함께 써 주세요.");
        }
        if (encoder.matches(next, user.getUserPassword()))
            return Outcome.fail(ResultCode.VALID_ERROR, "지금 비밀번호와 다른 비밀번호를 써 주세요.");
        user.setUserPassword(encoder.encode(next));
        user.setUpdateDt(LocalDateTime.now());
        users.saveAndFlush(user);
        // 아직 쓰지 않은 비밀번호 재설정 코드는 폐기한다(바뀐 비밀번호를 예전 메일의 코드로 다시 바꾸지 못하게).
        tryUpdate(
                "UPDATE TB_CERTIFY SET CERTIFY_YN='Y', UPDATE_DT=? WHERE CREATE_USER_SEQ=? AND CERTIFY_TYPE='FIND_PW' AND CERTIFY_YN='N'",
                LocalDateTime.now(),
                userSeq);
        log.info("비밀번호 변경: userSeq={}", userSeq);
        return Outcome.done("비밀번호를 바꿨어요. 다른 기기에서는 다시 로그인해야 해요.", token(user));
    }

    /**
     * 탈퇴: 비밀번호와 확인 문구가 맞으면 계정을 탈퇴 처리하고 개인 정보를 지운다.
     * 이메일·닉네임은 다시 가입할 수 있게 익명 값으로 바꾸고, 관심 공고·알림 구독·캘린더 구독·프로필 캐릭터는 삭제한다.
     * 작성한 이야기는 다른 사람의 답글 흐름이 끊기지 않게 남기되 '탈퇴회원'으로 보인다.
     */
    @Transactional
    public Outcome withdraw(long userSeq, String password, String phrase) {
        if (passwordGuessBlocked(userSeq)) return Outcome.fail(ResultCode.BAD_CREDENTIALS_ERROR, TOO_MANY_GUESSES);
        UserEntity user = lockedUser(userSeq);
        if (user == null) return gone();
        if (passwordGuessBlocked(userSeq)) return Outcome.fail(ResultCode.BAD_CREDENTIALS_ERROR, TOO_MANY_GUESSES);
        if (password == null || password.length() > 72 || !encoder.matches(password, user.getUserPassword())) {
            return wrongPassword(userSeq, "비밀번호가 맞지 않아요.");
        }
        passwordGuesses.invalidate(userSeq);
        if (!WITHDRAW_PHRASE.equals(phrase == null ? "" : phrase.trim())) {
            return Outcome.fail(ResultCode.VALID_ERROR, "확인 문구 '" + WITHDRAW_PHRASE + "'를 그대로 입력해 주세요.");
        }
        return erase(user, userSeq, "회원 탈퇴");
    }

    /** 회원 요청을 받은 운영자의 탈퇴 처리(관리자 사이트 → 내부 API). 비밀번호 확인 없이 같은 정리를 한다. */
    @Transactional
    public Outcome withdrawByOperator(long userSeq) {
        UserEntity user = lockedUser(userSeq);
        if (user == null) return gone();
        return erase(user, userSeq, "운영자 탈퇴 처리");
    }

    // 탈퇴 공통 처리. 계정 행은 남기고 개인 정보만 지우거나 바꾼다(댓글 작성자 번호가 가리킬 행이 필요하다)
    private Outcome erase(UserEntity user, long userSeq, String reason) {
        LocalDateTime now = LocalDateTime.now();
        // 진행 중인 제재·나를 차단한 기록을 이메일 해시에 묶어 남긴다(재가입으로 제재를 피하지 못하게, database.sql 32번).
        // 이메일을 익명 값으로 바꾸기 전에 불러야 한다.
        withdrawnSanctions.remember(userSeq, user.getUserEmail());
        // 가입 규칙으로는 만들 수 없는 값이라 실제 이메일·닉네임과 겹치지 않는다(.invalid는 메일이 가지 않는 예약 도메인).
        user.setUserEmail("withdrawn-" + userSeq + "@withdrawn.invalid");
        user.setUserNicName("탈퇴회원_" + userSeq);
        user.setUserPassword(encoder.encode(UUID.randomUUID().toString()));
        user.setWithdrawalYn("Y");
        user.setWithdrawalDt(now);
        user.setUpdateDt(now);
        users.saveAndFlush(user);
        tryUpdate("DELETE FROM TB_FAVORITE WHERE USER_SEQ=?", userSeq);
        tryUpdate("DELETE FROM TB_PUSH_SUBSCRIPTION WHERE USER_SEQ=?", userSeq);
        tryUpdate("DELETE FROM TB_CALENDAR_FEED WHERE USER_SEQ=?", userSeq);
        tryUpdate("DELETE FROM TB_USER_PROFILE WHERE USER_SEQ=?", userSeq);
        // 쪽지 설정과 내가 한 차단은 지운다. 주고받은 쪽지는 상대 쪽지함에 '탈퇴한 회원'으로 남고 보관 기간(180일)이 지나면 지워진다.
        tryUpdate("DELETE FROM TB_DM_SETTING WHERE USER_SEQ=?", userSeq);
        tryUpdate("DELETE FROM TB_USER_BLOCK WHERE USER_SEQ=?", userSeq);
        // 운영 조치(제재)·문의 대응 메모도 탈퇴 시 지운다(개인정보처리방침 2번).
        tryUpdate("DELETE FROM TB_USER_SANCTION WHERE USER_SEQ=?", userSeq);
        tryUpdate("DELETE FROM TB_MEMBER_MEMO WHERE USER_SEQ=?", userSeq);
        // 회원 방문 일자(재방문 통계)도 지운다(database.sql 29번).
        tryUpdate("DELETE FROM TB_MEMBER_VISIT_DAY WHERE USER_SEQ=?", userSeq);
        tryUpdate(
                "UPDATE TB_CERTIFY SET CERTIFY_YN='Y', UPDATE_DT=? WHERE CREATE_USER_SEQ=? AND CERTIFY_YN='N'",
                now,
                userSeq);
        log.info("{}: userSeq={}", reason, userSeq);
        return Outcome.done("탈퇴했어요. 그동안 TOADY를 이용해 주셔서 고마워요.", null);
    }

    /**
     * 비밀번호 재설정·인증 처리와 같은 계정 잠금으로 직렬화한다.
     * 엔티티를 먼저 읽으면(findById) 잠금 조회가 그 엔티티를 그대로 돌려줘, 잠금을 기다리는 동안 바뀐 비밀번호를 보지 못한다.
     * 그래서 이메일만 JDBC로 읽고, 엔티티는 잠금 조회로 처음 읽는다.
     */
    private UserEntity lockedUser(long userSeq) {
        String email = jdbc.query(
                "SELECT USER_EMAIL FROM TB_USER WHERE USER_SEQ=?", rs -> rs.next() ? rs.getString(1) : null, userSeq);
        // 잠금을 기다리는 동안 다른 요청이 탈퇴시켜 이메일이 바뀌었으면 찾지 못한다(null). 호출하는 쪽이 안내로 돌려준다.
        return email == null ? null : users.findByEmailForUpdate(email);
    }

    /** 이미 탈퇴했거나(동시에 두 번 누름 등) 계정을 찾을 수 없을 때. 시스템 오류 대신 다시 로그인하라고 안내한다. */
    private static Outcome gone() {
        return Outcome.fail(ResultCode.BAD_CREDENTIALS_ERROR, "이미 탈퇴했거나 로그인 정보가 바뀌었어요. 다시 로그인해 주세요.");
    }

    // 지금 토큰이 있으면 최초 로그인 시각을 이어받아 재발급, 없으면 새로 발급
    private String renewedToken(UserEntity user, jakarta.servlet.http.HttpServletRequest request) {
        String header = request == null ? null : request.getHeader("Authorization");
        if (header == null || !header.startsWith("Bearer ")) return token(user);
        return userService.renewToken(request, (CustomUserDetails) details.loadUserByUsername(user.getUserEmail()));
    }

    private String token(UserEntity user) {
        return userService.generatorToken((CustomUserDetails) details.loadUserByUsername(user.getUserEmail()));
    }

    // 개수 하나를 읽는다. 테이블이 없는 등 오류면 null(화면에는 '—')
    private Long count(String sql, Object... args) {
        try {
            return jdbc.queryForObject(sql, Long.class, args);
        } catch (DataAccessException missing) {
            return null;
        }
    }

    /**
     * 선택 기능 테이블(관심 공고·푸시·캘린더·쪽지 등)이 아직 없는 DB에서도 탈퇴·변경은 진행한다.
     * 테이블이 없는 경우만 건너뛰고, 권한·잠금 대기·교착 같은 다른 오류는 그대로 던져 전체를 되돌린다
     * (정리하지 못했는데 '탈퇴했어요'로 끝나거나, 예전 재설정 코드가 살아 있는 채 비밀번호가 바뀌지 않게).
     */
    private void tryUpdate(String sql, Object... args) {
        try {
            jdbc.update(sql, args);
        } catch (DataAccessException failure) {
            if (!missingTable(failure)) throw failure;
            log.warn("계정 정리 중 없는 테이블 건너뜀: {}", failure.getMostSpecificCause().getMessage());
        }
    }

    /** 테이블이 없다는 오류인가(MariaDB 1146·SQLSTATE 42S02, H2 42102·42103·42104). 그 밖의 오류는 false. */
    static boolean missingTable(Throwable failure) {
        return com.toady.web.core.util.SqlErrors.missingTable(failure);
    }
}
