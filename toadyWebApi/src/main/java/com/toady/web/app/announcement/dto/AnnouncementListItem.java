package com.toady.web.app.announcement.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 여러 공고 유형의 결과를 통합 목록에서 공통으로 표현합니다.
 * 유형마다 엔티티 필드 이름이 달라서 AnnouncementListMapper가 이 한 가지 모양으로 바꾼다.
 * GET /api/v1/announcements(통합 목록) 응답의 content 항목이다. 특별공급·순위별 접수일은 APT에만 있고 나머지는 null이다.
 * 그날 신청할 수 있는지는 ApplyDays가 이 필드들로 판정한다(웹 applyDays.js와 같은 규칙).
 */
@Schema(description = "전체 공고 통합 목록 항목")
public record AnnouncementListItem(
        @Schema(description = "공고 유형", example = "apt") String type,
        @Schema(description = "주택관리번호", example = "2025000123") String houseManageNo,
        @Schema(description = "공고번호", example = "2025000123") String pblancNo,
        @Schema(description = "주택명", example = "래미안 아파트") String houseNm,
        @Schema(description = "주택구분코드", example = "05") String houseSecd,
        @Schema(description = "주택구분코드명", example = "민영") String houseSecdNm,
        @Schema(description = "공급지역코드", example = "011") String regionCode,
        @Schema(description = "공급지역명", example = "서울특별시") String regionName,
        @Schema(description = "공급위치 주소") String hssplyAdres,
        @Schema(description = "공급위치 우편번호", example = "12345") String hssplyZip,
        @Schema(description = "청약접수 시작일", example = "2026-10-01") String rceptBgnde,
        @Schema(description = "청약접수 종료일", example = "2026-10-10") String rceptEndde,
        @Schema(description = "특별공급 접수 시작일(APT만, 나머지 유형은 null)", example = "2026-10-01") String spsplyRceptBgnde,
        @Schema(description = "특별공급 접수 종료일(APT만, 나머지 유형은 null)", example = "2026-10-01") String spsplyRceptEndde,
        @Schema(description = "1순위 해당지역 접수시작일") String gnrlRnk1CrspareaRcptde,
        @Schema(description = "1순위 해당지역 접수종료일") String gnrlRnk1CrspareaEndde,
        @Schema(description = "1순위 경기지역 접수시작일") String gnrlRnk1EtcGgRcptde,
        @Schema(description = "1순위 경기지역 접수종료일") String gnrlRnk1EtcGgEndde,
        @Schema(description = "1순위 기타지역 접수시작일") String gnrlRnk1EtcAreaRcptde,
        @Schema(description = "1순위 기타지역 접수종료일") String gnrlRnk1EtcAreaEndde,
        @Schema(description = "2순위 해당지역 접수시작일") String gnrlRnk2CrspareaRcptde,
        @Schema(description = "2순위 해당지역 접수종료일") String gnrlRnk2CrspareaEndde,
        @Schema(description = "2순위 경기지역 접수시작일") String gnrlRnk2EtcGgRcptde,
        @Schema(description = "2순위 경기지역 접수종료일") String gnrlRnk2EtcGgEndde,
        @Schema(description = "2순위 기타지역 접수시작일") String gnrlRnk2EtcAreaRcptde,
        @Schema(description = "2순위 기타지역 접수종료일") String gnrlRnk2EtcAreaEndde,
        @Schema(description = "공급규모") String totalSupplyHouseholds,
        @Schema(description = "삭제되지 않은 댓글과 답글 수") long commentCount,
        @Schema(
                        description = "접수처. LH청약플러스에서 접수하는 공고면 LH, 청약홈 접수면 null(ReceiptChannel)",
                        example = "LH",
                        nullable = true)
                String receiptChannel) {
    /** 접수처 없이 만드는 예전 모양(청약홈 접수). APT가 아닌 유형과 테스트가 쓴다. */
    public AnnouncementListItem(
            String type,
            String houseManageNo,
            String pblancNo,
            String houseNm,
            String houseSecd,
            String houseSecdNm,
            String regionCode,
            String regionName,
            String hssplyAdres,
            String hssplyZip,
            String rceptBgnde,
            String rceptEndde,
            String spsplyRceptBgnde,
            String spsplyRceptEndde,
            String gnrlRnk1CrspareaRcptde,
            String gnrlRnk1CrspareaEndde,
            String gnrlRnk1EtcGgRcptde,
            String gnrlRnk1EtcGgEndde,
            String gnrlRnk1EtcAreaRcptde,
            String gnrlRnk1EtcAreaEndde,
            String gnrlRnk2CrspareaRcptde,
            String gnrlRnk2CrspareaEndde,
            String gnrlRnk2EtcGgRcptde,
            String gnrlRnk2EtcGgEndde,
            String gnrlRnk2EtcAreaRcptde,
            String gnrlRnk2EtcAreaEndde,
            String totalSupplyHouseholds,
            long commentCount) {
        this(
                type,
                houseManageNo,
                pblancNo,
                houseNm,
                houseSecd,
                houseSecdNm,
                regionCode,
                regionName,
                hssplyAdres,
                hssplyZip,
                rceptBgnde,
                rceptEndde,
                spsplyRceptBgnde,
                spsplyRceptEndde,
                gnrlRnk1CrspareaRcptde,
                gnrlRnk1CrspareaEndde,
                gnrlRnk1EtcGgRcptde,
                gnrlRnk1EtcGgEndde,
                gnrlRnk1EtcAreaRcptde,
                gnrlRnk1EtcAreaEndde,
                gnrlRnk2CrspareaRcptde,
                gnrlRnk2CrspareaEndde,
                gnrlRnk2EtcGgRcptde,
                gnrlRnk2EtcGgEndde,
                gnrlRnk2EtcAreaRcptde,
                gnrlRnk2EtcAreaEndde,
                totalSupplyHouseholds,
                commentCount,
                null);
    }

    /** 댓글 수만 채운 새 객체를 돌려준다. AnnouncementCommentCountService가 페이지를 만든 뒤 한 번에 채운다. */
    public AnnouncementListItem withCommentCount(long count) {
        return new AnnouncementListItem(
                type,
                houseManageNo,
                pblancNo,
                houseNm,
                houseSecd,
                houseSecdNm,
                regionCode,
                regionName,
                hssplyAdres,
                hssplyZip,
                rceptBgnde,
                rceptEndde,
                spsplyRceptBgnde,
                spsplyRceptEndde,
                gnrlRnk1CrspareaRcptde,
                gnrlRnk1CrspareaEndde,
                gnrlRnk1EtcGgRcptde,
                gnrlRnk1EtcGgEndde,
                gnrlRnk1EtcAreaRcptde,
                gnrlRnk1EtcAreaEndde,
                gnrlRnk2CrspareaRcptde,
                gnrlRnk2CrspareaEndde,
                gnrlRnk2EtcGgRcptde,
                gnrlRnk2EtcGgEndde,
                gnrlRnk2EtcAreaRcptde,
                gnrlRnk2EtcAreaEndde,
                totalSupplyHouseholds,
                count,
                receiptChannel);
    }
}
