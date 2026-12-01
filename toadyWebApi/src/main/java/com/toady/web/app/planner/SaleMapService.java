package com.toady.web.app.planner;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.toady.web.app.announcement.dto.AnnouncementListItem;
import com.toady.web.app.announcement.dto.AnnouncementSearch;
import com.toady.web.app.announcement.service.AnnouncementSearchService;
import com.toady.web.app.planner.research.AddressLocator;
import jakarta.annotation.PreDestroy;
import jakarta.validation.constraints.Pattern;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 위치 탭 지도에 함께 놓을 분양 공고: 청약 중·예정(맞춤 청약과 같은 EligibilityFeed)과
 * 최근 3년 안에 접수를 마쳤지만 아직 입주 전인 분양 완료 APT 공고(아직 매매 실거래가 없는 단지).
 * 위치는 주변 시세 비교와 같은 규칙(AddressLocator: 지번까지 일치할 때만 확정)으로 확인하고, 운영자 확인 주소가 있으면 먼저 쓴다(ConfirmedAddresses).
 * 지구·블록만 있는 주소는 지도에 놓지 않고 unlocated로 따로 돌려준다(화면은 목록으로만 보여 준다).
 * 위치 확인 결과는 하루 동안 기억하고, 시간 안에 못 끝낸 확인은 백그라운드에서 이어 간다(pending).
 * 위치 확인(카카오 호출)은 전용 스레드 3개에서 하고, 요청 스레드는 최대 4초만 기다린다.
 */
// @Service: 스프링 빈으로 등록한다. 안쪽 Api 클래스가 /api/v1/research/sales 요청을 받아 sales()를 부른다.
@Service
public class SaleMapService {
    /**
     * status: OPEN(청약 중) · UPCOMING(청약 예정) · DONE(분양 완료, 입주 전). moveIn: 입주 예정월(YYYY-MM, 없으면 null).
     * bcode·dong: 확정한 지번의 법정동(화면이 상세 탭과 같은 주변 시세 비교를 부를 때 쓴다).
     */
    public record Sale(
            String id,
            String type,
            String houseNm,
            String status,
            String start,
            String end,
            String moveIn,
            double lat,
            double lng,
            List<EligibilityFeed.Unit> units,
            String bcode,
            String dong) {}
    /** 지번으로 위치를 확정하지 못한 공고(지구·블록 주소 등). 지도에는 놓지 않는다. */
    public record Unlocated(String id, String houseNm, String status, String start) {}
    /** pending: 아직 위치 확인 중인 공고 수(화면은 잠시 뒤 다시 부른다). */
    public record Result(int pending, List<Sale> sales, List<Unlocated> unlocated) {}

    private static final Set<String> PROVINCE_PREFIXES = Set.of(
            "서울", "부산", "대구", "인천", "광주", "대전", "울산", "세종", "경기", "강원", "충청", "충북", "충남", "전라", "전북", "전남", "경상", "경북",
            "경남", "제주");
    /** 분양 완료 공고는 접수 시작일 기준 최근 3년, 시·군·구당 최대 300건까지 본다. */
    static final int PAST_YEARS = 3, MAX_PAST = 300;

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(SaleMapService.class);
    static final String DONE = "DONE";

    private final EligibilityFeed feed;
    private final AnnouncementSearchService search;
    private final AddressLocator locator;
    private final Clock clock;
    private final Cache<String, Optional<AddressLocator.Location>> located = CacheBuilder.newBuilder()
            .maximumSize(5000)
            .expireAfterWrite(1, TimeUnit.DAYS)
            .build();
    private final Cache<String, Boolean> failed = CacheBuilder.newBuilder()
            .maximumSize(5000)
            .expireAfterWrite(10, TimeUnit.MINUTES)
            .build();
    /** 시·군·구별 분양 완료 공고(하루에 한 번 바뀌는 자료라 1시간 기억한다). */
    private final Cache<String, List<EligibilityFeed.Item>> past = CacheBuilder.newBuilder()
            .maximumSize(300)
            .expireAfterWrite(1, TimeUnit.HOURS)
            .build();
    /** 숨김 목록이 바뀌면 분양 완료 공고 캐시를 비워 숨긴 공고가 지도에 최대 1시간 남지 않게 한다. */
    // @EventListener: HiddenAnnouncements가 알리는 Changed 이벤트를 받는다.
    @org.springframework.context.event.EventListener(HiddenAnnouncements.Changed.class)
    void onHiddenChanged() {
        past.invalidateAll();
    }

