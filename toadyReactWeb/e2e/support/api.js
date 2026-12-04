/**
 * E2E 공통 준비: API 응답 기록·재생, 날짜 고정, 외부 요청 차단.
 *
 * - 재생(기본): /api/ 요청을 e2e/fixtures/api.json에 기록한 응답으로 돌려준다. 기록에 없는 요청은 404 JSON으로 답하고
 *   테스트가 끝날 때 그 목록으로 실패시킨다(화면이 새 API를 부르기 시작했다는 뜻이니 다시 기록한다).
 * - 기록(E2E_RECORD=1, npm run e2e:record): 같은 요청을 운영 공개 API(E2E_ORIGIN, 기본 https://www.toady.co.kr)에서 읽어 와
 *   화면에 주고 파일에 쌓는다. GET과 조회용 POST(요약·결과)만 보낸다.
 *   기록 중 운영 응답이 오류(404 말고 4xx·5xx)면 파일에 남기지 않고 테스트를 실패시킨다(오류 응답이 기록본이 되지 않게).
 *   429(요청 제한)를 한 번 받으면 같은 실행의 나머지 요청은 운영에 보내지 않는다(제한이 풀릴 때까지 IP가 잠긴다).
 *   요청 사이에 잠깐 쉬어 운영 서버에 한꺼번에 몰리지 않게 한다.
 * - 모집공고문 PDF(notice-documents)는 운영이 청약홈을 대신 조회하는 비싼 요청이라 요청 제한이 낮다. 기록 중에도 운영에 보내지 않고
 *   '연결된 PDF 없음'(EMPTY) 응답을 기록한다(화면은 안내 문구만 보여 준다).
 * - 이야기·답글·쪽지처럼 회원이 쓴 글은 기록하기 전에 익명으로 바꾼다(anonymize): 본문은 정해 둔 문장, 닉네임은 '회원1'처럼,
 *   회원 번호는 작은 가짜 번호로. 실제 회원의 글·닉네임이 저장소에 남지 않게 한다.
 * - 방문 통계(page-views·events·client-kind)는 어느 쪽이든 서버로 보내지 않고 204로 끝낸다(운영 지표를 더럽히지 않게).
 * - 카카오 지도·공유 SDK 같은 외부 스크립트는 막는다(테스트가 외부 서비스 상태에 흔들리지 않게).
 * - 날짜: 기록한 시각(recordedAt)으로 브라우저 시계를 고정한다. 앱의 '오늘'·D-day가 기록한 응답과 맞는다.
 */
