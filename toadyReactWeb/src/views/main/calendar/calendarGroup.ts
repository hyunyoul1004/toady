/**
 * @file calendarGroup.ts
 * @description 데스크톱 월 달력의 일정 묶음 계산(순수 함수, React·별칭 import 없음 → node 테스트 가능)
 * - 같은 날 같은 공고(subscriptSeq)의 특별공급/1순위/2순위 행을 한 줄로 묶는다.
 * - 공고 전체 단계(특 → 1 → 2)를 함께 담아, 칸마다 같은 단지가 반복돼도 어느 단계인지 한눈에 보이게 한다.
 * - 여러 날 이어지는 접수 기간의 이튿날부터(ongoing 행)는 연한 '접수 중' 줄로 묶는다. 그날 시작·순위 접수가 함께 있으면 보통 줄이다.
 * 데스크톱(FullCalendar)·모바일 달력이 모두 이 묶음을 써서 칸마다 같은 공고·같은 건수를 보여 준다.
 */

// 공급 유형별 표시 정보(색·이름의 단일 기준). 공급유형 필터 칩·PC 달력·모바일 달력이 모두 이 값을 쓴다.
// 색 의미(특별공급=자주, 1순위=빨강, 2순위=주황…)는 청약홈과 같게 두고 채도만 낮춘다.
// order: 필터 칩·달력 범례·같은 날 일정 정렬이 모두 쓰는 순서(청약 단계 → 무순위·줍줍 → 기타 유형).
// accent: 왼쪽 띠·뱃지 채움, tint: 줄 배경, text: 진한 글자색(배경 대비 확보)
export interface RceptSeMeta {
  short: string;
  label: string;
  order: number;
  accent: string;
  tint: string;
  text: string;
}
export const RCEPT_SE_META: Record<string, RceptSeMeta> = {
  '01': { short: '특', label: '특별공급', order: 1, accent: '#a3557a', tint: '#f8eef3', text: '#6e2a4b' },
  '02': { short: '1', label: '1순위', order: 2, accent: '#d9485c', tint: '#fdeef0', text: '#9b1c30' },
  '03': { short: '2', label: '2순위', order: 3, accent: '#d98a3a', tint: '#fdf3e7', text: '#8a4a0f' },
  '04': { short: '민', label: '민간임대', order: 8, accent: '#7d5a5b', tint: '#f4eeee', text: '#553637' },
  '05': { short: '오', label: '오피스텔/도시형', order: 7, accent: '#4f9a94', tint: '#eaf4f3', text: '#23625d' },
  '06': { short: '무', label: '무순위', order: 4, accent: '#6474a0', tint: '#eef0f7', text: '#3a4569' },
  '07': { short: '임', label: '임의공급', order: 5, accent: '#8b97a8', tint: '#f2f4f7', text: '#465264' },
  '08': { short: '재', label: '불법행위재공급', order: 6, accent: '#2fa898', tint: '#e8f6f4', text: '#0f665c' },
};

const FALLBACK_META: RceptSeMeta = {
  short: '공',
  label: '청약',
  order: 99,
  accent: '#94a3b8',
  tint: '#f1f5f9',
  text: '#334155',
};

/** 공급 유형 코드의 표시 정보(알 수 없는 코드는 회색 기본값) */
export function rceptSeMeta(rceptSe: string): RceptSeMeta {
  return RCEPT_SE_META[rceptSe] || FALLBACK_META;
}

/** 'YYYYMMDD' · 'YYYY-MM-DD' · 'YYYY.MM.DD HH:mm' 등을 'YYYY-MM-DD'로 맞춘다. 날짜가 아니면 null */
export function normalizeScheduleDate(value: unknown): string | null {
  if (value == null) return null;
  const digits = String(value).replace(/\D/g, '').slice(0, 8);
  if (digits.length !== 8) return null;
  const y = Number(digits.slice(0, 4));
  const m = Number(digits.slice(4, 6));
  const d = Number(digits.slice(6, 8));
  const check = new Date(Date.UTC(y, m - 1, d));
  if (check.getUTCFullYear() !== y || check.getUTCMonth() !== m - 1 || check.getUTCDate() !== d) return null;
  return `${digits.slice(0, 4)}-${digits.slice(4, 6)}-${digits.slice(6, 8)}`;
}

// 서버가 화면용으로 바꾼 유형(displayRceptSe)이 있으면 그것을 쓰고, 없으면 원래 유형, 그것도 없으면 특별공급(01)으로 본다.
const effectiveRceptSe = (row: ScheduleRow): string => row.displayRceptSe || row.rceptSe || '01';
const byStageOrder = (a: { rceptSe: string }, b: { rceptSe: string }) =>
  rceptSeMeta(a.rceptSe).order - rceptSeMeta(b.rceptSe).order;

