/**
 * @file supplyScale.ts
 * @description 상세 '공급 규모' 계산(순수 함수, 별칭 import 없음 → node 테스트 가능).
 * 청약홈 공고의 공급 규모(TOT_SUPLY_HSHLDCO)는 단지 전체 세대일 때가 있다. 사전청약 당첨자 몫처럼 이번에 모집하지 않는
 * 세대가 들어 있으면 주택형 표의 일반+특별 합(이번 모집 세대)보다 크다(예: 전체 300세대, 주택형 합 105세대).
 * 두 숫자가 다르면 '이번 모집 105세대 (전체 300세대)'처럼 나눠 보여 준다.
 * 상세 요약 칸·공고 기본 정보·이미지 저장이 모두 이 함수를 써서 같은 숫자를 보여 준다.
 */

/** 숫자나 '1,234' 같은 글자 → 양의 정수. 아니면 null. */
const positive = (value: unknown): number | null => {
  const number = Number(
    String(value ?? '')
      .replace(/,/g, '')
      .trim()
  );
  return Number.isFinite(number) && number > 0 ? Math.round(number) : null;
};
const fmt = (number: number) => number.toLocaleString('ko-KR');

/** 주택형 한 줄(일반·특별 공급 세대). */
export interface SupplyModel {
  suplyHshldco?: unknown;
  gnsplyHshldco?: unknown;
  spsplyHshldco?: unknown;
}
export interface SupplyScale {
  value: number | null;
  total: number | null;
  recruit: number | null;
  split: boolean;
  text: string;
  short: string;
  note: string;
}

/** 세대 수 한 칸: '1,234' 같은 쉼표를 빼고 정수로 읽는다. 비었거나 정수가 아니거나 음수면 0(서버 PlannerSummary.households와 같다). */
const households = (value: unknown): number => {
  const digits = value == null ? '' : String(value).replace(/,/g, '').trim();
  if (!/^[+-]?\d+$/.test(digits)) return 0;
  return Math.max(0, Number(digits));
};
/** 비어 있지 않은 첫 값(서버 PlannerSummary.value처럼 null·빈 글자는 건너뛴다). */
const firstFilled = (...values: unknown[]): unknown =>
  values.find(value => value != null && String(value).trim() !== '') ?? '';

/**
 * 주택형 목록(상세 응답 models)의 일반+특별 공급 세대 합. 주택형이 없거나 합이 0이면 null.
 * 서버 PlannerSummary.recruitHouseholds와 같은 계산이다(상세·이미지 저장·관심 공고 비교표가 같은 숫자를 보여 주게).
 * 일반 공급(suplyHshldco)이 비어 있으면 gnsplyHshldco를 쓴다.
 */
export function recruitHouseholds(models: SupplyModel[] | null | undefined = []): number | null {
  if (!Array.isArray(models) || !models.length) return null;
  const sum = models.reduce(
    (acc, model) =>
      acc + households(firstFilled(model.suplyHshldco, model.gnsplyHshldco)) + households(model.spsplyHshldco),
    0
  );
  return sum > 0 ? sum : null;
}

/**
 * 전체 공급 세대(total)·이번 모집 세대(recruit) → 표시 정보.
 * - split: 이번 모집이 전체보다 적을 때 true. value는 이번 모집 세대, total은 전체 세대.
 * - 한쪽만 있으면 그 숫자를 그대로 쓴다(이번 모집이 전체보다 많으면 숫자가 어긋난 자료라 전체를 쓴다).
 * 반환: { value, total, recruit, split, text, short, note }
 *   text: '이번 모집 105세대 (전체 300세대)' | '300세대' | '미제공', short: 요약 칸 아래 작은 글('전체 300세대 중')
 */
export function supplyScale({ total, recruit }: { total?: unknown; recruit?: unknown } = {}): SupplyScale {
  const all = positive(total);
  const now = positive(recruit);
  if (all && now && now < all) {
    return {
      value: now,
      total: all,
      recruit: now,
      split: true,
      text: `이번 모집 ${fmt(now)}세대 (전체 ${fmt(all)}세대)`,
      short: `전체 ${fmt(all)}세대 중 이번 모집`,
      note: '전체 세대에는 사전청약 당첨자 몫 등 이번에 모집하지 않는 세대가 들어 있을 수 있어요.',
    };
  }
  const value = all || now;
  return {
    value: value || null,
    total: all,
    recruit: now,
    split: false,
    text: value ? `${fmt(value)}세대` : '미제공',
    short: '',
    note: '',
  };
}

/** 공급 규모에 쓰는 상세 필드. 상세 응답 전체를 그대로 넘기므로 다른 필드도 받는다. */
export interface SupplyDetail {
  totSuplyHshldco?: unknown;
  totalSupplyHouseholds?: unknown;
  recruitHouseholds?: unknown;
  [field: string]: unknown;
}
/**
 * 상세(subscriptDetail) → 공급 규모. announcementApi가 넣은 recruitHouseholds와 totSuplyHshldco를 쓴다.
 */
export function detailSupplyScale(detail: SupplyDetail = {}): SupplyScale {
  return supplyScale({
    total: detail.totSuplyHshldco ?? detail.totalSupplyHouseholds,
    recruit: detail.recruitHouseholds,
  });
}

/**
 * 상세 요약 칸(ResearchPanel '공급 규모')용: 큰 숫자·단위·작은 글. 숫자는 supplyScale의 value(text와 같은 숫자)만 쓴다.
 * caption: 나눠 보일 때는 '전체 N세대 중 이번 모집', 아니면 fallback(주택 구분 등).
 */
export function supplyMetric(scale: SupplyScale | null | undefined, fallback = '') {
  return {
    number: scale?.value ? fmt(scale.value) : '미제공',
    unit: scale?.value ? '세대' : '',
    caption: scale?.split ? scale.short : fallback,
  };
}
