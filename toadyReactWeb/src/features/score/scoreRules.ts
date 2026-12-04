/**
 * 주택공급에 관한 규칙 별표 1의 일반공급 가점 기준(84점 만점).
 * 화면·저장·비교가 같은 표를 쓰도록 한곳에 둔다. 값은 선택지의 순번(index)으로 저장한다.
 * 가점 = 무주택 기간(최대 32점) + 부양가족 수(최대 35점) + 청약통장 가입기간(최대 17점).
 * - 무주택 기간: 1년 미만 2점, 그 뒤로 1년마다 2점씩, 15년 이상 32점.
 * - 부양가족: 0명 5점, 1명마다 5점씩, 6명 이상 35점.
 * - 통장 가입기간: 6개월 미만 1점, 6개월~1년 2점, 그 뒤로 1년마다 1점씩, 15년 이상 17점.
 * 날짜로 구간을 고르는 계산(무주택 시작일·만 나이)과 공개 당첨가점 비교도 여기 있다.
 */
export const MAX_SCORE = 84;

/** 선택지 한 줄: 화면 이름·점수(hint는 보조 설명). */
export interface ScoreOption {
  label: string;
  points: number;
  hint?: string;
}
/** 가점 입력(선택지 순번). */
export interface ScoreSelection {
  housing: number;
  dependents: number;
  account: number;
}
/** 공개 당첨가점 범위(값이 없으면 null). */
export interface ScoreRange {
  low: number | null;
  high: number | null;
}
/** 날짜로 고른 구간. 입력이 모자라면 error만 있다. */
export interface PeriodResult {
  index?: number;
  start?: string | null;
  months?: number;
  reason?: string;
  error?: string;
}
/** 가점이 오르는 날. */
export interface ScoreRise {
  date: string;
  plus: number;
  label: string;
}

const years = (from: number, to: number) => `${from}년 이상 ~ ${to}년 미만`;
export const HOUSING_OPTIONS: ScoreOption[] = [
  { label: '해당 없음', hint: '유주택자이거나 만 30세 미만 미혼', points: 0 },
  { label: '1년 미만', points: 2 },
  ...Array.from({ length: 14 }, (_, i) => ({ label: years(i + 1, i + 2), points: (i + 2) * 2 })),
  { label: '15년 이상', points: 32 },
];
export const DEPENDENT_OPTIONS: ScoreOption[] = Array.from({ length: 7 }, (_, n) => ({
  label: n === 6 ? '6명 이상' : `${n}명`,
  points: 5 + n * 5,
}));
export const ACCOUNT_OPTIONS: ScoreOption[] = [
  { label: '6개월 미만', points: 1 },
  { label: '6개월 이상 ~ 1년 미만', points: 2 },
  ...Array.from({ length: 14 }, (_, i) => ({ label: years(i + 1, i + 2), points: i + 3 })),
  { label: '15년 이상', points: 17 },
];
export const SCORE_PARTS: { key: keyof ScoreSelection; title: string; max: number; options: ScoreOption[] }[] = [
  { key: 'housing', title: '무주택 기간', max: 32, options: HOUSING_OPTIONS },
  { key: 'dependents', title: '부양가족 수', max: 35, options: DEPENDENT_OPTIONS },
  { key: 'account', title: '청약통장 가입기간', max: 17, options: ACCOUNT_OPTIONS },
];

// 선택 순번이 그 표 안의 올바른 정수인지 확인한다. 아니면 null.
const pick = (options: readonly unknown[], index: unknown): number | null => {
  if (index === null || index === undefined || index === '' || typeof index === 'boolean') return null;
  const value = Number(index);
  return Number.isInteger(value) && value >= 0 && value < options.length ? value : null;
};
/** 입력 순번을 검증한다. 하나라도 비었거나 범위를 벗어나면 null. */
export function normalizeSelection(
  selection: { housing?: unknown; dependents?: unknown; account?: unknown } | null | undefined = {}
): ScoreSelection | null {
  // null을 넘기면 기본값({})이 쓰이지 않으므로 여기서 빈 값으로 바꾼다(빈 입력이라 null을 돌려준다).
  const input = selection ?? {};
  const housing = pick(HOUSING_OPTIONS, input.housing),
    dependents = pick(DEPENDENT_OPTIONS, input.dependents),
    account = pick(ACCOUNT_OPTIONS, input.account);
  return housing === null || dependents === null || account === null ? null : { housing, dependents, account };
}
/** 선택 순번으로 항목별 점수와 총점을 계산한다. 입력이 다 차지 않았으면 null. */
export function scoreOf(
  selection: Parameters<typeof normalizeSelection>[0]
): { housing: number; dependents: number; account: number; total: number } | null {
  const valid = normalizeSelection(selection);
  if (!valid) return null;
  const parts = {
    housing: HOUSING_OPTIONS[valid.housing].points,
    dependents: DEPENDENT_OPTIONS[valid.dependents].points,
    account: ACCOUNT_OPTIONS[valid.account].points,
  };
  return { ...parts, total: parts.housing + parts.dependents + parts.account };
}

