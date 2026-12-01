package com.toady.web.app.announcement.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;

/**
 * 공고 목록 조회에 사용하는 지역·키워드·기간 필터와 페이지 조건입니다.
 * 컨트롤러가 @ModelAttribute로 받는다. 쿼리 문자열(?keyword=…&page=0)을 이름이 같은 setter로 채우므로
 * record가 아닌 일반 클래스로 두었다. regionCode()처럼 이름만 있는 메서드는 서비스 코드에서 짧게 읽으려고 둔 것이다.
 */
public class AnnouncementSearch {
    @Schema(description = "공급지역코드", example = "011")
    private String regionCode;

    @Schema(description = "주택명 검색어", example = "자이")
    // @Size: 검증 규칙. 컨트롤러의 @Valid가 검사하고, 어기면 400으로 응답한다.
    @Size(max = 50)
    private String keyword;

    @Schema(description = "청약접수 시작일 조회 시작일(YYYY-MM-DD)", example = "2026-10-01")
    // @DateTimeFormat(ISO.DATE): "2026-10-01" 같은 문자열을 LocalDate로 바꿔 받는다.
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    private LocalDate startDate;

    @Schema(description = "청약접수 시작일 조회 종료일(YYYY-MM-DD)", example = "2026-10-31")
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    private LocalDate endDate;

    @Schema(
            description =
                    "true면 startDate~endDate를 접수 시작일이 아니라 접수 기간(시작일~종료일)과 겹치는지로 본다. 달력이 지난달에 시작해 이번 달까지 접수하는 공고를 함께 받을 때 쓴다.",
            example = "true")
    private boolean overlap;

    @Schema(description = "조회할 페이지(0부터 시작, 통합 목록은 (page+1)×size 최대 1000)", minimum = "0", example = "0")
    // @Min·@Max: 숫자 범위 검증. 너무 큰 페이지 범위는 서비스가 한 번 더 막는다.
    @Min(0)
    private int page;

    @Schema(description = "페이지당 조회 건수(1~100)", minimum = "1", maximum = "100", example = "20")
    @Min(1)
    @Max(100)
    private int size = 20;

    public String regionCode() {
        return regionCode;
    }

    public String getRegionCode() {
        return regionCode;
    }

    public void setRegionCode(String regionCode) {
        this.regionCode = regionCode;
    }

    public String keyword() {
        return keyword;
    }

    public String getKeyword() {
        return keyword;
    }

    public void setKeyword(String keyword) {
        this.keyword = keyword;
    }

    public LocalDate startDate() {
        return startDate;
    }

    public LocalDate getStartDate() {
        return startDate;
    }

    public void setStartDate(LocalDate startDate) {
        this.startDate = startDate;
    }

    public LocalDate endDate() {
        return endDate;
    }

    public LocalDate getEndDate() {
        return endDate;
    }

    public void setEndDate(LocalDate endDate) {
        this.endDate = endDate;
    }

    public boolean overlap() {
        return overlap;
    }

    public boolean isOverlap() {
        return overlap;
    }

    public void setOverlap(boolean overlap) {
        this.overlap = overlap;
    }

    public int page() {
        return page;
    }

    public int getPage() {
        return page;
    }

    public void setPage(int page) {
        this.page = page;
    }

    public int size() {
        return size;
    }

    public int getSize() {
        return size;
    }

    public void setSize(int size) {
        this.size = size;
    }
}