/** 달력 일정 행(announcementApi.getAnnouncements가 공고 정보와 scheduleRows를 합친 것). 필요한 필드만 적는다. */
export interface ScheduleRow {
  subscriptSeq?: string | number | null;
  inDate?: unknown;
  rceptSe?: string | null;
  displayRceptSe?: string | null;
  houseNm?: string | null;
  ongoing?: boolean;
  alwaysOpen?: boolean;
  periodEnd?: string | null;
  rceptEndde?: unknown;
  receiptChannel?: unknown;
  subscriptCommentCnt?: unknown;
  areaLabel?: unknown;
}
export interface CalendarStage {
  rceptSe: string;
  areaLabels: string[];
}
export interface CalendarGroup {
  key: string;
  date: string;
  subscriptSeq: string | number;
  houseNm: string;
  commentCount: number;
  ongoing: boolean;
  endDate: string | null;
  alwaysOpen: boolean;
  receiptChannel: 'LH' | null;
  stages: CalendarStage[];
  allStages: { rceptSe: string; dates: string[] }[];
  primaryRceptSe: string;
  order: number;
}
type GroupDraft = Omit<CalendarGroup, 'stages' | 'allStages' | 'primaryRceptSe' | 'order'> & {
  stageMap: Map<string, Set<string>>;
};

// '접수 중' 줄은 같은 날 시작·순위 접수 줄 뒤에 쌓는다.
const ONGOING_ORDER = 100;

/**
 * 일정 행 목록 → 날짜·공고별 묶음 목록.
 * 반환 항목: { key, date, subscriptSeq, houseNm, commentCount, stages, allStages, primaryRceptSe, order, ongoing, endDate, receiptChannel }
 * - receiptChannel: 접수처. LH청약플러스 접수면 'LH'(행의 receiptChannel, receiptChannel.ts), 청약홈이면 null
 * - ongoing: 그날 행이 모두 '접수 기간 중'(시작일 다음 날부터) 행이면 true
 * - endDate: '접수 중' 줄이 속한 기간의 마지막 날(행의 periodEnd, 없으면 접수 종료일). 마감 안내에 쓴다.
 * - alwaysOpen: '접수 중' 줄이 상시 접수 기간이면 true(endDate를 두지 않고 '상시 접수'로 적는다).
 *   예: 특별공급 11.17~18, 1순위 19일이면 11.18 칸의 특별공급 '접수 중' 줄은 '~11.18 마감'.
 * - stages: 그 날짜의 단계들 [{ rceptSe, areaLabels }] (단계 순)
 * - allStages: 같은 목록 안 공고 전체 단계 [{ rceptSe, dates }] (단계 순) — 오늘 칸이 몇 번째 단계인지 표시용
 * 정렬: 날짜 → 그날 첫 단계 순서 → 단지명
 */
export function groupCalendarSchedules(rows: unknown): CalendarGroup[] {
  if (!Array.isArray(rows)) return [];
  const groups = new Map<string, GroupDraft>();
  const timeline = new Map<string, Map<string, Set<string>>>(); // subscriptSeq → Map(rceptSe → Set(date))

  // 한 번 훑으면서 두 가지를 같이 만든다: ① 날짜|공고별 묶음(groups) ② 공고별 전체 단계·날짜(timeline).
  (rows as (ScheduleRow | null | undefined)[]).forEach(row => {
    if (!row || row.subscriptSeq == null || row.subscriptSeq === '') return;
    const date = normalizeScheduleDate(row.inDate);
    if (!date) return;
    const seq = String(row.subscriptSeq);
    const rceptSe = effectiveRceptSe(row);

    let stageDates = timeline.get(seq);
    if (!stageDates) timeline.set(seq, (stageDates = new Map()));
    let dates = stageDates.get(rceptSe);
    if (!dates) stageDates.set(rceptSe, (dates = new Set()));
    dates.add(date);

    const key = `${date}|${seq}`;
    let group = groups.get(key);
    if (!group) {
      group = {
        key,
        date,
        subscriptSeq: row.subscriptSeq,
        houseNm: row.houseNm || '',
        commentCount: 0,
        ongoing: true,
        endDate: null,
        alwaysOpen: false,
        receiptChannel: null,
        stageMap: new Map(),
      };
      groups.set(key, group);
    }
    if (!row.ongoing) group.ongoing = false;
    // 같은 날 특별공급·순위 접수 기간이 함께 이어지면 가장 늦은 마감일을 쓴다(먼저 끝나는 기간의 마감일을 전체 마감처럼 보이지 않게).
    // 상시 접수 기간(행의 alwaysOpen)은 펼치는 상한일을 마감일로 쓰지 않는다(접수 종료일 9999-12-31로도 대신하지 않음).
    if (row.ongoing && row.alwaysOpen) group.alwaysOpen = true;
    else if (row.ongoing) {
      const end = normalizeScheduleDate(row.periodEnd || row.rceptEndde);
      if (end && (!group.endDate || end > group.endDate)) group.endDate = end;
    }
    if (!group.houseNm && row.houseNm) group.houseNm = row.houseNm;
    if (row.receiptChannel === 'LH') group.receiptChannel = 'LH';
    group.commentCount = Math.max(group.commentCount, Number(row.subscriptCommentCnt) || 0);
    let labels = group.stageMap.get(rceptSe);
    if (!labels) group.stageMap.set(rceptSe, (labels = new Set()));
    if (row.areaLabel) {
      String(row.areaLabel)
        .split('/')
        .map(s => s.trim())
        .filter(Boolean)
        .forEach(label => labels.add(label));
    }
  });

  const result = Array.from(groups.values()).map(({ stageMap, ...group }): CalendarGroup => {
    const stages = Array.from(stageMap.entries())
      .map(([rceptSe, labels]) => ({ rceptSe, areaLabels: Array.from(labels) }))
      .sort(byStageOrder);
    // timeline에는 묶음을 만든 모든 공고가 들어 있다.
    const allStages = Array.from((timeline.get(String(group.subscriptSeq)) ?? new Map<string, Set<string>>()).entries())
      .map(([rceptSe, dates]) => ({ rceptSe, dates: Array.from(dates).sort() }))
      .sort(byStageOrder);
    const primaryRceptSe = stages[0].rceptSe;
    const order = rceptSeMeta(primaryRceptSe).order + (group.ongoing ? ONGOING_ORDER : 0);
    return { ...group, stages, allStages, primaryRceptSe, order };
  });

  return result.sort(
    (a, b) =>
      a.date.localeCompare(b.date) ||
      a.order - b.order ||
      a.houseNm.localeCompare(b.houseNm, 'ko') ||
      String(a.subscriptSeq).localeCompare(String(b.subscriptSeq))
  );
}