import { test as base, expect } from '@playwright/test';
import { createHash } from 'node:crypto';
import { existsSync, readFileSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';

const FIXTURE = fileURLToPath(new URL('../fixtures/api.json', import.meta.url));
const RECORD = Boolean(process.env.E2E_RECORD);
const ORIGIN = (process.env.E2E_ORIGIN || 'https://www.toady.co.kr').replace(/\/+$/, '');
// 운영에 보내도 되는 조회용 POST. 그 밖의 POST·PUT·DELETE는 기록 중에도 서버로 보내지 않는다.
const READ_POSTS = ['/api/v1/planner/summaries', '/api/v1/planner/results', '/api/v1/planner/price-gaps'];
const ANALYTICS = /\/api\/v1\/analytics\//;
const NOTICE_DOCUMENTS = /^\/api\/v1\/notice-documents\//;
// 서버 NoticeDocumentService.Result: status READY(PDF 목록) · EMPTY(연결된 PDF 없음) · UNAVAILABLE(청약홈 확인 실패).
const NO_DOCUMENT = JSON.stringify({ status: 'EMPTY', documents: [] });
// 기록할 때 운영 요청 사이에 쉬는 시간(ms).
const RECORD_GAP_MS = 250;
// 운영에 넘기지 않는 요청 헤더: 미리보기 주소를 가리키는 값과 쿠키.
const FORWARD_SKIP = /^(origin|referer|cookie|host|sec-fetch-.*)$/i;
const sleep = ms => new Promise(resolve => setTimeout(resolve, ms));

/**
 * 회원이 쓴 글을 익명으로 바꾼다. 응답 JSON을 훑어, 회원 번호나 닉네임이 붙은 항목(이야기·답글·쪽지 등)만 고친다.
 * - 닉네임(…NicName·nickname 등): 원래 닉네임마다 '회원1', '회원2' … (같은 사람은 같은 이름)
 * - 회원 번호(userSeq·createUserSeq·…UserSeq): 원래 번호마다 9001, 9002 … (같은 사람은 같은 번호)
 * - 본문·제목: 정해 둔 문장. 프로필 사진 주소는 지우고, 기본 아이콘 이름(영문 낱말)만 남긴다.
 * 공고·통계처럼 회원 정보가 없는 항목은 그대로 둔다. 기록 실행 하나 안에서 같은 번호표를 쓴다(작업자 하나로 돈다).
 */
const fakeNames = new Map();
const fakeSeqs = new Map();
const NICKNAME = /^(userNicName|nickname|nickName|nicName|.+NicName|.+Nickname)$/;
const USER_SEQ = /^(userSeq|.+UserSeq|.+userSeq)$/;
const AVATAR = /(avatar|profileImage|profileUrl|imageUrl|photo)/i;
const TEXT = /^(content|body|text|message|title|preview|lastMessage)$/;
const PLACEHOLDER = {
  title: '테스트 이야기 제목이에요',
  default: '테스트용으로 바꾼 이야기 내용이에요. 실제 회원의 글이 아니에요.',
};

function fakeSeq(value) {
  if (value == null || value === '') return value;
  if (!fakeSeqs.has(String(value))) fakeSeqs.set(String(value), 9000 + fakeSeqs.size + 1);
  return fakeSeqs.get(String(value));
}
function fakeName(value) {
  if (value == null || value === '') return value;
  if (!fakeNames.has(String(value))) fakeNames.set(String(value), `회원${fakeNames.size + 1}`);
  return fakeNames.get(String(value));
}
export function anonymize(value) {
  if (Array.isArray(value)) return value.map(anonymize);
  if (!value || typeof value !== 'object') return value;
  const keys = Object.keys(value);
  const personal = keys.some(key => NICKNAME.test(key) || USER_SEQ.test(key));
  const out = {};
  for (const key of keys) {
    const field = value[key];
    if (NICKNAME.test(key)) out[key] = fakeName(field);
    else if (USER_SEQ.test(key)) out[key] = fakeSeq(field);
    else if (personal && AVATAR.test(key)) out[key] = null;
    else if (personal && key === 'profileIcon')
      out[key] = typeof field === 'string' && /^[a-z_-]+$/.test(field) ? field : null;
    else if (personal && TEXT.test(key) && typeof field === 'string')
      out[key] = field ? PLACEHOLDER[key] || PLACEHOLDER.default : field;
    else out[key] = anonymize(field);
  }
  return out;
}
/** 응답 본문(JSON 글자)을 익명으로 바꾼다. JSON이 아니면 그대로. */
function anonymizeBody(body) {
  try {
    return JSON.stringify(anonymize(JSON.parse(body)));
  } catch {
    return body;
  }
}
// 이 실행에서 운영이 429(요청 제한)를 돌려줬는지. 한 번 받으면 더 보내지 않는다.
let rateLimited = false;

function readStore() {
  if (!existsSync(FIXTURE)) return { recordedAt: null, responses: {} };
  return JSON.parse(readFileSync(FIXTURE, 'utf8'));
}

/**
 * 요청 하나를 가리키는 키: 메서드 + 경로·쿼리 (+ 본문 해시).
 * 브라우저마다 새로 만드는 방문자 ID(visitorId)는 실행할 때마다 달라지므로 키에서 뺀다.
 */
function keyOf(request) {
  const url = new URL(request.url());
  url.searchParams.delete('visitorId');
  let body = request.postData();
  if (body) {
    try {
      const json = JSON.parse(body);
      if (json && typeof json === 'object') delete json.visitorId;
      body = JSON.stringify(json);
    } catch {
      /* JSON이 아니면 그대로 */
    }
  }
  const hash = body ? ' #' + createHash('sha1').update(body).digest('hex').slice(0, 12) : '';
  return `${request.method()} ${url.pathname}${url.search}${hash}`;
}

export const test = base.extend({
  page: async ({ page }, use) => {
    const store = readStore();
    if (RECORD && !store.recordedAt) store.recordedAt = new Date().toISOString();
    if (!RECORD && !store.recordedAt)
      throw Error('e2e/fixtures/api.json이 없어요. npm run e2e:record로 먼저 기록해 주세요.');
    const recorded = {};
    const missing = new Set();
    // 기록 중 운영이 돌려준 오류 응답(파일에 남기지 않는다). 테스트가 끝날 때 실패로 알린다.
    const failures = [];

    // 기록본과 같은 날짜로 고정한다(타이머는 그대로 흐른다).
    if (!RECORD) await page.clock.setFixedTime(new Date(store.recordedAt));

    await page.route(/^https?:\/\/(?!localhost)[^/]*(kakao|daumcdn)[^/]*\//, route => route.abort());
    await page.route('**/api/**', async route => {
      const request = route.request();
      const url = new URL(request.url());
      if (ANALYTICS.test(url.pathname)) return route.fulfill({ status: 204 });
      const key = keyOf(request);
      if (RECORD) {
        const readable = request.method() === 'GET' || READ_POSTS.includes(url.pathname);
        if (!readable) return route.fulfill({ status: 204 });
        if (NOTICE_DOCUMENTS.test(url.pathname)) {
          recorded[key] = { status: 200, contentType: 'application/json', body: NO_DOCUMENT };
          return route.fulfill(recorded[key]);
        }
        if (rateLimited) {
          failures.push(`${key} → 보내지 않음(앞서 429)`);
          return route.fulfill({ status: 503, contentType: 'application/json', body: '{"resultCode":"E2E_STOPPED"}' });
        }
        await sleep(RECORD_GAP_MS);
        // 원래 요청의 헤더(Content-Type 등)를 그대로 보낸다. headers를 주면 통째로 바뀌므로 기존 헤더를 펼쳐 넣는다.
        // 단, 미리보기 주소(localhost)를 가리키는 Origin·Referer는 운영 CORS가 403으로 막으므로 뺀다(쿠키도 보내지 않는다).
        const headers = Object.fromEntries(
          Object.entries(request.headers()).filter(([name]) => !FORWARD_SKIP.test(name))
        );
        const response = await route.fetch({
          url: ORIGIN + url.pathname + url.search,
          headers: { ...headers, accept: 'application/json' },
        });
        const status = response.status();
        const contentType = response.headers()['content-type'] || 'application/json';
        const body = await response.text();
        // 404(없는 공고 등)는 화면이 다루는 정상 응답이라 기록한다. 그 밖의 오류는 기록하지 않고 실패로 알린다.
        if (status >= 400 && status !== 404) {
          if (status === 429) rateLimited = true;
          failures.push(`${key} → ${status}`);
          return route.fulfill({ status, contentType, body });
        }
        recorded[key] = { status, contentType, body: anonymizeBody(body) };
        return route.fulfill(recorded[key]);
      }
      const hit = store.responses[key];
      if (!hit) {
        missing.add(key);
        return route.fulfill({ status: 404, contentType: 'application/json', body: '{"resultCode":"E2E_MISSING"}' });
      }
      return route.fulfill({ status: hit.status, contentType: hit.contentType, body: hit.body });
    });

    await use(page);
    // 테스트가 끝날 때 아직 처리 중인 요청(기록 중에는 운영 응답을 기다리는 중일 수 있다)이 '테스트 끝남' 오류를 내며
    // 다음 테스트의 실패로 잡히지 않게 가로채기를 먼저 푼다.
    await page.unrouteAll({ behavior: 'ignoreErrors' });

    // 기록 중 오류 응답을 받았으면 기록하지 않고 크게 실패한다(429면 10분쯤 기다렸다가 한 번만 다시 기록).
    if (failures.length)
      throw Error(`운영 API가 오류를 돌려줘 기록하지 않았어요(429면 요청 제한, 잠시 뒤 다시):\n${failures.join('\n')}`);

    if (RECORD && Object.keys(recorded).length) {
      // 테스트마다 파일을 다시 읽어 합친다(여러 파일의 기록을 한 곳에 모은다).
      const latest = readStore();
      latest.recordedAt = latest.recordedAt || store.recordedAt;
      latest.responses = { ...latest.responses, ...recorded };
      latest.responses = Object.fromEntries(Object.entries(latest.responses).sort(([a], [b]) => a.localeCompare(b)));
      writeFileSync(FIXTURE, JSON.stringify(latest, null, 1) + '\n');
    }
    // 기록에 없는 요청이 있으면 실패로 알린다(화면이 새 API를 부르기 시작했다는 뜻: npm run e2e:record로 다시 기록).
    expect([...missing], '기록에 없는 API 요청 — npm run e2e:record로 다시 기록해 주세요').toEqual([]);
  },
});

export { expect };

/** 화면이 그 위치까지 스크롤되고 실제로 멈출 때까지 기다린다(스크롤 복원 확인용). */
export async function scrollTo(page, y) {
  await page.evaluate(top => window.scrollTo(0, top), y);
  await expect.poll(() => page.evaluate(() => Math.round(window.scrollY))).toBe(y);
}