    private final Set<String> inFlight = ConcurrentHashMap.newKeySet();
    private final ThreadPoolExecutor pool = new ThreadPoolExecutor(
            3,
            3,
            30,
            TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(500),
            task -> {
                Thread thread = new Thread(task, "sale-locate");
                thread.setDaemon(true);
                return thread;
            },
            new ThreadPoolExecutor.AbortPolicy()); // 큐가 차면 예외 → inFlight에서 빼고 다음 요청에서 다시 맡긴다

    // @Autowired: 스프링이 쓸 생성자를 지정한다. 아래 생성자는 테스트용(시계 교체).
    @Autowired
    public SaleMapService(EligibilityFeed feed, AnnouncementSearchService search, AddressLocator locator) {
        this(feed, search, locator, Clock.system(ZoneId.of("Asia/Seoul")));
    }

    SaleMapService(EligibilityFeed feed, AnnouncementSearchService search, AddressLocator locator, Clock clock) {
        this.feed = feed;
        this.search = search;
        this.locator = locator;
        this.clock = clock;
        pool.allowCoreThreadTimeOut(true);
    }
    /** 운영자 확인 주소(관리자 '위치 확인'). 공고 상세와 같은 순서(확인 주소 → 공급 주소)로 위치를 정한다. */
    private ConfirmedAddresses confirmed = ConfirmedAddresses.NONE;
    // @Autowired(required=false) 메서드 주입: 생성자를 늘리지 않고 빈이 있을 때만 넣는다(테스트는 직접 넣는다).
    @Autowired(required = false)
    void useConfirmed(ConfirmedAddresses confirmed) {
        this.confirmed = confirmed == null ? ConfirmedAddresses.NONE : confirmed;
    }
    // @PreDestroy: 서버가 꺼질 때 위치 확인 스레드를 정리한다.
    @PreDestroy
    void close() {
        pool.shutdownNow();
    }

