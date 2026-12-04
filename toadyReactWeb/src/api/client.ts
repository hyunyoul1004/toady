/**
 * @file client.ts
 * @description Fetch 기반 HTTP API 클라이언트 모듈
 * - Bearer 토큰 헤더 자동 주입
 * - 401 Unauthorized 시 세션 초기화
 * - 공통 에러 핸들링 및 응답 파싱
 * features 폴더 아래 api 파일의 함수들이 apiClient.get/post… 로 이 모듈을 거쳐 서버를 부른다.
 * 토큰은 zustand 인증 스토어(useAuthStore)에서 getState()로 읽는다. 컴포넌트 밖이라 훅 대신 getState를 쓴다.
 */
import config from 'config';
import { useAuthStore } from '@/features/auth/store/useAuthStore';

/** 계정·인증 API의 공통 응답 껍데기(서버 ResData): { data, resultCode, resultMessage }. */
export interface ResData<T = unknown> {
  data?: T | null;
  resultCode?: string;
  resultMessage?: string;
}
/**
 * 실패한 요청이 던지는 오류. message는 화면에 그대로 보여 줄 한국어 문구(errorText),
 * status는 HTTP 상태(응답이 없으면 0), cause는 네트워크 실패의 원래 오류다.
 */
export interface ApiError extends Error {
  status: number;
}
/** 요청 옵션. auth:false면 로그인 토큰을 싣지 않는다(익명 식별자를 보내는 요청용). */
export interface RequestOptions {
  auth?: boolean;
}
/** 쿼리 스트링으로 바꿀 값. undefined·null·빈 문자열은 빼고 보낸다. */
export type QueryParams = Record<string, unknown>;

/** HTTP 상태를 붙인 오류를 만든다. */
function apiError(message: string, status: number, options?: ErrorOptions): ApiError {
  return Object.assign(new Error(message, options), { status });
}

/**
 * 본문이 있는 요청에만 JSON 형식을 알린다. 본문 없는 GET·DELETE에 Content-Type이나 사용자 정의 헤더를 붙이면
 * 다른 출처(api.toady.co.kr)로 가는 요청마다 브라우저가 CORS 사전 요청(OPTIONS)을 한 번 더 보내 모바일에서 느려진다.
 */
const JSON_HEADERS: Record<string, string> = { 'Content-Type': 'application/json' };
const BASE_HEADERS = JSON_HEADERS;

/**
 * 화면과 동일한 인증 스토어의 토큰으로 Authorization 헤더를 생성합니다.
 * 반환: HTTP Headers 객체
 */
export function getAuthHeaders(): Record<string, string> {
  // 화면과 요청이 같은 인증 상태를 사용한다. 다른 탭의 변경은 storage 이벤트로 반영한다.
  const accessToken = useAuthStore.getState().accessToken;
  return {
    ...(accessToken ? { Authorization: `Bearer ${accessToken}` } : {}),
    ...BASE_HEADERS,
  };
}

/** 네트워크가 끊기거나 서버가 응답하지 못했을 때 화면에 보여 줄 문구. */
export const CONNECTION_ERROR_MESSAGE = '연결이 불안정해요. 잠시 후 다시 시도해 주세요.';
const HANGUL = /[가-힣]/;

/**
 * 실패 응답을 화면에 보여 줄 한국어 문구로 바꾼다. 서버가 보낸 한국어 안내(message·resultMessage)는 그대로 쓰고,
 * 영어 기본 문구('Access Denied'·statusText 등)나 본문 없는 응답은 상태별 고정 문구로 바꾼다.
 */
export function errorText(status: number, data: unknown): string {
  const body = data as { message?: unknown; resultMessage?: unknown } | null | undefined;
  const server = [body?.message, body?.resultMessage].find(
    (text): text is string => typeof text === 'string' && HANGUL.test(text)
  );
  if (server) return server;
  if (status === 401) return '로그인이 필요해요. 다시 로그인해 주세요.';
  if (status === 403) return '이 작업을 할 수 있는 권한이 없어요.';
  if (status === 404) return '찾는 정보가 없어요.';
  if (status === 429) return '요청이 많아요. 잠시 후 다시 시도해 주세요.';
  return CONNECTION_ERROR_MESSAGE;
}

/**
 * HTTP 응답을 검증하고 데이터를 반환합니다.
 * response: Fetch Response 객체 → 파싱한 JSON 데이터(모양은 부른 쪽이 T로 정한다. 서버 응답을 그대로 믿지 말고 필요한 값은 확인해 쓴다).
 * 본문이 없으면 { resultCode: 'SUCCESS', resultMessage: '성공' }을 돌려준다.
 */
