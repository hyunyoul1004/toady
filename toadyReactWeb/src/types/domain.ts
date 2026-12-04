/**
 * @file domain.ts
 * @description 여러 화면·규칙 파일이 함께 쓰는 TOADY 도메인 타입(값 없이 타입만 있다. node 테스트에서 가져와도 지워진다).
 * 서버 JSON과 맞물리는 타입은 필드 이름을 서버 record(toadyWebApi …/app/planner/*.java)와 똑같이 둔다.
 * 서버 LocalDate는 'YYYY-MM-DD' 문자열, Long·Integer는 number(null 가능)로 받는다.
 */

/** 공고 ID: '유형/주택관리번호/공고번호'(예: 'apt/2026000472/2026000472'). 형식 검사는 plannerUtils.ID_PATTERN. */
export type AnnouncementId = string;

/** 공고 유형 경로값(주소·관심 공고 ID의 첫 칸). */
export type AnnouncementType = 'apt' | 'urban' | 'remaining' | 'public-rental' | 'optional';

/** 'YYYY-MM-DD' 날짜 문자열(한국 날짜). 타입으로 형식을 강제하지는 않고 뜻만 적는다. */
export type IsoDate = string;

/** 서버 접수 상태(공개 목록·이번 주 청약·같은 지역 공고의 status). */
export type ReceiptStatus = 'OPEN' | 'UPCOMING' | 'CLOSED';

/** 접수처: LH청약플러스 접수면 'LH', 청약홈 접수면 null(서버 ReceiptChannel과 같은 판정). */
export type ReceiptChannelCode = 'LH' | null;

/** 일정 하나(서버 PlannerSummary.Event). */
export interface ScheduleEvent {
  label: string;
  date: IsoDate;
}

/**
 * 관심 공고 요약(서버 PlannerSummary.Summary).
 * supply는 전체 세대 문구나 숫자, recruitSupply는 이번 모집 세대(APT 주택형별 일반+특별 합).
 * 기기에 저장된 예전 요약에는 뒤쪽 필드(minPriceManwon 이후)가 없을 수 있어 선택 필드로 둔다.
 */
export interface PlannerSummary {
  id: AnnouncementId;
  houseNm: string;
  address: string;
  supply: string;
  housingType: string;
  startDate: IsoDate | null;
  endDate: IsoDate | null;
  winnerDate: IsoDate | null;
  priceSummary: string;
  events: ScheduleEvent[];
  unavailable: boolean;
  minPriceManwon?: number | null;
  maxPriceManwon?: number | null;
  moveInMonth?: string | null;
  receiptChannel?: ReceiptChannelCode;
  recruitSupply?: number | null;
}

/** 관심 공고 한 건(서버 PlannerService.Favorite). stage: 0 관심 · 1 신청 예정 · 2 신청 완료 · 3 당첨 · 4 미당첨 · 5 계약 완료. */
export interface Favorite {
  id: AnnouncementId;
  note: string;
  checklist: number;
  emailEnabled: boolean;
  stage: number;
  summary: PlannerSummary;
}

/** 생활권(서버 LivingAreas.Area). scope는 생활권이 속한 시·군 이름. */
export interface LivingArea {
  slug: string;
  label: string;
  aliases: string[];
  terms: string[];
  description: string;
  scope: string[];
}

/** 앱 상세 '같은 지역 다른 공고' 한 줄(서버 PublicAnnouncementPage.NearbyItem). 날짜는 'YYYY-MM-DD' 또는 null. */
export interface NearbyItem {
  id: AnnouncementId;
  houseNm: string;
  typeLabel: string;
  houseKind: string;
  status: ReceiptStatus;
  start: IsoDate | null;
  end: IsoDate | null;
  announced: IsoDate | null;
  address: string;
}

/** 같은 지역 다른 공고 응답(서버 PublicAnnouncementPage.NearbyResponse). scope: 'district' | 'sido'. */
export interface NearbyResponse {
  regionLabel: string;
  regionPath: string | null;
  scope: string;
  items: NearbyItem[];
}

