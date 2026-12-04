package com.toady.web.app.operation;

import com.toady.web.core.util.SqlErrors;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Component;

/**
 * 관리자가 정한 공고 숨김·운영 안내(database.sql 26번 TB_ANNOUNCEMENT_OVERRIDE). 1분마다 다시 읽는다.
 * 키는 유형 이름(APT·PUBLIC_RENTAL 등)/주택관리번호/공고번호. 테이블이 없으면 숨김·안내가 없는 것으로 본다.
 * 공고 목록·상세를 만드는 쪽(공고 서비스)이 불러 숨긴 공고를 빼고 운영 안내 문구를 붙인다.
 * 표 전체를 메모리 맵으로 들고 있다가 1분마다 통째로 바꾼다. 다시 읽는 동안 다른 요청은 기다리지 않고 이전 값을 쓴다.
 */
// @Component: 빈 하나로 등록된다
@Component
public class AnnouncementOverrides {
    private static final Logger log = LoggerFactory.getLogger(AnnouncementOverrides.class);
    private static final long REFRESH_MS = 60_000;
    /**
     * 읽기에 실패하면 1분을 기다리지 않고 이만큼 뒤에 다시 읽는다(연속 실패마다 5초 → 15초 → 30초 → 60초, 성공하면 처음으로).
     * 한 번도 읽지 못한 동안은 늘리지 않고 5초 간격을 지킨다.
     * 시작 직후 한 번 실패해도 숨긴 공고가 1분 동안 보이지 않게 짧게 시작하고, DB 장애가 길어지면 간격을 늘려 DB를 두드리지 않는다.
     */
    static final long[] RETRY_MS = {5_000, 15_000, 30_000, 60_000};
    /** locationAddress: 운영자가 확인한 지번·도로명 주소(27번). 앱이 지도 검색으로 다시 검증한 뒤에만 쓴다. */
    public record Override(boolean hidden, String notice, String locationAddress) {
        public Override(boolean hidden, String notice) {
            this(hidden, notice, null);
        }
    }

    private final JdbcTemplate jdbc;
    private final LongSupplier clock;
    /** 한 번에 한 스레드만 다시 읽는다. 나머지는 기다리지 않고 마지막으로 읽은 값을 쓴다. */
    private final ReentrantLock loading = new ReentrantLock();
    /** 마지막으로 성공한 읽기 결과. 실패하면 바꾸지 않는다. */
    private volatile Map<String, Override> overrides = Map.of();
    /** 한 번이라도 읽기에 성공했는가. */
    private volatile boolean loaded;
    /** 이 시각(ms)부터 다시 읽는다. */
    private volatile long nextLoadAt;
    /** 연속 실패 횟수(다시 읽는 간격을 정한다). */
    private volatile int failures;

    // @Autowired: 스프링이 쓸 생성자. 아래 생성자는 시계를 바꿔 끼우는 테스트용.
    @Autowired
    public AnnouncementOverrides(JdbcTemplate jdbc) {
        this(jdbc, System::currentTimeMillis);
    }