export async function handleResponse<T = unknown>(
  response: Response,
  requestToken: string | null | undefined = null
): Promise<T> {
  const text = await response.text();
  // 다른 탭에서 계정이 바뀐 뒤 도착한 이전 응답은 새 세션을 변경하지 못한다.
  useAuthStore.getState().syncFromStorage();
  let data: unknown;

  if (text) {
    try {
      data = JSON.parse(text);
    } catch {
      data = { rawText: text };
    }
  }

  if (!response.ok) {
    if (response.status === 401 && requestToken && useAuthStore.getState().accessToken === requestToken) {
      // 401 Unauthorized 시 토큰 만료 처리. 요청 때 쓴 토큰이 지금 토큰과 같을 때만 지운다(이미 새로 로그인했으면 그대로 둔다).
      // auth-logout 이벤트는 useAuthStore가 받아 로그아웃 상태로 바꾼다.
      // 저장소가 막혀 있어도 이벤트는 보내 화면이 로그아웃 상태로 바뀌게 한다.
      try {
        localStorage.removeItem('user');
      } catch {
        /* 저장소 접근 불가 */
      }
      window.dispatchEvent(new Event('auth-logout'));
    }

    const errorMessage = errorText(response.status, data);

    // 호출하는 쪽이 상태별로 다르게 다룰 수 있게 HTTP 상태를 함께 넘긴다(예: 404 원본 없음).
    return Promise.reject(apiError(errorMessage, response.status));
  }

  // 서버가 응답 헤더로 새 토큰을 주면(만료가 가까운 토큰 연장) 스토어의 토큰을 바꿔 둔다.
  const authorization = response.headers.get('Authorization');
  if (requestToken && authorization?.startsWith('Bearer ')) {
    useAuthStore.getState().renewToken(requestToken, authorization.slice(7));
  }

  return (data || { resultCode: 'SUCCESS', resultMessage: '성공' }) as T;
}

// '/api/...' 같은 상대 경로는 환경별 API 주소(config.apiUrl)를 앞에 붙이고, http로 시작하면 그대로 쓴다.
const toUrl = (endpoint: string) => (endpoint.startsWith('http') ? endpoint : `${config.apiUrl}${endpoint}`);

/**
 * 공통 요청: auth가 false면 로그인 토큰을 싣지 않는다. body는 이미 직렬화된 문자열(없으면 생략).
 * 응답 처리에 요청 당시 토큰을 넘겨, 다른 세션으로 바뀐 뒤 도착한 응답이 새 세션을 건드리지 않게 한다.
 */
async function send<T>(
  method: string,
  url: string,
  { auth = true, body }: { auth?: boolean; body?: string } = {}
): Promise<T> {
  const headers = auth ? getAuthHeaders() : { ...BASE_HEADERS };
  if (body === undefined) delete headers['Content-Type'];
  let res: Response;
  try {
    res = await fetch(url, body === undefined ? { method, headers } : { method, headers, body });
  } catch (cause) {
    // 네트워크 끊김·CORS 실패는 브라우저마다 영어 문구('Failed to fetch' 등)라 고정 문구로 바꾼다. status 0은 응답 없음.
    throw apiError(CONNECTION_ERROR_MESSAGE, 0, { cause });
  }
  return handleResponse<T>(res, headers.Authorization?.slice(7));
}

/**
 * 기본 apiClient 객체 (GET, POST, PUT, PATCH, DELETE)
 */
export const apiClient = {
  /**
   * GET 요청. endpoint: 경로(예: '/api/v1/announcements'), params: 쿼리 스트링 객체,
   * options.auth:false면 로그인 토큰을 싣지 않는다(익명 식별자를 보내는 요청용).
   */
  async get<T = unknown>(
    endpoint: string,
    params?: QueryParams | null,
    { auth = true }: RequestOptions = {}
  ): Promise<T> {
    let url = toUrl(endpoint);
    if (params) {
      const searchParams = new URLSearchParams();
      Object.entries(params).forEach(([key, val]) => {
        if (val !== undefined && val !== null && val !== '') {
          searchParams.append(key, String(val));
        }
      });
      const qs = searchParams.toString();
      if (qs) {
        url += (url.includes('?') ? '&' : '?') + qs;
      }
    }
    return send<T>('GET', url, { auth });
  },

  /**
   * POST 요청. body는 JSON으로 바꿔 보낸다(없으면 {}).
   */
  async post<T = unknown>(endpoint: string, body?: unknown, { auth = true }: RequestOptions = {}): Promise<T> {
    return send<T>('POST', toUrl(endpoint), { auth, body: JSON.stringify(body || {}) });
  },

  /** PUT 요청 */
  async put<T = unknown>(endpoint: string, body?: unknown): Promise<T> {
    return send<T>('PUT', toUrl(endpoint), { body: JSON.stringify(body || {}) });
  },

  /** PATCH 요청 */
  async patch<T = unknown>(endpoint: string, body?: unknown): Promise<T> {
    return send<T>('PATCH', toUrl(endpoint), { body: JSON.stringify(body || {}) });
  },

  /** DELETE 요청 */
  async delete<T = unknown>(endpoint: string): Promise<T> {
    return send<T>('DELETE', toUrl(endpoint));
  },
};

export default apiClient;