// 청약홈 가점 값은 문자열로 오고 '-' 같은 값도 섞여 있어, 0초과 84이하의 숫자만 점수로 인정한다.
const scoreNumber = (value: unknown): number | null => {
  const text = String(value ?? '').trim();
  if (!/^\d+(?:\.\d+)?$/.test(text)) return null;
  const number = Number(text);
  return number > 0 && number <= MAX_SCORE ? number : null;
};
/** 청약홈 당첨가점 행(lwetScore/topScore)에서 공개된 최저·최고만 모은다. 공유 문구와 같은 기준이다. */
export function publicRange(rows: readonly { lwetScore?: unknown; topScore?: unknown }[] = []): ScoreRange | null {
  const lows = rows.map(row => scoreNumber(row.lwetScore)).filter((v): v is number => v !== null);
  const highs = rows.map(row => scoreNumber(row.topScore)).filter((v): v is number => v !== null);
  if (!lows.length && !highs.length) return null;
  return { low: lows.length ? Math.min(...lows) : null, high: highs.length ? Math.max(...highs) : null };
}

/**
 * 내 점수와 공개 당첨가점 범위를 비교한다. 지난 결과와의 비교일 뿐 당첨 가능성을 단정하지 않는 문구를 돌려준다.
 * status: above(최고 이상) · within(최저~최고 사이) · below(최저 미만) · unknown
 */
export type RangeStatus = 'above' | 'within' | 'below' | 'unknown';
export function compareToRange(
  total: unknown,
  range: ScoreRange | null | undefined
): { status: RangeStatus; gap: number | null; text: string } {
  if (typeof total !== 'number' || !Number.isFinite(total) || !range)
    return { status: 'unknown', gap: null, text: '공개된 당첨가점이 없어요' };
  const { low, high } = range;
  if (high !== null && total >= high)
    return { status: 'above', gap: total - high, text: '공개 최고 당첨가점 이상이에요' };
  if (low !== null && total >= low)
    return {
      status: 'within',
      gap: total - low,
      text: low === total ? '공개 최저 당첨가점과 같아요' : `공개 최저 당첨가점보다 ${fmt(total - low)}점 높아요`,
    };
  if (low !== null)
    return { status: 'below', gap: low - total, text: `공개 최저 당첨가점보다 ${fmt(low - total)}점 낮아요` };
  return { status: 'unknown', gap: null, text: '공개 최저 당첨가점이 없어요' };
}
// 점수 표시: 정수면 그대로, 소수면 한 자리(끝의 .0은 뺀다).
export const fmt = (value: number): string =>
  Number.isInteger(value) ? String(value) : value.toFixed(1).replace(/\.0$/, '');

/** 공유 주소(?h=&d=&a=)와 저장값이 같은 형식을 쓴다. */
export function selectionFromParams(params: URLSearchParams): ScoreSelection | null {
  return normalizeSelection({ housing: params.get('h'), dependents: params.get('d'), account: params.get('a') });
}
/** 공유 링크를 만들 때 쓴다. 입력이 덜 찼으면 빈 파라미터. */
export function selectionToParams(selection: Parameters<typeof normalizeSelection>[0]): URLSearchParams {
  const valid = normalizeSelection(selection);
  return valid
    ? new URLSearchParams({ h: String(valid.housing), d: String(valid.dependents), a: String(valid.account) })
    : new URLSearchParams();
}

