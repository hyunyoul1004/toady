/**
 * 공고 상세 첫 화면의 '다음 행동' 계산(순수 함수). 검색·공유 링크로 들어온 사람이 찾던 답(결과·다음 일정)을
 * 핵심 요약에서 바로 보고, 알림·다른 공고로 이어 가게 한다. 화면은 DetailNext.jsx가 그린다(파일 이름이 대소문자만 다르면 맥 파일 시스템에서 같은 파일로 읽혀 이름을 나눴다).
 */
import { daysUntil, normalizeScheduleEvents } from './plannerUtils.ts';
import { isAlwaysOpenEnd } from '../announcement/receiptState.ts';
import type { ScheduleDay } from './plannerUtils.ts';
import type { NearbyItem, ScheduleEvent } from '../../types/domain.ts';

/** 다음 일정 한 줄 + 남은 날(daysUntil). */
export interface NextDetailEvent extends ScheduleDay {
  days: number | null;
}
type EventList = readonly (Partial<ScheduleEvent> | null | undefined)[];

const WEEKDAYS = '일월화수목금토';
/** 'YYYY-MM-DD' → '12.2(화)'. */
export function dayLabel(date: string): string {
  const day = new Date(`${date}T00:00:00Z`).getUTCDay();
  return `${Number(date.slice(5, 7))}.${Number(date.slice(8, 10))}(${WEEKDAYS[day]})`;
}
/** 남은 날: 0 → 오늘, 1 → 내일, 그 밖 → D-n. */
export function dueLabel(days: number | null): string {
  return days === 0 ? '오늘' : days === 1 ? '내일' : `D-${days}`;
}

/**
 * 오늘 이후 가장 가까운 일정(같은 날 일정은 한 줄로 묶음, 관심 공고 일정과 같은 normalizeScheduleEvents).
 * 지난 일정만 있거나 날짜가 없으면 null.
 */
export function nextDetailEvent(events: EventList | undefined, today: string): NextDetailEvent | null {
  const next = normalizeScheduleEvents(events).find(event => event.date >= today);
  if (!next) return null;
  return { ...next, days: daysUntil(next.date, today) };
}
/**
 * 알림을 권할 만한지: 내일 이후 일정이 하나라도 남아 있어야 한다. 알림은 전날 저녁 묶음 푸시·하루 한 통 메일이라
 * 오늘이 마지막 일정이면 어느 길로도 그 일정 알림이 가지 않는다(오지 않을 알림을 약속하지 않는다).
 */
export function alertUseful(events: EventList | undefined, today: string): boolean {
  return normalizeScheduleEvents(events).some(event => event.date > today);
}
/** '당첨자 발표 12.2(화) · D-4'. */
export function nextEventText(event: NextDetailEvent): string {
  return `${event.label} ${dayLabel(event.date)} · ${dueLabel(event.days)}`;
}

/**
 * 공개 결과를 조회할지: 경쟁률·당첨가점은 APT 공고만 공개되고, 접수가 시작된 뒤에야 생긴다(접수 전 공고는 부르지 않는다).
 */
export function resultLookupNeeded(id: unknown, startDate: string | null | undefined, today: string): boolean {
  return typeof id === 'string' && id.startsWith('apt/') && Boolean(startDate) && (startDate as string) <= today;
}

/**
 * 알림을 이미 받고 있는지. 이 기기 푸시(관심 공고 일정 범위)를 켰거나, 회원이 이 공고의 메일 알림을 켠 경우.
 * 저장하지 않은 공고는 받는 중이 아니다(푸시·메일 모두 관심 공고 기준으로 보낸다).
 */
export interface AlertState {
  saved: unknown;
  item?: { emailEnabled?: boolean } | null;
  push?: { subscribed?: boolean; scope?: { favorites?: boolean } | null } | null;
  loggedIn?: unknown;
  remindersEnabled?: unknown;
}
export function alertActive({ saved, item, push, loggedIn, remindersEnabled }: AlertState): boolean {
  if (!saved) return false;
  if (push?.subscribed && push.scope?.favorites !== false) return true;
  return Boolean(loggedIn && remindersEnabled && item?.emailEnabled);
}

const STATUS_TEXT: Record<string, string> = { OPEN: '접수 중', UPCOMING: '접수 예정', CLOSED: '접수 종료' };
/** '같은 지역 다른 공고' 한 줄의 상태·기간 문구. 공개 페이지 목록과 같은 표기(상시 접수, 접수일 없으면 모집공고일). */
export function nearbyLine(
  item: Pick<NearbyItem, 'status' | 'start' | 'end' | 'announced'> &
    Partial<Pick<NearbyItem, 'typeLabel' | 'houseKind'>>,
  today: string
): { status: string; period: string; kind: string } {
  const status = STATUS_TEXT[item.status] || '';
  const md = (date: string) => `${Number(date.slice(5, 7))}.${Number(date.slice(8, 10))}`;
  let period: string;
  if (!item.start) period = item.announced ? `모집공고 ${md(item.announced)}` : '';
  else if (isAlwaysOpenEnd(item.end)) period = `접수 ${md(item.start)}~ 상시`;
  else period = `접수 ${md(item.start)}${item.end && item.end !== item.start ? `~${md(item.end)}` : ''}`;
  const upcomingDays = item.status === 'UPCOMING' && item.start ? daysUntil(item.start, today) : null;
  const due = upcomingDays !== null && upcomingDays >= 0 ? ` · ${dueLabel(upcomingDays)}` : '';
  // 유형 이름과 주택 구분이 같은 말이면(임의공급 · 임의공급, 공공지원 민간임대 · 공공지원민간임대) 한 번만 적는다(공개 목록과 같은 규칙).
  // 아파트 공고의 'APT'처럼 뜻만 같은 값은 서버(Entry.kindDetail)가 먼저 비워 보낸다.
  const same = (item.typeLabel || '').replace(/\s/g, '') === (item.houseKind || '').replace(/\s/g, '');
  const kind = same ? item.typeLabel || '' : [item.typeLabel, item.houseKind].filter(Boolean).join(' · ');
  return { status, period: period + due, kind };
}
