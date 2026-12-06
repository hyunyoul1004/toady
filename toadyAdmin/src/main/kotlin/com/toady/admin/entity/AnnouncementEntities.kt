package com.toady.admin.entity

import jakarta.persistence.AttributeOverride
import jakarta.persistence.AttributeOverrides
import jakarta.persistence.Column
import jakarta.persistence.Convert
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.IdClass
import jakarta.persistence.MappedSuperclass
import jakarta.persistence.Table
import java.io.Serializable
import java.time.LocalDateTime

// 청약홈 공고(스케줄러가 채우는 수집 테이블, 관리자는 읽기만)와 공고별 운영 테이블.
// 공고는 5개 유형이 테이블이 따로 있고 주소·접수일 컬럼 이름만 조금씩 다르다.
// 공통 컬럼은 AnnouncementDetail에 두고, 이름이 다른 컬럼은 유형별 엔티티에서 @AttributeOverride로 바꾼다.
// 그래서 서비스는 유형과 상관없이 address·receiptStart·receiptEnd 같은 같은 이름으로 조회한다(AnnouncementTables 참고).

/** 공고·주택형 테이블의 키 앞부분(주택관리번호·공고번호). */
data class AnnouncementKey(
    var houseManageNo: String = "",
    var pblancNo: String = "",
) : Serializable

/** 공고 상세의 공통 컬럼. 날짜는 청약홈 값 그대로인 문자열이다(APT는 YYYY-MM-DD, 공공지원 민간임대·임의공급은 YYYYMMDD). */
@MappedSuperclass
abstract class AnnouncementDetail(
    @Id @Column(name = "HOUSE_MANAGE_NO") var houseManageNo: String = "",
    @Id @Column(name = "PBLANC_NO") var pblancNo: String = "",
    @Column(name = "HOUSE_NM") var houseNm: String? = null,
    @Column(name = "HOUSE_SECD_NM") var houseSecdNm: String? = null,
    @Column(name = "SUBSCRPT_AREA_CODE_NM") var subscrptAreaCodeNm: String? = null,
    /** 공급 위치 주소. 유형마다 컬럼 이름이 다르다. */
    @Column(name = "HSSPLY_ADRES") var address: String? = null,
    @Column(name = "TOT_SUPLY_HSHLDCO") var totSuplyHshldco: String? = null,
    @Column(name = "RCRIT_PBLANC_DE") var rcritPblancDe: String? = null,
    /** 청약 접수 시작·종료일. 유형마다 컬럼 이름이 다르다. */
    @Column(name = "SUBSCRPT_RCEPT_BGNDE") var receiptStart: String? = null,
    @Column(name = "SUBSCRPT_RCEPT_ENDDE") var receiptEnd: String? = null,
    @Column(name = "PRZWNER_PRESNATN_DE") var przwnerPresnatnDe: String? = null,
    @Column(name = "CNTRCT_CNCLS_BGNDE") var cntrctCnclsBgnde: String? = null,
    @Column(name = "MVN_PREARNGE_YM") var mvnPrearngeYm: String? = null,
    @Column(name = "PBLANC_URL") var pblancUrl: String? = null,
    /** 처음 저장된 시각(다시 수집해도 바뀌지 않는다). */
    @Column(name = "REG_DT") var regDt: LocalDateTime? = null,
)

/** APT 분양 공고. 접수일 컬럼 이름이 RCEPT_BGNDE·RCEPT_ENDDE다. */
@Entity
@Table(name = "TB_APT_LTTOT_PBLANC_DETAIL")
@IdClass(AnnouncementKey::class)
@AttributeOverrides(
    AttributeOverride(name = "receiptStart", column = Column(name = "RCEPT_BGNDE")),
    AttributeOverride(name = "receiptEnd", column = Column(name = "RCEPT_ENDDE")),
)
class AptDetailEntity : AnnouncementDetail()

/** 오피스텔·도시형 공고. 이 테이블은 주소가 HSSPLY_HSHLDCO 컬럼에 들어 있다(이름과 달리 공급 위치 주소). */
@Entity
@Table(name = "TB_URBTY_OFCTL_LTTOT_PBLANC_DETAIL")
@IdClass(AnnouncementKey::class)
@AttributeOverride(name = "address", column = Column(name = "HSSPLY_HSHLDCO"))
class UrbanDetailEntity : AnnouncementDetail()

/** 무순위·잔여세대 공고. */
@Entity
@Table(name = "TB_REMNDR_LTTOT_PBLANC_DETAIL")
@IdClass(AnnouncementKey::class)
class RemainingDetailEntity : AnnouncementDetail()

/** 공공지원 민간임대 공고(날짜 YYYYMMDD). */
@Entity
@Table(name = "TB_PBL_PVT_RENT_LTTOT_PBLANC_DETAIL")
@IdClass(AnnouncementKey::class)
class PublicRentalDetailEntity : AnnouncementDetail()