/* ---------- 날짜로 구간 고르기 ---------- */
const DATE = /^\d{4}-\d{2}-\d{2}$/;
// 'YYYY-MM-DD' 형식이면서 실제로 있는 날짜인지(예: 2023-02-30은 거짓). 문자열 비교로 날짜 순서를 판단하므로 형식이 중요하다.
const validDate = (value: string | null | undefined): value is string =>
  DATE.test(value || '') &&
  !Number.isNaN(Date.parse(`${value}T00:00:00Z`)) &&
  new Date(`${value}T00:00:00Z`).toISOString().slice(0, 10) === value;
/** YYYY-MM-DD에 n년을 더한다. 2월 29일은 다음 해 3월 1일로 넘긴다(만 나이 계산과 같다). */
export function addYears(value: string, years: number): string {
  const [y, m, d] = value.split('-').map(Number);
  const date = new Date(Date.UTC(y + years, m - 1, d));
  return date.toISOString().slice(0, 10);
}
/** from부터 to까지 꽉 찬 개월 수. */
export function fullMonths(from: string, to: string): number {
  const [fy, fm, fd] = from.split('-').map(Number),
    [ty, tm, td] = to.split('-').map(Number);
  let months = (ty - fy) * 12 + (tm - fm);
  if (td < fd) months -= 1;
  return Math.max(0, months);
}
// 개월 수를 '3년 2개월', '5개월', '2년'처럼 읽기 쉽게 만든다.
export const periodText = (months: number): string =>
  `${Math.floor(months / 12) ? `${Math.floor(months / 12)}년` : ''}${Math.floor(months / 12) && months % 12 ? ' ' : ''}${months % 12 || !Math.floor(months / 12) ? `${months % 12}개월` : ''}`;
const dot = (value: string) => value.replaceAll('-', '.');

/**
 * 무주택 기간 구간을 날짜로 정한다. 기준: 만 30세가 된 날부터(30세 전에 혼인했다면 혼인신고일부터),
 * 집을 가진 적이 있으면 마지막으로 무주택이 된 날 중 늦은 날부터 오늘까지.
 * 반환: { index, start, months, reason } 또는 입력이 부족하면 { error }.
 */
/** 무주택 기간 날짜 입력. */
export interface HousingDates {
  birth?: string | null;
  married?: boolean;
  marriageDate?: string | null;
  owned?: boolean;
  soldDate?: string | null;
}
export function housingFromDates(
  { birth, married, marriageDate, owned, soldDate }: HousingDates,
  today: string
): PeriodResult {
  if (!validDate(birth) || birth > today) return { error: '생년월일을 입력해 주세요.' };
  if (married && (!validDate(marriageDate) || marriageDate > today)) return { error: '혼인신고일을 입력해 주세요.' };
  if (owned && (!validDate(soldDate) || soldDate > today))
    return { error: '집을 처분한(무주택이 된) 날을 입력해 주세요.' };
  // 위에서 확인했으므로 혼인했으면 혼인신고일이, 집을 가진 적이 있으면 처분일이 올바른 날짜다.
  const marriedOn = married ? (marriageDate as string) : '',
    soldOn = owned ? (soldDate as string) : '';
  const age30 = addYears(birth, 30);
  const marriedEarly = married && marriedOn < age30;
  let start = marriedEarly ? marriedOn : age30,
    reason = marriedEarly
      ? `만 30세 전에 혼인해 혼인신고일(${dot(marriedOn)})부터`
      : `만 30세가 된 날(${dot(age30)})부터`;
  if (start > today)
    return { index: 0, start: null, months: 0, reason: '만 30세 미만 미혼이라 무주택 기간 점수가 없어요(0점).' };
  if (owned && soldOn > start) {
    start = soldOn;
    reason = `마지막으로 무주택이 된 날(${dot(soldOn)})부터`;
  }
  const months = fullMonths(start, today),
    years = Math.floor(months / 12);
  // 순번: 1 = 1년 미만, 2 = 1~2년 … 16 = 15년 이상. 0(해당 없음)은 위에서 따로 처리했다.
  return { index: years < 1 ? 1 : Math.min(16, years + 1), start, months, reason: `${reason} ${periodText(months)}` };
}
/** 청약통장 가입기간 구간을 가입일로 정한다. */
export function accountFromDate(joined: string | null | undefined, today: string): PeriodResult {
  if (!validDate(joined) || joined > today) return { error: '청약통장 가입일을 입력해 주세요.' };
  const months = fullMonths(joined, today),
    years = Math.floor(months / 12);
  const index = months < 6 ? 0 : years < 1 ? 1 : Math.min(16, years + 1);
  return { index, months, reason: `가입일(${dot(joined)})부터 ${periodText(months)}` };
}