/** 묶음 목록 → { 'YYYY-MM-DD': [묶음…] } (정렬 유지) */
export function groupsByDate(groups: CalendarGroup[] | null | undefined): Record<string, CalendarGroup[]> {
  const map: Record<string, CalendarGroup[]> = {};
  (groups || []).forEach(group => {
    (map[group.date] ||= []).push(group);
  });
  return map;
}

/** 범례용: 목록에 실제로 쓰인 공급 유형 코드(단계 순) */
export function usedRceptSes(groups: CalendarGroup[] | null | undefined): string[] {
  const used = new Set<string>();
  (groups || []).forEach(group => group.stages.forEach(stage => used.add(stage.rceptSe)));
  return Array.from(used).sort((a, b) => rceptSeMeta(a).order - rceptSeMeta(b).order);
}

/** 범례용: 목록에 '접수 중' 줄이 있는지 */
export function hasOngoing(groups: CalendarGroup[] | null | undefined): boolean {
  return (groups || []).some(group => group.ongoing);
}

/** '2026-11-23' → '11.23' */
const shortDate = (iso: string | null) => (iso ? `${Number(iso.slice(5, 7))}.${iso.slice(8, 10)}` : '');

/** 그날 단계 설명: "1순위(해당지역) · 2순위", '접수 중' 줄이면 "무순위 접수 기간 중(~11.23 마감)", 상시 접수면 "민간임대 상시 접수" */
/** 설명 문구에 필요한 묶음 필드. */
type DescribedGroup = Pick<CalendarGroup, 'stages' | 'ongoing' | 'alwaysOpen' | 'endDate'>;
export function describeStages(group: DescribedGroup): string {
  const stages = group.stages.map(stage => {
    const label = rceptSeMeta(stage.rceptSe).label;
    return stage.areaLabels.length ? `${label}(${stage.areaLabels.join('/')})` : label;
  });
  if (!group.ongoing) return stages.join(' · ');
  // 상시 접수 줄은 마감 안내 대신 '상시 접수'(상세 상태 칩 openReceiptText와 같은 말). 같은 날 마감이 있는 기간이 함께면 그 마감을 적는다.
  if (group.alwaysOpen && !group.endDate) return `${stages.join(' · ')} 상시 접수`;
  return `${stages.join(' · ')} 접수 기간 중${group.endDate ? `(~${shortDate(group.endDate)} 마감)` : ''}`;
}

/** 달력 줄에 붙이는 접수처 표시. LH청약플러스 접수면 'LH 접수', 청약홈이면 ''. */
export function receiptTag(group: { receiptChannel?: unknown } | null | undefined): string {
  return group?.receiptChannel === 'LH' ? 'LH 접수' : '';
}

/** 접근성·말줄임 보완용 설명: "단지명 · 1순위(해당지역) · LH청약플러스 접수 · 댓글 3" */
export function describeGroup(
  group: DescribedGroup & Pick<CalendarGroup, 'houseNm' | 'receiptChannel' | 'commentCount'>
): string {
  const parts = [group.houseNm, describeStages(group)];
  if (group.receiptChannel === 'LH') parts.push('LH청약플러스 접수');
  if (group.commentCount > 0) parts.push(`이야기 ${group.commentCount}`);
  return parts.filter(Boolean).join(' · ');
}
