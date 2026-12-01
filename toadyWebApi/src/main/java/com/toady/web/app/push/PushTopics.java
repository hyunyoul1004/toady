package com.toady.web.app.push;

import com.toady.web.app.announcement.dto.AnnouncementListItem;
import com.toady.web.app.planner.LivingAreas;
import java.util.List;
import java.util.Optional;

/**
 * 생활권 외의 '새 공고' 알림 주제. 구독의 AREA_SLUGS에 생활권 slug와 함께 저장하고,
 * 새 공고 판정(TB_PUSH_AREA_SEEN)도 같은 방식으로 주제 slug 단위로 기록한다.
 * 상수와 정적 메서드만 있는 클래스다. PushController(구독 범위 검사)와 PushDigest(묶음 알림)가 쓴다.
 */
public final class PushTopics {
    private PushTopics() {}
    /** 알림 주제 하나. capitalOnly면 서울·경기·인천 공고만 포함한다. */
    public record Topic(String slug, String label, String url, boolean capitalOnly) {
        /** 무순위·잔여세대·임의공급 공고 중 이 주제에 들어가는 공고인지. */
        public boolean includes(AnnouncementListItem item) {
            if (!capitalOnly) return true;
            String region = item.regionName() == null ? "" : item.regionName().strip();
            String address =
                    item.hssplyAdres() == null ? "" : item.hssplyAdres().strip();
            return CAPITAL.stream().anyMatch(prefix -> region.startsWith(prefix) || address.startsWith(prefix));
        }
    }

    static final List<String> CAPITAL = List.of("서울", "경기", "인천");
    public static final List<Topic> ALL = List.of(
            new Topic("zupzup-capital", "수도권 줍줍", "/match/zupzup", true),
            new Topic("zupzup-all", "전국 줍줍", "/match/zupzup", false));

    /** 일요일 저녁 묶음에 다음 주(월~일) 접수 시작 공고 수를 알려 주는 주간 브리핑. 새 공고 판정과 무관하다. */
    public static final String WEEKLY = "weekly-brief";

    /** slug로 주제를 찾는다. */
    public static Optional<Topic> bySlug(String slug) {
        return ALL.stream().filter(topic -> topic.slug().equals(slug)).findFirst();
    }
    /** 구독 범위에 저장할 수 있는 slug: 생활권 또는 알림 주제. */
    public static boolean valid(String slug) {
        return LivingAreas.bySlug(slug).isPresent() || bySlug(slug).isPresent() || WEEKLY.equals(slug);
    }
    /** 알림의 '새 공고 모아보기' 버튼 주소. 구독자는 앱 사용자이므로 서버 공개 페이지가 아닌 앱 화면으로 보낸다(이번 주 화면, 생활권으로 거른 캘린더). */
    public static String url(String slug) {
        return WEEKLY.equals(slug) ? WEEKLY_URL : bySlug(slug).map(Topic::url).orElse("/?area=" + slug);
    }
    /** 주간 브리핑을 누르면 여는 곳. 브리핑 숫자가 다음 주 접수 시작 수라서 '이번 주 청약' 화면의 그 구역(id="week-next")으로 바로 내려간다. */
    public static final String WEEKLY_URL = "/this-week#week-next";
}