/**
 * YYYY-MM-DD에 n개월을 더한다. 그 달에 없는 날(예: 8월 31일 + 6개월)은 다음 달 1일로 둔다.
 * fullMonths가 그날부터 n개월을 꽉 찬 것으로 세므로 두 계산이 같은 날을 가리킨다.
 */
export function addMonths(value: string, months: number): string {
  const [y, m, d] = value.split('-').map(Number);
  const date = new Date(Date.UTC(y, m - 1 + months, d));
  if (date.getUTCDate() !== d) return new Date(Date.UTC(y, m - 1 + months + 1, 1)).toISOString().slice(0, 10);
  return date.toISOString().slice(0, 10);
}
/**
 * 날짜 입력으로 계산한 구간이 다음에 오르는 날. 가점이 그대로 늘어나는 두 항목(무주택 기간 2점, 통장 가입기간 1점)만 본다.
 * 반환: { date, plus, label } 또는 이미 최고 구간·입력 부족이면 null.
 */
export function nextRise(
  kind: 'housing' | 'account' | string,
  form: { birth?: string | null; joined?: string | null },
  result: PeriodResult | null | undefined,
  today: string
): ScoreRise | null {
  if (!result || result.error || result.index === undefined) return null;
  const index = result.index,
    months = result.months ?? 0;
  if (kind === 'housing') {
    if (index >= HOUSING_OPTIONS.length - 1) return null;
    // 만 30세 미만 미혼: 만 30세가 되는 날 1년 미만 구간(2점)이 된다.
    const date = result.start
      ? addYears(result.start, Math.floor(months / 12) + 1)
      : validDate(form.birth)
        ? addYears(form.birth, 30)
        : null;
    if (!date || date <= today) return null;
    const next = result.start ? Math.min(HOUSING_OPTIONS.length - 1, index + 1) : 1;
    return { date, plus: HOUSING_OPTIONS[next].points - HOUSING_OPTIONS[index].points, label: '무주택 기간' };
  }
  if (index >= ACCOUNT_OPTIONS.length - 1 || !validDate(form.joined)) return null;
  const date = months < 6 ? addMonths(form.joined, 6) : addYears(form.joined, Math.floor(months / 12) + 1);
  if (date <= today) return null;
  return {
    date,
    plus: ACCOUNT_OPTIONS[index + 1].points - ACCOUNT_OPTIONS[index].points,
    label: '청약통장 가입기간',
  };
}
/** 가점이 오르는 날 하루 일정(오전 9시 알림)을 담은 캘린더 파일 내용. */
export function riseCalendarText(rise: ScoreRise, origin = 'https://www.toady.co.kr'): string {
  const day = rise.date.replaceAll('-', '');
  const end = new Date(`${rise.date}T00:00:00Z`);
  end.setUTCDate(end.getUTCDate() + 1);
  return (
    [
      'BEGIN:VCALENDAR',
      'VERSION:2.0',
      'PRODID:-//TOADY//Score//KO',
      'CALSCALE:GREGORIAN',
      'BEGIN:VEVENT',
      `UID:score-${rise.label === '무주택 기간' ? 'housing' : 'account'}-${day}@toady.co.kr`,
      `DTSTAMP:${new Date()
        .toISOString()
        .replace(/[-:]/g, '')
        .replace(/\.\d{3}/, '')}`,
      `DTSTART;VALUE=DATE:${day}`,
      `DTEND;VALUE=DATE:${end.toISOString().slice(0, 10).replaceAll('-', '')}`,
      `SUMMARY:청약 가점 +${rise.plus}점 (${rise.label})`,
      `DESCRIPTION:오늘부터 ${rise.label} 구간이 올라 가점이 ${rise.plus}점 늘어요. 공개 당첨가점과 다시 비교해 보세요.`,
      `URL:${origin}/score`,
      'BEGIN:VALARM',
      'ACTION:DISPLAY',
      'DESCRIPTION:청약 가점이 올랐어요',
      'TRIGGER:PT9H',
      'END:VALARM',
      'END:VEVENT',
      'END:VCALENDAR',
    ].join('\r\n') + '\r\n'
  );
}