    /** 같은 시·군·구(법정동 코드 앞 5자리)에 있는 분양 공고. region: '경기 파주시'처럼 주소 글자로 먼저 좁힌다. */
    public Result sales(String bcode, String region) {
        if (!locator.enabled()) return new Result(0, List.of(), List.of());
        String lawd5 = bcode.substring(0, 5);
        List<String> names = municipalityNames(region);
        // 지역 글자가 없으면 시·군·구로 좁힐 수 없어 전국 공고를 카카오로 확인하게 된다. 새 조회 없이 빈 결과를 준다.
        if (names.isEmpty()) return new Result(0, List.of(), List.of());
        // '서울 중구'와 '부산 중구'처럼 같은 이름의 구·군이 섞이지 않도록 시·도도 맞춘다.
        // 시·도 비교는 AddressLocator.provinces(통합특별시는 옛 시·도로 푼다)로 하므로 region 글자를 그대로 넘긴다.
        String province = region == null ? "" : region.trim();
        LocalDate today = LocalDate.now(clock);
        @SuppressWarnings("unchecked")
        List<EligibilityFeed.Item> items =
                (List<EligibilityFeed.Item>) feed.cached(today).get("items");
        // 주소에 시·군·구 이름이 들어 있는 공고만 위치를 확인한다(전국 공고를 모두 조회하지 않게).
        List<EligibilityFeed.Item> nearby = new ArrayList<>(items.stream()
                .filter(item -> inRegion(item.address(), names, province))
                .toList());
        Set<String> current = nearby.stream().map(EligibilityFeed.Item::id).collect(Collectors.toSet());
        nearby.addAll(pastItems(names, province, today).stream()
                .filter(item -> !current.contains(item.id()))
                .toList());

        List<Future<?>> waiting = new ArrayList<>();
        for (EligibilityFeed.Item item : nearby) {
            String key = key(item);
            String operator = confirmed.of(item.id());
            if (located.getIfPresent(key) != null || failed.getIfPresent(key) != null || !inFlight.add(key)) continue;
            try {
                waiting.add(pool.submit(() -> {
                    try {
                        located.put(key, locator.locate(item.address(), operator));
                    } catch (Exception provider) {
                        failed.put(key, Boolean.TRUE);
                    } finally {
                        inFlight.remove(key);
                    }
                }));
            } catch (RejectedExecutionException full) {
                inFlight.remove(key);
            }
        }
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4);
        for (Future<?> future : waiting) {
            long left = deadline - System.nanoTime();
            if (left <= 0) break;
            try {
                future.get(left, TimeUnit.NANOSECONDS);
            } catch (TimeoutException late) {
                break;
            } catch (InterruptedException stop) {
                Thread.currentThread().interrupt();
                break;
            } catch (ExecutionException ignored) {
                /* 개별 실패는 위에서 기록 */
            }
        }
        List<Sale> sales = new ArrayList<>();
        List<Unlocated> unlocated = new ArrayList<>();
        int pending = 0;
        for (EligibilityFeed.Item item : nearby) {
            Optional<AddressLocator.Location> location = located.getIfPresent(key(item));
            if (location == null) {
                if (inFlight.contains(key(item))) pending++;
                continue;
            }
            if (location.isEmpty()) {
                unlocated.add(new Unlocated(item.id(), item.houseNm(), item.status(), item.start()));
                continue;
            }
            AddressLocator.Location at = location.get();
            if (!at.bcode().startsWith(lawd5) || !Double.isFinite(at.lat()) || !Double.isFinite(at.lng())) continue;
            sales.add(new Sale(
                    item.id(),
                    item.type(),
                    item.houseNm(),
                    item.status(),
                    item.start(),
                    item.end(),
                    item.moveIn(),
                    at.lat(),
                    at.lng(),
                    item.units(),
                    at.bcode(),
                    at.dong()));
        }
        return new Result(pending, sales, unlocated);
    }

    /** 최근 3년 안에 접수를 마친 같은 시·군·구의 APT 분양 공고 중 아직 입주 전인 것(상태 DONE). */
    private List<EligibilityFeed.Item> pastItems(List<String> names, String province, LocalDate today) {
        // '인천광역시 제물포구'와 '인천 제물포구'처럼 표기만 다른 지역이 같은 캐시를 쓰도록 시·도를 짧은 이름으로 맞춘다.
        String sido = AddressLocator.province(province);
        String cacheKey = (sido == null ? province : sido) + " " + String.join(" ", names) + "/" + today;
        List<EligibilityFeed.Item> cached = past.getIfPresent(cacheKey);
        if (cached != null) return cached;
        AnnouncementSearch query = new AnnouncementSearch();
        // 가장 좁은 이름(시·군·구의 마지막 단어)으로 찾고, 주소에 모든 이름이 들어 있는지 다시 확인한다.
        query.setKeyword(names.get(names.size() - 1));
        query.setStartDate(today.minusYears(PAST_YEARS));
        query.setEndDate(today);
        query.setSize(MAX_PAST);
        List<AnnouncementListItem> sources = new ArrayList<>(pastPage(query));
        // 개편 뒤 지역이면 예전 이름으로 적힌 공고도 찾는다(같은 공고가 두 번 들어와도 pastCandidates가 하나로 남긴다).
        for (String old : previousNames(names, province)) {
            query.setKeyword(old.split(" ")[1]);
            sources.addAll(pastPage(query));
        }
        List<AnnouncementListItem> finished = pastCandidates(sources, names, province, today);
        List<EligibilityFeed.Item> built = feed
                .items(
                        finished,
                        finished.stream()
                                .collect(Collectors.toMap(
                                        source ->
                                                source.type() + "/" + source.houseManageNo() + "/" + source.pblancNo(),
                                        source -> DONE,
                                        (a, b) -> a)))
                .stream()
                .filter(item -> beforeMoveIn(item.moveIn(), YearMonth.from(today)))
                .toList();
        past.put(cacheKey, built);
        return built;
    }

    /** 지난 공고 한 번 검색. 이름 일부만 맞춰 찾으므로(예: '동구'에 남동구) 상한을 넘으면 빠지는 공고가 있을 수 있어 로그를 남긴다. */
    private List<AnnouncementListItem> pastPage(AnnouncementSearch query) {
        var page = search.searchAll(query, List.of("apt"));
        if (page.getTotalElements() > MAX_PAST)
            log.warn(
                    "Sale map past search truncated: keyword={}, total={}, limit={}",
                    query.keyword(),
                    page.getTotalElements(),
                    MAX_PAST);
        return page.getContent();
    }

    /** 주소가 시·군·구 이름을 모두 담고, 접수(마지막 날)가 오늘 이전에 끝난 공고. 같은 주택관리번호는 최신 공고 하나만 남긴다. */
    static List<AnnouncementListItem> pastCandidates(
            List<AnnouncementListItem> sources, List<String> names, String province, LocalDate today) {
        Map<String, AnnouncementListItem> latest = new LinkedHashMap<>();
        for (AnnouncementListItem source : sources) {
            if (!inRegion(source.hssplyAdres(), names, province)) continue;
            LocalDate start = PlannerSummary.date(
                    source.rceptBgnde() == null ? "" : source.rceptBgnde().trim());
            LocalDate end = PlannerSummary.date(
                    source.rceptEndde() == null ? "" : source.rceptEndde().trim());
            LocalDate last = end == null ? start : end;
            if (last == null || !last.isBefore(today)) continue;
            latest.merge(
                    source.type() + "/" + source.houseManageNo(),
                    source,
                    (kept, next) -> String.valueOf(next.pblancNo()).compareTo(String.valueOf(kept.pblancNo())) > 0
                            ? next
                            : kept);
        }
        return List.copyOf(latest.values());
    }

    /** 입주 예정월이 이번 달 이후면 입주 전으로 본다. 입주 예정월이 없으면(미제공) 지도에 둔다. */
    static boolean beforeMoveIn(String moveIn, YearMonth now) {
        if (moveIn == null || !moveIn.matches("\\d{4}-\\d{2}")) return true;
        return !YearMonth.parse(moveIn).isBefore(now);
    }

    /**
     * 주소에 시·군·구 이름이 모두 들어 있고, 시·도를 알면 시·도도 같을 때. province: 시·도로 시작하는 글자('경기', '경기 파주시').
     * '전남광주통합특별시 북구'는 광주로 보아 '광주 북구'와 같은 지역, '전남 …'과는 다른 지역이다(Regions와 같은 판정).
     */
    static boolean inRegion(String address, List<String> names, String province) {
        if (inRegionAsWritten(address, names, province)) return true;
        // 지도 지역이 개편 뒤 이름('인천 제물포구')이면 예전 이름('인천 중구')으로 적힌 지난 공고도 후보로 둔다. 최종 판정은 법정동 코드가 한다.
        // 예전 이름은 낱말 단위로 맞춘다('남동구'가 '동구'로 걸리지 않게).
        if (address == null) return false;
        List<String> words = List.of(AddressLocator.normalize(address).split(" "));
        return previousNames(names, province).stream()
                .anyMatch(old -> words.contains(old.split(" ")[1])
                        && inRegionAsWritten(address, List.of(old.split(" ")[1]), old.split(" ")[0]));
    }
    /** 지도 지역(시·도 + 첫 시·군·구)이 이어받은 예전 시·군·구('인천 중구' 등). 없으면 빈 목록. */
    static List<String> previousNames(List<String> names, String province) {
        String sido = province == null ? null : AddressLocator.province(province);
        return sido == null || names.isEmpty() ? List.of() : Regions.predecessors(sido, names.get(0));
    }

    private static boolean inRegionAsWritten(String address, List<String> names, String province) {
        if (address == null || !(names.isEmpty() || names.stream().allMatch(address::contains))) return false;
        if (province == null
                || AddressLocator.provinces(province).isEmpty()
                || AddressLocator.provinces(address).isEmpty()) return true;
        return AddressLocator.sameProvince(province, address);
    }

    /** 공고 주소가 정정되거나 운영자 확인 주소가 바뀌면 다시 확인하도록 두 주소를 키에 넣는다. */
    private String key(EligibilityFeed.Item item) {
        String operator = confirmed.of(item.id());
        return item.id() + "|" + item.address() + "|" + (operator == null ? "" : operator);
    }

    /** '경기 파주시' → ['파주시'], '경기 수원시 영통구' → ['수원시', '영통구'], '세종특별자치시' → ['세종']. */
    static List<String> municipalityNames(String region) {
        if (region == null || region.isBlank()) return List.of();
        List<String> words = new ArrayList<>(List.of(region.trim().split("\\s+")));
        if (words.size() > 1 && PROVINCE_PREFIXES.stream().anyMatch(words.get(0)::startsWith)) words.remove(0);
        return words.stream().map(word -> word.startsWith("세종") ? "세종" : word).toList();
    }

    /** 지도 분양 공고 API. @RestController로 등록되는 중첩 클래스, @Validated로 @Pattern 검증을 켠다. */
    @RestController
    @Validated
    static class Api {
        private final SaleMapService service;

        Api(SaleMapService service) {
            this.service = service;
        }
        /** 지도 위 분양 공고(같은 시·군·구): 청약 중·예정과 분양 완료(입주 전). */
        @GetMapping("/api/v1/research/sales")
        public Result sales(
                @RequestParam @Pattern(regexp = "[0-9]{10}") String bcode,
                @RequestParam(required = false) @Pattern(regexp = "[가-힣]{2,10}( [가-힣]{1,10}){0,2}") String region) {
            return service.sales(bcode, region);
        }
    }
}