/** '이번 주 청약' 목록 한 줄(서버 PublicCollectionPages.WeeklyItem). */
export interface WeeklyItem {
  id: AnnouncementId;
  type: string;
  houseNm: string;
  houseKind: string;
  address: string;
  start: IsoDate | null;
  end: IsoDate | null;
  status: ReceiptStatus;
  region: string;
  /** 예전 서버 응답에는 없다(appliesToday가 status로 대신한다). */
  applyToday?: boolean;
  nextApplyDay?: IsoDate | null;
}

/** 이번 주 당첨자 발표(서버 PublicCollectionPages.WeeklyWinner). */
export interface WeeklyWinner {
  id: AnnouncementId;
  houseNm: string;
  address: string;
  date: IsoDate;
}

/** 이번 주 접수 건수(서버 PublicCollectionPages.WeekStatus). */
export interface WeekStatus {
  total: number;
  open: number;
  upcoming: number;
  closed: number;
}

/** '이번 주 청약' 응답(서버 PublicCollectionPages.WeeklySummary). */
export interface WeeklySummary {
  monday: IsoDate;
  sunday: IsoDate;
  nextMonday: IsoDate;
  nextSunday: IsoDate;
  today: IsoDate;
  current: WeeklyItem[];
  winners: WeeklyWinner[];
  nextWeek: WeeklyItem[];
  counts: WeekStatus;
}

/** 서버·저장소에서 받은, 아직 모양을 모르는 객체. 필드를 읽을 때마다 값을 확인한다. */
export type Loose = Record<string, unknown>;

/** 청약홈 원본 필드를 그대로 담은 공고 상세·목록 행(필드 이름이 유형마다 달라 이름으로만 읽는다). */
export type RawAnnouncement = Record<string, unknown>;

/** 분양가·주변 시세 차이 요약(서버 PriceGapStore.Gap). text는 '약 1.0억~1.4억 낮음' 또는 '비슷'. */
export interface PriceGap {
  id: AnnouncementId;
  area: number;
  supply: number;
  scope: string;
  basis: string;
  basisCount: number;
  confidence: string;
  q1: number;
  q3: number;
  diffLow: number;
  diffHigh: number;
  months: number;
  dong: string;
  tone: string;
  text: string;
  computedDate: IsoDate;
}

/** 자격 판정용 주택형(서버 EligibilityFeed.Unit). */
export interface EligibilityUnit {
  type: string;
  area: number | null;
  general: number | null;
  special: number | null;
  amountManwon: number | null;
  supplyArea?: number | null;
}

/** 특별공급 유형별 세대수 합계(서버 EligibilityFeed.Special). */
export interface EligibilitySpecial {
  newlywed: number;
  firstLife: number;
  multiChild: number;
  oldParents: number;
  youth: number;
  newborn: number;
  institution: number;
}

/**
 * 공고 한 건의 자격 판정 재료(서버 EligibilityFeed.Item).
 * national: 국민주택, speculative: 투기과열지구, adjusted: 조정대상지역, priceCap: 분양가상한제.
 */
export interface EligibilityItem {
  id: AnnouncementId;
  type: string;
  /** 수집 원본에 값이 없으면 서버가 null을 보낸다. */
  houseNm: string | null;
  address: string | null;
  region: string | null;
  status: ReceiptStatus;
  start: IsoDate | null;
  end: IsoDate | null;
  specialStart: IsoDate | null;
  rank1: IsoDate | null;
  rank1Gg: IsoDate | null;
  rank1Etc: IsoDate | null;
  rank2: IsoDate | null;
  winner: IsoDate | null;
  contract: IsoDate | null;
  moveIn: string | null;
  totalSupply: number | null;
  national: boolean;
  speculative: boolean;
  adjusted: boolean;
  priceCap: boolean;
  special: EligibilitySpecial | null;
  units: EligibilityUnit[];
  gap: PriceGap | null;
}
