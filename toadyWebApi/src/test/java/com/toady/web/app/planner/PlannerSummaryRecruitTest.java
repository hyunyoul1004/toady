package com.toady.web.app.planner;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 관심 공고 요약의 이번 모집 세대(주택형별 일반+특별 합). 웹 supplyScale.recruitHouseholds와 같은 계산이어야 한다. */
class PlannerSummaryRecruitTest {
    @Test
    void sumsGeneralAndSpecialSupplyPerModel() {
        var models = List.<Map<String, Object>>of(
                Map.of("suplyHshldco", "40", "spsplyHshldco", "20"),
                Map.of("suplyHshldco", "1,000", "spsplyHshldco", "5"));
        assertEquals(1065L, PlannerSummary.recruitHouseholds(models));
    }

    @Test
    void emptyOrZeroModelsGiveNoRecruitCount() {
        assertNull(PlannerSummary.recruitHouseholds(List.of()));
        assertNull(PlannerSummary.recruitHouseholds(null));
        assertNull(PlannerSummary.recruitHouseholds(List.of(Map.of("suplyHshldco", "", "spsplyHshldco", "x"))));
    }
}
