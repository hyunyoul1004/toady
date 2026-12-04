/** 이번 주 청약·지역별 청약 화면이 같이 쓰는 표시 규칙(유형 이름, 날짜 문구, 접수 상태 정렬). 쓰는 곳: ThisWeekPage, WeeklyPicks, nextEventRules. */
import { RCEPT_SE_META } from '../../views/main/calendar/calendarGroup.ts';
import { appliesToday } from '../announcement/applyDays.ts';
import type { WeekStatus, WeeklyItem } from '../../types/domain.ts';

/** 이번 주 목록 한 줄 중 상태·날짜 계산에 쓰는 필드(예전 서버 응답처럼 일부가 없을 수 있다). */
export type WeeklyStatusItem = Partial<Pick<WeeklyItem, 'status' | 'start' | 'applyToday' | 'nextApplyDay'>>;
/** 뱃지 표시: key는 CSS 이름(is-…), text는 뱃지 문구, note는 보조 문구. */
export interface WeeklyStatusView {
  key: string;
  text: string;
  note: string;
}
/** 이번 주 건수 + 큰 숫자(active = 접수 중 + 예정). */
export interface WeekCounts extends WeekStatus {
  active: number;
}

/** 공고 유형 이름: 달력·공급유형 필터와 같은 이름(RCEPT_SE_META)을 쓴다. */
export const TYPE_NAME: Record<string, string> = {
  apt: 'APT',
  urban: RCEPT_SE_META['05'].label,
  remaining: RCEPT_SE_META['06'].label,
  'public-rental': RCEPT_SE_META['04'].label,
  optional: RCEPT_SE_META['07'].label,
};

const WEEKDAY = ['일', '월', '화', '수', '목', '금', '토'];
/** '2026-11-13' → '11.13 (금)'. 날짜가 없으면 '미정'. */
export function dayLabel(iso: string | null | undefined): string {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(iso || '')) return '미정';
  const [y, m, d] = (iso as string).split('-').map(Number);
  return `${m}.${String(d).padStart(2, '0')} (${WEEKDAY[new Date(Date.UTC(y, m - 1, d)).getUTCDay()]})`;
}
/** 접수 기간 문구: 하루면 한 날짜만. */
export function periodLabel(start: string | null | undefined, end: string | null | undefined): string {
  return !end || end === start ? dayLabel(start) : `${dayLabel(start)} ~ ${dayLabel(end)}`;
}
export const STATUS_TEXT: Record<string, string> = { OPEN: '접수 중', UPCOMING: '접수 예정', CLOSED: '접수 종료' };
/**
 * 이번 주 접수 카드의 상태 표시. 접수 기간 중(OPEN)이면 오늘 신청할 수 있는지로 한 번 더 나눈다.
 * - 오늘 신청: APT 특별공급·순위 접수일이거나, 그 밖의 유형 접수 기간 중
 * - 접수 기간 중: APT 순위 접수일 사이(예: 1순위 끝, 2순위 전). note에 다음 신청일을 담는다.
 * 반환: { key: CSS 이름(is-…), text: 뱃지 문구, note: 보조 문구(없으면 '') }
 */
export function weeklyStatus(item: WeeklyStatusItem = {}): WeeklyStatusView {
  if (item.status !== 'OPEN')
    return { key: String(item.status || '').toLowerCase(), text: STATUS_TEXT[item.status ?? ''] || '', note: '' };
  if (appliesToday(item)) return { key: 'open', text: '오늘 신청', note: '' };
  return {
    key: 'between',
    text: '접수 기간 중',
    note: item.nextApplyDay ? `다음 신청일 ${dayLabel(item.nextApplyDay)}` : '오늘은 신청일이 아니에요',
  };
}
/** 이번 주 접수 목록 나누기: 오늘 신청 → 접수 기간 중 → 예정 → 이번 주 마감 순. */
export function byStatus<T extends WeeklyStatusItem>(items: readonly T[] = []): T[] {
  const order: Record<string, number> = { OPEN: 0, UPCOMING: 2, CLOSED: 3 };
  const rank = (item: T) => (order[item.status ?? ''] ?? 4) + (item.status === 'OPEN' && !appliesToday(item) ? 1 : 0);
  return [...items].sort((a, b) => rank(a) - rank(b) || String(a.start).localeCompare(String(b.start)));
}

/**
 * 이번 주 접수 일정 건수(서버 weekly-summary counts = PublicCollectionPages.WeekStatus, /weekly·/home HTML과 같은 숫자).
 * 접수 기간이 이번 주와 겹치는 공고라 이번 주 초에 이미 마감된 공고도 total에 들어간다. 큰 숫자는 active(접수 중+예정)를 쓴다.
 * 예전 캐시처럼 counts가 없으면 목록의 status로 같은 방식으로 센다.
 */
export function weekCounts(
  data: { counts?: WeekStatus | null; current?: WeeklyStatusItem[] | null } | null | undefined
): WeekCounts {
  const counts = data?.counts;
  if (counts && Number.isFinite(counts.total)) return { ...counts, active: counts.open + counts.upcoming };
  const items = data?.current || [];
  const count = (status: string) => items.filter(item => item.status === status).length;
  const open = count('OPEN'),
    upcoming = count('UPCOMING');
  return { total: items.length, open, upcoming, closed: items.length - open - upcoming, active: open + upcoming };
}
/** '이번 주 일정 25건 · 접수 중 6 · 예정 2 · 마감 17'(서버 WeekStatus.breakdown과 같은 문구). */
export const weekBreakdown = (counts: WeekStatus): string =>
  `이번 주 일정 ${counts.total}건 · 접수 중 ${counts.open} · 예정 ${counts.upcoming} · 마감 ${counts.closed}`;
