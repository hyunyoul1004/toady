package com.toady.web.app.announcement.entity;

import com.toady.web.app.announcement.entity.id.PublicRentalCompetitionId;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Comment;

/**
 * 공공지원 민간임대 공고의 공급유형별 경쟁률을 매핑합니다.
 * 테이블: TB_PBL_PVT_RENT_LTTOT_PBLANC_CMPET, 키: PublicRentalCompetitionId(주택관리번호·공고번호·모델번호·공급유형 코드).
 * 스케줄러가 청약홈 결과를 매일 다시 받아 채운다. 이 API는 읽기만 한다.
 * AnnouncementCompetitionService가 읽고, 컨트롤러가 엔티티 목록을 그대로 JSON으로 내보낸다.
 * 건수·경쟁률도 숫자로 바꾸지 않고 청약홈 값 그대로 문자열로 둔다.
 */
// @Entity: JPA가 관리하는 클래스. 객체 하나가 테이블 한 행이다.
@Entity
// @Table: 매핑할 테이블 이름.
@Table(name = "TB_PBL_PVT_RENT_LTTOT_PBLANC_CMPET")
// @Comment(Hibernate): 스키마를 자동 생성할 때 넣는 설명이다. 이 프로젝트는 ddl-auto: none이라 읽는 사람을 위한 메모 역할만 한다.
@Comment("공공지원 민간임대 경쟁률")
// @IdClass: 키가 컬럼 여러 개라 키 클래스를 따로 둔다. 아래 @Id가 붙은 필드들이 모여 하나의 키가 된다.
@IdClass(PublicRentalCompetitionId.class)
// @Getter(Lombok): getter만 만든다. 읽기 전용이라 setter는 두지 않았다. 응답 JSON도 getter로 만들어진다.
@Getter
// @NoArgsConstructor(PROTECTED): JPA가 조회 결과로 객체를 만들 때 쓰는 빈 생성자. protected라 다른 코드에서 빈 객체를 함부로 만들지 못한다.
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PublicRentalCompetitionEntity {
    // @Id가 붙은 필드들(주택관리번호·공고번호·모델번호·공급유형 코드)이 모여 복합키가 된다. @Column은 필드와 컬럼 이름을 잇는다.
    @Id
    @Column(name = "HOUSE_MANAGE_NO", length = 40)
    private String houseManageNo;

    @Id
    @Column(name = "PBLANC_NO", length = 40)
    private String pblancNo;

    @Id
    @Column(name = "MODEL_NO", length = 4)
    private String modelNo;

    @Id
    @Column(name = "SPSPLY_KND_CODE", length = 2)
    private String spsplyKndCode;

    @Column(name = "HOUSE_TY", length = 17)
    private String houseTy;

    @Column(name = "SUPLY_HSHLDCO", length = 10)
    private String suplyHshldco;

    @Column(name = "SPSPLY_KND_NM", length = 200)
    private String spsplyKndNm;

    @Column(name = "SPSPLY_KND_HSHLDCO", length = 10)
    private String spsplyKndHshldco;

    @Column(name = "REQ_CNT", length = 20)
    private String reqCnt;

    @Column(name = "CMPET_RATE", length = 20)
    private String cmpetRate;
    // insertable·updatable = false: JPA는 이 컬럼에 값을 쓰지 않는다. 등록일시는 DB 기본값(CURRENT_TIMESTAMP)이 채운다.
    @Column(name = "REG_DT", insertable = false, updatable = false)
    private LocalDateTime regDt;
}