/** 숫자만 받아 YYYY.MM.DD로 보여 준다. 8자리가 되면 YYYY-MM-DD로 넘기고, 아니면 빈 값을 넘긴다. */
export function formatDigits(raw: unknown): string {
  const digits = String(raw || '')
    .replace(/\D/g, '')
    .slice(0, 8);
  return [digits.slice(0, 4), digits.slice(4, 6), digits.slice(6, 8)].filter(Boolean).join('.');
}
/** 'YYYY.MM.DD'(화면 글자)를 'YYYY-MM-DD'로. 8자리가 아니거나 없는 날짜면 빈 값. */
export function toIsoDate(display: unknown): string {
  const digits = String(display || '').replace(/\D/g, '');
  if (digits.length !== 8) return '';
  const iso = `${digits.slice(0, 4)}-${digits.slice(4, 6)}-${digits.slice(6, 8)}`;
  const parsed = new Date(`${iso}T00:00:00Z`);
  return !Number.isNaN(parsed.getTime()) && parsed.toISOString().slice(0, 10) === iso ? iso : '';
}

/** 입력칸 글자를 부모에게 넘길 값으로 바꾼다. 올바른 날짜이고 max 이하일 때만 YYYY-MM-DD, 아니면 빈 값. */
export function normalizeDateInput(display: unknown, max?: string | null): string {
  const iso = toIsoDate(display);
  return iso && (!max || iso <= max) ? iso : '';
}

/**
 * 날짜 입력 결과를 구간 선택에 어떻게 반영할지 정한다.
 * - 계산된 구간이 있으면 그 값으로(이미 같으면 그대로)
 * - 날짜를 입력한 적이 있는데 지금 입력이 부족·잘못되면, 이 날짜 입력이 골랐던 값(lastPicked)일 때만 지운다(null)
 * 반환값이 undefined 이면 아무것도 바꾸지 않는다.
 */
export function periodPickUpdate(
  result: PeriodResult,
  value: unknown,
  dirty: boolean,
  lastPicked: unknown
): number | null | undefined {
  if (result.index !== undefined) return result.index !== value ? result.index : undefined;
  // 날짜 입력이 직접 자동으로 골랐던 값일 때만 지운다. 직접 고른 값이나 예전에 저장된 값은 건드리지 않는다.
  if (dirty && result.error && value !== undefined && value !== null && value !== '' && value === lastPicked)
    return null;
  return undefined;
}

/**
 * 공개 당첨가점 지역 드롭다운 건수(ScoreBenchmarkSearch): 고른 기간(years) 건수. 기간 안에 0건이지만 전체 기간에는 있는 지역은 '0 · 전체 기간 N'으로 함께 보여 준다
 * (고르면 검색이 기간을 넓혀 그 N건을 보여 주므로 0과 결과가 달라 보이지 않게).
 */
export function regionCountText(
  item: { count?: unknown; allCount?: unknown } | null | undefined,
  years: number
): string {
  const count = Number(item?.count) || 0;
  const all = Number(item?.allCount);
  return years !== 0 && count === 0 && all > 0 ? `0 · 전체 기간 ${all}` : String(count);
}
/**
 * 시·도(전국 검색)나 시·군·구(시·도 검색)를 주소로 정하지 못한 공고가 결과에 들어 있을 때 안내 문구(서버 search의 unknownRegion). 없으면 ''.
 * 이 공고는 한 단계 아래 지역을 고르면 나오지 않아 전국 건수가 시·도 합보다 많을 수 있다.
 */
export function unknownRegionText(
  data: { unknownRegion?: unknown } | null | undefined,
  filter: { sido?: string | null } = {}
): string {
  const count = Number(data?.unknownRegion) || 0;
  if (!count) return '';
  return filter.sido ? `시·군·구 미확인 ${count}건 포함` : `지역 미확인 ${count}건 포함`;
}