/** 임의공급 공고(날짜 YYYYMMDD). */
@Entity
@Table(name = "TB_OPT_LTTOT_PBLANC_DETAIL")
@IdClass(AnnouncementKey::class)
class OptionalDetailEntity : AnnouncementDetail()

/** 주택형 테이블의 키(주택관리번호·공고번호·모델번호). */
data class AnnouncementModelKey(
    var houseManageNo: String = "",
    var pblancNo: String = "",
    var modelNo: String = "",
) : Serializable

// 주택형(모델) 테이블. 유형마다 키와 컬럼이 달라(오피스텔·도시형만 ID 키, 면적 컬럼은 두 유형에만 있음) 공통 부모 없이 따로 둔다.
// 서비스는 label(주택형 이름)·area(전용면적)·households(공급 세대수)·amount(공급금액) 같은 이름으로 읽는다.

/** APT 주택형. 금액은 LTTOT_TOP_AMOUNT(최고 분양가, 만원). */
@Entity
@Table(name = "TB_APT_LTTOT_PBLANC_MDL")
@IdClass(AnnouncementModelKey::class)
class AptModelEntity(
    @Id @Column(name = "HOUSE_MANAGE_NO") var houseManageNo: String = "",
    @Id @Column(name = "PBLANC_NO") var pblancNo: String = "",
    @Id @Column(name = "MODEL_NO") var modelNo: String = "",
    @Column(name = "HOUSE_TY") var label: String? = null,
    @Column(name = "SUPLY_HSHLDCO") var households: String? = null,
    @Column(name = "LTTOT_TOP_AMOUNT") var amount: String? = null,
)

/** 오피스텔·도시형 주택형. 키는 내부 ID이고 MODEL_NO는 비어 있을 수 있다. */
@Entity
@Table(name = "TB_URBTY_OFCTL_LTTOT_PBLANC_MDL")
class UrbanModelEntity(
    @Id @Column(name = "ID") var id: Long = 0,
    @Column(name = "HOUSE_MANAGE_NO") var houseManageNo: String = "",
    @Column(name = "PBLANC_NO") var pblancNo: String = "",
    @Column(name = "MODEL_NO") var modelNo: String? = null,
    @Column(name = "TP") var label: String? = null,
    @Column(name = "EXCLUSE_AR") var area: String? = null,
    @Column(name = "SUPLY_HSHLDCO") var households: String? = null,
    @Column(name = "SUPLY_AMOUNT") var amount: String? = null,
)

/** 무순위·잔여세대 주택형. */
@Entity
@Table(name = "TB_REMNDR_LTTOT_PBLANC_MDL")
@IdClass(AnnouncementModelKey::class)
class RemainingModelEntity(
    @Id @Column(name = "HOUSE_MANAGE_NO") var houseManageNo: String = "",
    @Id @Column(name = "PBLANC_NO") var pblancNo: String = "",
    @Id @Column(name = "MODEL_NO") var modelNo: String = "",
    @Column(name = "HOUSE_TY") var label: String? = null,
    @Column(name = "SUPLY_HSHLDCO") var households: String? = null,
    @Column(name = "LTTOT_TOP_AMOUNT") var amount: String? = null,
)

/** 공공지원 민간임대 주택형. */
@Entity
@Table(name = "TB_PBL_PVT_RENT_LTTOT_PBLANC_MDL")
@IdClass(AnnouncementModelKey::class)
class PublicRentalModelEntity(
    @Id @Column(name = "HOUSE_MANAGE_NO") var houseManageNo: String = "",
    @Id @Column(name = "PBLANC_NO") var pblancNo: String = "",
    @Id @Column(name = "MODEL_NO") var modelNo: String = "",
    @Column(name = "TP") var label: String? = null,
    @Column(name = "EXCLUSE_AR") var area: String? = null,
    @Column(name = "SUPLY_HSHLDCO") var households: String? = null,
    @Column(name = "SUPLY_AMOUNT") var amount: String? = null,
)

/** 임의공급 주택형. */
@Entity
@Table(name = "TB_OPT_LTTOT_PBLANC_MDL")
@IdClass(AnnouncementModelKey::class)
class OptionalModelEntity(
    @Id @Column(name = "HOUSE_MANAGE_NO") var houseManageNo: String = "",
    @Id @Column(name = "PBLANC_NO") var pblancNo: String = "",
    @Id @Column(name = "MODEL_NO") var modelNo: String = "",
    @Column(name = "HOUSE_TY") var label: String? = null,
    @Column(name = "SUPLY_HSHLDCO") var households: String? = null,
    @Column(name = "LTTOT_TOP_AMOUNT") var amount: String? = null,
)

/** TB_APT_LTTOT_PBLANC_CMPET의 키. */
data class AptCompetitionKey(
    var houseManageNo: String = "",
    var pblancNo: String = "",
    var modelNo: String = "",
    var subscrptRankCode: String = "",
    var resideSecd: String = "",
) : Serializable

