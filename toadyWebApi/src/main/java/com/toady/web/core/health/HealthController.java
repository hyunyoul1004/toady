package com.toady.web.core.health;

import com.toady.web.core.redis.RedisStore;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 배포 확인용 준비 상태. 데이터베이스 접속 실패의 세부 정보는 공개하지 않습니다.
 * 배포 스크립트가 서버 안에서 /internal/health, /internal/schema를 불러 앱이 제대로 떴는지 본다.
 * DB는 JdbcTemplate으로 직접 확인하고, Redis 상태는 RedisStore에서 받는다.
 */
// @RestController: @Controller + @ResponseBody. 메서드가 돌려준 객체를 JSON으로 바로 응답한다
@RestController
// @RequiredArgsConstructor: final 필드(jdbcTemplate, redis)를 받는 생성자를 만들어 생성자 주입이 되게 한다
@RequiredArgsConstructor
public class HealthController {
    private final JdbcTemplate jdbcTemplate;
    private final RedisStore redis;

    /** DB에 SELECT 1을 날려 보고 UP/DOWN을 돌려준다. DB가 안 되면 503. */
    // @GetMapping: 이 주소로 오는 GET 요청을 이 메서드가 처리한다
    @GetMapping("/internal/health")
    public ResponseEntity<Map<String, String>> health() {
        try {
            jdbcTemplate.queryForObject("SELECT 1", Integer.class);
            // Redis는 멈춰도 메모리로 대신하므로 준비 상태를 실패로 만들지 않고 상태만 알린다(배포 확인이 경고로 표시).
            return ResponseEntity.ok(Map.of("status", "UP", "redis", redis.status()));
        } catch (DataAccessException exception) {
            return ResponseEntity.status(503).body(Map.of("status", "DOWN"));
        }
    }

    /** API가 쓰는 운영 테이블(database.sql 구역 번호). 배포 확인 스크립트가 빠진 테이블을 경고로 알려 준다. */
    static final List<String> REQUIRED_TABLES = List.of(
            "TB_USER",
            "TB_CERTIFY",
            "TB_LTTOT_PBLANC_COMMENT",
            "TB_PAGE_VIEW",
            "TB_FAVORITE",
            "TB_MAIL_BUDGET",
            "TB_MAIL_ATTEMPT",
            "TB_REMINDER_DELIVERY",
            "TB_USAGE_EVENT",
            "TB_CALENDAR_FEED",
            "TB_RATE_POLL",
            "TB_PUSH_SUBSCRIPTION",
            "TB_PUSH_AREA_SEEN",
            "TB_PRICE_GAP",
            "TB_APT_COMPLEX_LOCATION",
            "TB_USER_PROFILE");
    /** 나중에 추가한 컬럼(database.sql 10·15·16번). 빠지면 'TB_X.COLUMN' 형태로 알린다. */
    static final List<String[]> REQUIRED_COLUMNS = List.of(
            new String[] {"TB_PAGE_VIEW", "REFERRER_HOST"},
            new String[] {"TB_PUSH_AREA_SEEN", "LAST_SEEN_DT"},
            new String[] {"TB_FAVORITE", "STAGE"});

    /**
     * 빠진 테이블 목록. 앞단 nginx가 /internal을 외부로 내보내지 않아 서버 안(127.0.0.1:8080)에서만 호출된다.
     * 일부 기능은 테이블이 없으면 숨겨지도록 만들어져 있어, 배포를 막지 않고 경고만 하기 위한 용도다.
     */
    @GetMapping("/internal/schema")
    public ResponseEntity<Map<String, Object>> schema() {
        try {
            List<String> missing = jdbcTemplate.execute((ConnectionCallback<List<String>>) connection -> {
                var meta = connection.getMetaData();
                List<String> absent = new ArrayList<>();
                for (String table : REQUIRED_TABLES) {
                    boolean found = false;
                    // DB 설정(lower_case_table_names)에 따라 이름이 소문자로 저장될 수 있어 두 가지를 다 찾아본다
                    for (String name : List.of(table, table.toLowerCase(Locale.ROOT))) {
                        try (var rows = meta.getTables(
                                connection.getCatalog(), connection.getSchema(), name, new String[] {"TABLE"})) {
                            if (rows.next()) {
                                found = true;
                                break;
                            }
                        }
                    }
                    if (!found) absent.add(table);
                }
                for (String[] column : REQUIRED_COLUMNS) {
                    if (absent.contains(column[0])) continue;
                    boolean found = false;
                    for (String[] name : List.of(
                            column,
                            new String[] {column[0].toLowerCase(Locale.ROOT), column[1].toLowerCase(Locale.ROOT)})) {
                        try (var rows =
                                meta.getColumns(connection.getCatalog(), connection.getSchema(), name[0], name[1])) {
                            if (rows.next()) {
                                found = true;
                                break;
                            }
                        }
                    }
                    if (!found) absent.add(column[0] + "." + column[1]);
                }
                return absent;
            });
            return ResponseEntity.ok(Map.of("missing", missing == null ? List.of() : missing));
        } catch (DataAccessException exception) {
            return ResponseEntity.status(503).body(Map.of("status", "DOWN"));
        }
    }
}
