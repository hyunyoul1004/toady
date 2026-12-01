package com.toady.web.apt.service;

import java.time.LocalDate;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(useMainMethod = SpringBootTest.UseMainMethod.ALWAYS)
@EnabledIfSystemProperty(named = "applyhome.integration.enabled", matches = "true")
class ApplyhomeBackfillIntegrationTest {

    @Autowired
    private ApplyhomeSyncService syncService;

    @Test
    void loadsSelectedAnnouncementDateRangeIntoMariaDb() {
        // 날짜 범위를 지정하지 않으면 오늘 기준 전후 한 달을 실제 DB에 동기화한다.
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Seoul"));
        String configuredStartDate = System.getProperty("applyhome.test.start-date", "");
        LocalDate startDate =
                configuredStartDate.isBlank() ? today.minusMonths(1) : LocalDate.parse(configuredStartDate);
        String configuredEndDate = System.getProperty("applyhome.test.end-date", "");
        LocalDate endDate = configuredEndDate.isBlank() ? today.plusMonths(1) : LocalDate.parse(configuredEndDate);

        syncService.synchronize(startDate, endDate);
    }
}
