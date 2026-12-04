/**
 * 페이지 조회 기록(관리자 '유입' 지표). PageViewTracker가 createPageViewTracker로 기록기를 만들어 쓴다.
 * 방문자 ID(브라우저마다 무작위, localStorage)와 세션 ID(30분 동안 움직임이 없으면 새로)를 함께 보낸다.
 * API: POST /api/v1/analytics/page-views. 로그인 토큰은 싣지 않는다(회원과 연결하지 않음).
 */
// 기록할 화면 경로. 여기에 없는 경로는 보내지 않는다(/my-visitor-id 같은 운영자용 화면은 일부러 넣지 않아 집계에서 빠진다).
const PATHS = new Set<string>([
  '/',
  '/my',
  '/score',
  '/match',
  '/match/zupzup',
  '/faq',
  '/this-week',
  '/regions',
  '/announcements',
  '/login',
  '/certify',
  '/showSubscriptDetail',
  // 쪽지함: 이야기(커뮤니티) 재방문을 보려고 센다. 서버 PageViewController의 허용 경로와 같아야 한다.
  '/messages',
]);
const VISITOR_KEY = 'toady.analytics.visitor';
const SESSION_KEY = 'toady.analytics.session';
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i;
const SESSION_TIMEOUT = 30 * 60 * 1000;
const HOST = /^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?(\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)+$/;
const OWN = /(^|\.)toady\.co\.kr$/;

/**
 * 외부 유입 도메인만 돌려준다. 전체 URL·검색어는 다루지 않는다.
 * - 외부 사이트에서 왔으면(referrer) 그 도메인. 주소에 남은 src보다 실제 유입처가 우선이다.
 * - TOADY 공개 페이지(공고·생활권·주간)를 거쳐 왔으면 그 페이지가 넘긴 src.
 * - 유입 정보가 없으면(카카오톡 등 앱 안 브라우저·직접 입력) 링크에 붙인 꼬리표 src(예: ?src=kakao.com).
 *   앱은 첫 기록 뒤 주소에서 src를 지워, 그 주소를 다시 공유해도 출처가 따라가지 않게 한다.
 */
export function externalReferrer(
  referrer: string | null | undefined,
  search: string,
  ownHost: string | null | undefined
): string | null {
  try {
    const host = referrer ? new URL(referrer).hostname.toLowerCase() : '';
    const fromSelf = host && (host === ownHost || OWN.test(host));
    if (host && !fromSelf) return HOST.test(host) && host.length <= 100 ? host : null;
    const source = (new URLSearchParams(search).get('src') || '').toLowerCase();
    // 알림 클릭 꼬리표(push.digest 등)는 도메인이 아니라 알림 종류다. 유입 도메인으로 세지 않는다(pushOpenSubject가 따로 센다).
    if (source.startsWith('push.')) return null;
    return HOST.test(source) && source.length <= 100 && !OWN.test(source) && source !== ownHost ? source : null;
  } catch {
    return null;
  }
}

/**
 * 접속 환경 묶음(관리자 '접속 환경' 지표). 브라우저 정보 원문은 보내지 않고 아래 여섯 가지 중 하나만 보낸다.
 * pwa: 홈 화면 아이콘으로 연 앱 · kakao: 카카오톡 · naver: 네이버 앱 · inapp: 그 밖의 앱 안 브라우저 · mobile: 휴대폰·태블릿 브라우저 · pc: 그 밖.
 * 앱 안 브라우저는 웹 푸시를 받을 수 없어(pushSupport) 알림 설계에 이 비율이 필요하다.
 */
/** 접속 환경 묶음. */
export type ClientKind = 'pwa' | 'kakao' | 'naver' | 'inapp' | 'mobile' | 'pc';
export function clientKind(
  userAgent = '',
  { standalone = false, touchMac = false }: { standalone?: boolean; touchMac?: boolean } = {}
): ClientKind {
  if (standalone) return 'pwa';
  if (/KAKAOTALK/i.test(userAgent)) return 'kakao';
  if (/NAVER\(inapp/i.test(userAgent)) return 'naver';
  if (/Instagram|FBAN|FBAV|Line\/|DaumApps|everytimeApp|; wv\)/i.test(userAgent)) return 'inapp';
  if (touchMac || /Android|iPhone|iPad|iPod|Mobile/i.test(userAgent)) return 'mobile';
  return 'pc';
}
const CLIENT_SENT_KEY = 'toady.analytics.client';
/** 접속 환경을 탭(세션 저장소)마다 한 번만 보낸다. 저장소가 막혀 있으면 이번 화면에서 한 번만. */
let clientSentInMemory = false;
/** 행동 기록 함수(trackAction과 같은 모양). */
type TrackFn = (action: string, subject: string) => unknown;
export function sendClientKindOnce(
  track: TrackFn,
  kind: string,
  storage: Pick<Storage, 'getItem' | 'setItem'>
): boolean {
  try {
    if (storage.getItem(CLIENT_SENT_KEY) === kind) return false;
  } catch {
    if (clientSentInMemory) return false;
  }
  clientSentInMemory = true;
  try {
    storage.setItem(CLIENT_SENT_KEY, kind);
  } catch {
    /* 이번 화면에서만 기억 */
  }
  track('client_kind', `tool/client-${kind}`);
  return true;
}