    AnnouncementOverrides(JdbcTemplate jdbc, LongSupplier clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** 맵 키 "유형/주택관리번호/공고번호"를 만든다. */
    public static String key(String typeName, String houseManageNo, String pblancNo) {
        return typeName + "/" + houseManageNo + "/" + pblancNo;
    }

    public Override get(String typeName, String houseManageNo, String pblancNo) {
        return current().get(key(typeName, houseManageNo, pblancNo));
    }

    public boolean hidden(String typeName, String houseManageNo, String pblancNo) {
        Override value = get(typeName, houseManageNo, pblancNo);
        return value != null && value.hidden();
    }

    /** 한 유형의 숨긴 공고 (주택관리번호, 공고번호) 목록. 검색 조건에 쓴다. */
    public Set<String[]> hiddenOf(String typeName) {
        String prefix = typeName + "/";
        return current().entrySet().stream()
                .filter(e -> e.getValue().hidden() && e.getKey().startsWith(prefix))
                .map(e -> e.getKey().substring(prefix.length()).split("/", 2))
                .filter(p -> p.length == 2)
                .collect(Collectors.toSet());
    }

    /** 다음 호출에서 바로 다시 읽게 한다(실패 간격도 처음으로). */
    void refresh() {
        failures = 0;
        nextLoadAt = 0;
    }

    /** 지금 다시 읽기를 기다리는 간격(ms). 테스트용. */
    long retryDelay() {
        return nextLoadAt - clock.getAsLong();
    }

    /**
     * 숨김·안내 맵. 다시 읽을 때가 되면 한 스레드만 DB를 읽고, 그동안 다른 요청은 마지막으로 읽은 값을 바로 받는다.
     * DB 장애 중에 요청 스레드가 이 객체 앞에 줄지어 연결을 기다리지 않게 하기 위해서다.
     * 단, 아직 한 번도 읽지 못했다면(시작 직후) 진행 중인 읽기를 기다린다. 빈 맵을 먼저 주면 숨긴 공고가 그 사이에 보일 수 있다.
     */
    private Map<String, Override> current() {
        if (clock.getAsLong() < nextLoadAt) return overrides;
        if (loaded) {
            if (!loading.tryLock()) return overrides;
        } else {
            loading.lock();
        }
        try {
            long now = clock.getAsLong();
            if (now >= nextLoadAt) load(now);
            return overrides;
        } finally {
            loading.unlock();
        }
    }

    private void load(long now) {
        try {
            Map<String, Override> next = new HashMap<>();
            boolean withLocation = true;
            String sql =
                    "SELECT ANNOUNCEMENT_TYPE, HOUSE_MANAGE_NO, PBLANC_NO, HIDDEN_YN, NOTICE, LOCATION_ADDRESS FROM TB_ANNOUNCEMENT_OVERRIDE";
            // WHERE 1=0으로 행 없이 실행만 해 보고, LOCATION_ADDRESS 컬럼이 없는 예전 DB(27번 적용 전)면 그 컬럼 없이 읽는다.
            // 연결 실패 같은 다른 오류까지 '컬럼 없음'으로 보면 그 뒤 읽기가 성공했을 때 주소가 빠진 값을 1분 동안 쓰게 되므로 읽기 실패로 넘긴다.
            try {
                jdbc.queryForList(sql + " WHERE 1=0");
            } catch (DataAccessException probe) {
                if (!SqlErrors.missingColumn(probe)) throw probe;
                withLocation = false;
                sql =
                        "SELECT ANNOUNCEMENT_TYPE, HOUSE_MANAGE_NO, PBLANC_NO, HIDDEN_YN, NOTICE FROM TB_ANNOUNCEMENT_OVERRIDE";
            }
            final boolean location = withLocation;
            jdbc.query(sql, (RowCallbackHandler) r -> {
                String notice = r.getString(5), address = location ? r.getString(6) : null;
                next.put(
                        key(r.getString(1), r.getString(2), r.getString(3)),
                        new Override(
                                "Y".equals(r.getString(4)),
                                notice == null || notice.isBlank() ? null : notice.strip(),
                                address == null || address.isBlank() ? null : address.strip()));
            });
            overrides = Map.copyOf(next);
            loaded = true;
            failures = 0;
            nextLoadAt = now + REFRESH_MS;
        } catch (DataAccessException failure) {
            // 성공한 것처럼 1분을 미루지 않는다. 연속 실패 횟수에 따라 5초부터 늘려 가며 다시 읽는다. 이전 값(없으면 빈 맵)은 그대로 둔다.
            // 아직 한 번도 읽지 못했다면 간격을 늘리지 않고 5초마다 다시 읽는다. 그동안은 숨김을 거르지 못하므로(빈 맵) 최대한 빨리 채운다.
            long delay = loaded ? RETRY_MS[Math.min(failures, RETRY_MS.length - 1)] : RETRY_MS[0];
            failures++;
            nextLoadAt = now + delay;
            // 테이블이 아직 없는 DB(26번 적용 전)는 숨김이 없는 것으로 보고 조용히 넘어간다.
            if (!SqlErrors.missingTable(failure))
                log.warn(
                        "공고 숨김·안내를 읽지 못해 {}초 뒤 다시 읽습니다({}): {}",
                        delay / 1000,
                        loaded ? "이전 값 사용" : "아직 읽은 값 없음",
                        failure.getClass().getSimpleName());
        }
    }
}