/** APT 경쟁률. 운영 상태 화면에서 행 수와 마지막 저장 시각만 센다. */
@Entity
@Table(name = "TB_APT_LTTOT_PBLANC_CMPET")
@IdClass(AptCompetitionKey::class)
class AptCompetitionEntity(
    @Id @Column(name = "HOUSE_MANAGE_NO") var houseManageNo: String = "",
    @Id @Column(name = "PBLANC_NO") var pblancNo: String = "",
    @Id @Column(name = "MODEL_NO") var modelNo: String = "",
    @Id @Column(name = "SUBSCRPT_RANK_CODE") var subscrptRankCode: String = "",
    @Id @Column(name = "RESIDE_SECD") var resideSecd: String = "",
    @Column(name = "REG_DT") var regDt: LocalDateTime? = null,
)

/** TB_APT_LTTOT_PBLANC_SCORE의 키. */
data class AptScoreKey(
    var houseManageNo: String = "",
    var pblancNo: String = "",
    var modelNo: String = "",
    var resideSecd: String = "",
) : Serializable

/** APT 당첨가점. 운영 상태 화면에서 행 수와 마지막 저장 시각만 센다. */
@Entity
@Table(name = "TB_APT_LTTOT_PBLANC_SCORE")
@IdClass(AptScoreKey::class)
class AptScoreEntity(
    @Id @Column(name = "HOUSE_MANAGE_NO") var houseManageNo: String = "",
    @Id @Column(name = "PBLANC_NO") var pblancNo: String = "",
    @Id @Column(name = "MODEL_NO") var modelNo: String = "",
    @Id @Column(name = "RESIDE_SECD") var resideSecd: String = "",
    @Column(name = "REG_DT") var regDt: LocalDateTime? = null,
)

/** TB_ANNOUNCEMENT_OVERRIDE의 키. 유형은 APT·PUBLIC_RENTAL처럼 대문자다. */
data class AnnouncementOverrideKey(
    var announcementType: String = "",
    var houseManageNo: String = "",
    var pblancNo: String = "",
) : Serializable

/** 공고 숨김·정정 안내·운영자가 확인한 위치 주소(database.sql 26·27번). 공고 원본은 바꾸지 않는다. */
@Entity
@Table(name = "TB_ANNOUNCEMENT_OVERRIDE")
@IdClass(AnnouncementOverrideKey::class)
class AnnouncementOverrideEntity(
    @Id @Column(name = "ANNOUNCEMENT_TYPE") var announcementType: String = "",
    @Id @Column(name = "HOUSE_MANAGE_NO") var houseManageNo: String = "",
    @Id @Column(name = "PBLANC_NO") var pblancNo: String = "",
    @Convert(converter = YnConverter::class) @Column(name = "HIDDEN_YN") var hidden: Boolean = false,
    @Column(name = "NOTICE") var notice: String? = null,
    @Column(name = "LOCATION_ADDRESS") var locationAddress: String? = null,
    @Column(name = "ADMIN_NAME") var adminName: String = "",
    @Column(name = "UPDATE_DT") var updateDt: LocalDateTime? = null,
)

/** TB_PRICE_GAP: API가 계산해 둔 공고별 주변 시세 비교 요약(만원 단위). */
@Entity
@Table(name = "TB_PRICE_GAP")
class PriceGapEntity(
    @Id @Column(name = "ANNOUNCEMENT_ID") var announcementId: String = "",
    @Column(name = "STATUS") var status: String = "",
    @Column(name = "DONG") var dong: String? = null,
    @Column(name = "AREA") var area: Int? = null,
    @Column(name = "SUPPLY_MANWON") var supplyManwon: Int? = null,
    @Column(name = "BASIS") var basis: String? = null,
    @Column(name = "CONFIDENCE") var confidence: String? = null,
    @Column(name = "Q1_MANWON") var q1Manwon: Int? = null,
    @Column(name = "Q3_MANWON") var q3Manwon: Int? = null,
    @Column(name = "COMPUTED_DT") var computedDt: LocalDateTime? = null,
)

/** TB_RATE_POLL의 키. */
data class RatePollKey(
    var announcementId: String = "",
    var visitorId: String = "",
) : Serializable

/**
 * TB_RATE_POLL: 경쟁률 예상 투표. 관리자는 공고 ID와 선택지만 읽을 수 있다(방문자 ID 권한 없음).
 * 엔티티를 통째로 읽지 말고 choice별 count(*)로만 조회한다.
 */
@Entity
@Table(name = "TB_RATE_POLL")
@IdClass(RatePollKey::class)
class RatePollEntity(
    @Id @Column(name = "ANNOUNCEMENT_ID") var announcementId: String = "",
    @Id @Column(name = "VISITOR_ID") var visitorId: String = "",
    @Column(name = "CHOICE") var choice: Int = 0,
)