/** 알림 클릭 꼬리표(src=push.digest 등)를 행동 기록 이름으로 바꾼다. 정해진 값이 아니면 null. */
const PUSH_SOURCES: Record<string, string> = {
  'push.digest': 'tool/push-digest',
  'push.result': 'tool/push-result',
  'push.message': 'tool/push-message',
  'push.notice': 'tool/push-notice',
  'push.other': 'tool/push-other',
};
export function pushOpenSubject(source: string | null | undefined): string | null {
  return PUSH_SOURCES[(source || '').toLowerCase()] || null;
}

/**
 * 이 브라우저의 방문자 ID를 읽는다(/my-visitor-id 화면). 없거나 형식이 다르면 기록기와 같은 규칙으로 새로 만들어 저장한다.
 * 저장소가 막혀 있으면 null(저장되지 않는 ID를 보여 주면 관리자에 등록해도 다음 방문과 맞지 않는다).
 * 이 함수는 조회 기록을 보내지 않는다.
 */
export function ensureVisitorId(
  storage: Pick<Storage, 'getItem' | 'setItem'>,
  randomUUID: () => string
): string | null {
  try {
    const saved = storage.getItem(VISITOR_KEY);
    if (UUID.test(saved || '')) return saved;
    const created = randomUUID();
    storage.setItem(VISITOR_KEY, created);
    return storage.getItem(VISITOR_KEY) === created ? created : null;
  } catch {
    return null;
  }
}

/**
 * 저장소 차단 시 메모리 식별자로 동작하며, 조회 실패는 화면으로 전파하지 않는다.
 * storage·fetcher·randomUUID·now를 밖에서 받는 것은 테스트에서 가짜를 넣기 위해서다.
 * 돌려주는 track(path)는 클로저로 visitor·session·first를 기억한다(이 함수가 끝나도 값이 남는다).
 */
/** 세션: 무작위 ID와 마지막으로 움직인 시각(ms). 저장 값이라 모양을 믿지 않고 확인한다. */
interface PageSession {
  id?: unknown;
  lastSeen?: unknown;
}
export interface PageViewTrackerOptions {
  apiUrl: string;
  storage: Pick<Storage, 'getItem' | 'setItem'>;
  fetcher: (url: string, init: RequestInit) => Promise<Pick<Response, 'ok' | 'status'>>;
  randomUUID: () => string;
  now?: () => number;
  referrerHost?: () => string | null;
}
export function createPageViewTracker({
  apiUrl,
  storage,
  fetcher,
  randomUUID,
  now = Date.now,
  referrerHost = () => null,
}: PageViewTrackerOptions): (path: string) => Promise<void> {
  let visitor: string | null | undefined;
  let session: PageSession | null | undefined;
  let first = true;
  const read = (key: string): string | null => {
    try {
      return storage.getItem(key);
    } catch {
      return null;
    }
  };
  const write = (key: string, value: string) => {
    try {
      storage.setItem(key, value);
    } catch {
      /* 비공개 모드 등 */
    }
  };
  return async function track(path: string): Promise<void> {
    if (!PATHS.has(path)) return;
    try {
      visitor ||= read(VISITOR_KEY);
      const visitorId: string = visitor && UUID.test(visitor) ? visitor : randomUUID();
      visitor = visitorId;
      write(VISITOR_KEY, visitorId);
      try {
        session = (JSON.parse(read(SESSION_KEY) as string) as PageSession | null) || session;
      } catch {
        /* 저장 값 손상 */
      }
      const time = now();
      let started = false;
      const lastSeen = session?.lastSeen;
      let current: { id: string; lastSeen: number };
      if (
        !UUID.test(String(session?.id || '')) ||
        typeof lastSeen !== 'number' ||
        !Number.isFinite(lastSeen) ||
        time - lastSeen >= SESSION_TIMEOUT ||
        time < lastSeen
      ) {
        current = { id: randomUUID(), lastSeen: time };
        started = true;
      } else current = session as { id: string; lastSeen: number };
      session = current;
      // 유입처는 페이지를 처음 연 순간의 새 세션에만 붙인다. 같은 탭에서 세션이 만료돼도 옛 유입처를 다시 쓰지 않는다.
      const source = first && started ? referrerHost() : null;
      first = false;
      current.lastSeen = time;
      write(SESSION_KEY, JSON.stringify(current));
      const body = JSON.stringify({
        eventId: randomUUID(),
        visitorId,
        sessionId: current.id,
        path,
        ...(source ? { referrerHost: source } : {}),
      });
      // JWT를 보내지 않으며, 재시도에서도 같은 이벤트 ID를 유지한다.
      for (let attempt = 0; attempt < 2; attempt++) {
        const controller = new AbortController();
        const timeout = setTimeout(() => controller.abort(), 5000);
        try {
          const response = await fetcher(`${apiUrl}/api/v1/analytics/page-views`, {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body,
            credentials: 'omit',
            keepalive: true,
            signal: controller.signal,
          });
          // 4xx는 다시 보내도 같은 결과라 멈춘다. 5xx(서버 오류)만 한 번 더 보낸다.
          if (response.ok || response.status < 500) return;
        } catch {
          /* 네트워크 오류는 한 번만 재시도한다. */
        } finally {
          clearTimeout(timeout);
        }
      }
    } catch {
      /* 통계 기능이 서비스 이용을 방해하지 않도록 한다. */
    }
  };
}
