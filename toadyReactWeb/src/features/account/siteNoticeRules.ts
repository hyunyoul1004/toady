/**
 * 사이트 공지 노출 규칙: 첫 화면 전용(HOME)은 '/'에서만, 닫은 공지는 숨긴다. 닫은 기록은 이 브라우저에 최근 50개까지 둔다.
 * 쓰는 곳: SiteNotices. storage를 인자로 받는 것은 테스트에서 가짜 저장소를 넣기 위해서다.
 */
const KEY = 'toady.notices.dismissed';
/** 쓰는 저장소 기능(localStorage, 테스트의 가짜 저장소). */
type NoticeStorage = Pick<Storage, 'getItem' | 'setItem'>;
/** 사이트 공지 한 건(서버 응답). placement 'HOME'은 첫 화면 전용. */
export interface SiteNotice {
  seq: number | string;
  message?: string | null;
  placement?: string | null;
  [field: string]: unknown;
}
export function readDismissed(storage: NoticeStorage = globalThis.localStorage): number[] {
  try {
    const list: unknown = JSON.parse(storage.getItem(KEY) || '[]');
    return Array.isArray(list) ? list.filter((value): value is number => Number.isFinite(value)) : [];
  } catch {
    return [];
  }
}
/** 공지를 닫은 것으로 기록하고 새 목록을 돌려준다. 최신 것을 앞에 두고 50개를 넘으면 오래된 것부터 버린다. */
export function dismissNotice(seq: unknown, storage: NoticeStorage = globalThis.localStorage): number[] {
  const next = [...new Set([Number(seq), ...readDismissed(storage)])].slice(0, 50);
  try {
    storage.setItem(KEY, JSON.stringify(next));
  } catch {
    /* 저장 못 하면 이번 화면에서만 숨긴다 */
  }
  return next;
}
/** 지금 주소에서 보여 줄 공지만 거른다. */
export function visibleNotices(items: unknown, pathname: string, dismissed: number[] = []): SiteNotice[] {
  return (Array.isArray(items) ? (items as (SiteNotice | null | undefined)[]) : []).filter(
    (item): item is SiteNotice =>
      !!item &&
      !!item.message &&
      !dismissed.includes(Number(item.seq)) &&
      (item.placement !== 'HOME' || pathname === '/')
  );
}
