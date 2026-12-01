import test from 'node:test';
import assert from 'node:assert/strict';
import {
  alertActive,
  alertUseful,
  dayLabel,
  dueLabel,
  nearbyLine,
  nextDetailEvent,
  nextEventText,
  resultLookupNeeded,
} from '../src/features/planner/detailNextRules.js';
import { clientKind, sendClientKindOnce } from '../src/features/analytics/pageViews.js';
import { detailCloseSteps, stackedDetailTarget } from '../src/utils/overlay.util.js';

test('다음 일정: 오늘 이후 가장 가까운 일정, 같은 날 일정은 한 줄로 묶는다', () => {
  const events = [
    { label: '특별공급 시작', date: '2026-11-16' },
    { label: '1순위 해당지역', date: '2026-12-02' },
    { label: '1순위 기타지역', date: '2026-12-02' },
    { label: '당첨자 발표', date: '2026-12-09' },
  ];
  const next = nextDetailEvent(events, '2026-11-28');
  assert.equal(next.date, '2026-12-02');
  assert.equal(next.days, 4);
  assert.equal(nextEventText(next), '1순위 (해당·기타지역) 12.2(수) · D-4');
  assert.equal(nextDetailEvent(events, '2026-12-09').days, 0, '발표 당일도 다음 일정');
  assert.equal(nextDetailEvent(events, '2026-12-10'), null, '일정이 모두 지나면 없음');
  assert.equal(nextDetailEvent([], '2026-11-28'), null);
  assert.equal(dueLabel(0), '오늘');
  assert.equal(dueLabel(1), '내일');
  assert.equal(dayLabel('2026-11-29'), '11.29(일)');
});

test('공개 결과는 접수가 시작된 APT 공고만 조회한다', () => {
  assert.equal(resultLookupNeeded('apt/1/1', '2026-11-16', '2026-11-28'), true);
  assert.equal(resultLookupNeeded('apt/1/1', '2026-12-02', '2026-11-28'), false, '접수 전');
  assert.equal(resultLookupNeeded('remaining/1/1', '2026-11-16', '2026-11-28'), false, 'APT만 결과 공개');
  assert.equal(resultLookupNeeded('apt/1/1', '', '2026-11-28'), false);
});

test('알림 받는 중: 저장한 공고에 이 기기 푸시(관심 공고 범위) 또는 회원 메일 알림이 켜졌을 때만', () => {
  const push = { subscribed: true, scope: { favorites: true } };
  assert.equal(alertActive({ saved: false, push }), false, '저장하지 않은 공고는 알림 대상이 아니다');
  assert.equal(alertActive({ saved: true, push }), true);
  assert.equal(
    alertActive({ saved: true, push: { subscribed: true, scope: { favorites: false } } }),
    false,
    '관심 공고 알림을 끈 구독'
  );
  assert.equal(
    alertActive({
      saved: true,
      item: { emailEnabled: true },
      push: { subscribed: false },
      loggedIn: true,
      remindersEnabled: true,
    }),
    true
  );
  assert.equal(
    alertActive({
      saved: true,
      item: { emailEnabled: true },
      push: { subscribed: false },
      loggedIn: true,
      remindersEnabled: false,
    }),
    false,
    '메일 서비스가 꺼져 있으면 아님'
  );
  assert.equal(
    alertActive({
      saved: true,
      item: { emailEnabled: true },
      push: { subscribed: false },
      loggedIn: false,
      remindersEnabled: true,
    }),
    false
  );
});

test('같은 지역 공고 한 줄: 상태·기간(상시 접수·모집공고일)·예정 D-n', () => {
  const today = '2026-11-28';
  assert.deepEqual(
    nearbyLine(
      { status: 'UPCOMING', start: '2026-12-02', end: '2026-12-04', typeLabel: 'APT', houseKind: '민영' },
      today
    ),
    { status: '접수 예정', period: '접수 12.2~12.4 · D-4', kind: 'APT · 민영' }
  );
  assert.equal(
    nearbyLine({ status: 'OPEN', start: '2026-11-01', end: '9999-12-31', typeLabel: '무순위' }, today).period,
    '접수 11.1~ 상시'
  );
  assert.equal(nearbyLine({ status: 'CLOSED', start: '2026-11-16', end: '2026-11-16' }, today).period, '접수 11.16');
  assert.equal(nearbyLine({ status: 'CLOSED', start: null, announced: '2026-10-30' }, today).period, '모집공고 10.30');
});

test('접속 환경 묶음: 원문 대신 여섯 가지 중 하나, 탭마다 한 번만 보낸다', () => {
  assert.equal(clientKind('Mozilla/5.0 (iPhone) KAKAOTALK 10.1'), 'kakao');
  assert.equal(clientKind('Mozilla/5.0 (iPhone) NAVER(inapp; search; 2000; 12.0.0)'), 'naver');
  assert.equal(clientKind('Mozilla/5.0 (Linux; Android 14; wv) Instagram'), 'inapp');
  assert.equal(clientKind('Mozilla/5.0 (Linux; Android 14) Chrome Mobile'), 'mobile');
  assert.equal(clientKind('Mozilla/5.0 (Macintosh) Safari', { touchMac: true }), 'mobile', '아이패드');
  assert.equal(clientKind('Mozilla/5.0 (Windows NT 10.0) Chrome'), 'pc');
  assert.equal(clientKind('Mozilla/5.0 (iPhone) KAKAOTALK', { standalone: true }), 'pwa');
  const data = new Map(),
    sent = [];
  const storage = { getItem: k => data.get(k) ?? null, setItem: (k, v) => data.set(k, v) };
  assert.equal(
    sendClientKindOnce((a, s) => sent.push([a, s]), 'naver', storage),
    true
  );
  assert.equal(
    sendClientKindOnce((a, s) => sent.push([a, s]), 'naver', storage),
    false
  );
  assert.deepEqual(sent, [['client_kind', 'tool/client-naver']]);
});

test('상세 위에 다른 공고를 쌓아 연다: 공고 주소는 경로째, 다른 메뉴는 subscriptSeq만 바꾸고 닫기는 쌓인 칸까지', () => {
  const onAnnouncement = stackedDetailTarget(
    { pathname: '/announcements/apt/1/1', search: '?tabType=detail&comment=9', state: { detailOverlay: true } },
    'apt/2/2',
    'detail'
  );
  assert.equal(onAnnouncement.to.pathname, '/announcements/apt/2/2');
  assert.equal(onAnnouncement.to.search, '?tabType=detail', '댓글 위치·subscriptSeq는 따라가지 않는다');
  assert.equal(detailCloseSteps(onAnnouncement.state), 2, '새 공고의 닫기는 이전 상세까지 닫는다');
  const onMenu = stackedDetailTarget(
    { pathname: '/my', search: '?subscriptSeq=apt%2F1%2F1&tabType=rate', state: { plannerDetail: true } },
    'urban/3/3',
    'detail'
  );
  assert.equal(onMenu.to.pathname, '/my');
  assert.equal(new URLSearchParams(onMenu.to.search).get('subscriptSeq'), 'urban/3/3');
  assert.equal(new URLSearchParams(onMenu.to.search).get('tabType'), 'detail');
  assert.equal(
    stackedDetailTarget({ pathname: '/announcements/apt/1/1', search: '', state: null }, 'apt/2/2', 'detail').state,
    null,
    '직접 연 주소는 쌓을 칸이 없다'
  );
});

test('유형 이름과 주택 구분이 같은 말이면 한 번만 적는다', () => {
  assert.equal(
    nearbyLine(
      { status: 'CLOSED', start: '2026-11-13', end: '2026-11-13', typeLabel: '임의공급', houseKind: '임의공급' },
      '2026-11-28'
    ).kind,
    '임의공급'
  );
  assert.equal(
    nearbyLine(
      {
        status: 'CLOSED',
        start: '2026-11-10',
        end: '2026-11-10',
        typeLabel: '공공지원 민간임대',
        houseKind: '공공지원민간임대',
      },
      '2026-11-28'
    ).kind,
    '공공지원 민간임대'
  );
});

test('알림 버튼은 내일 이후 일정이 남아 있을 때만(오늘이 마지막 일정이면 알림이 가지 않는다)', () => {
  const events = [
    { label: '당첨자 발표', date: '2026-11-28' },
    { label: '계약 시작', date: '2026-12-07' },
  ];
  assert.equal(alertUseful(events, '2026-11-28'), true);
  assert.equal(alertUseful(events, '2026-12-07'), false, '마지막 일정 당일');
  assert.equal(alertUseful([], '2026-11-28'), false);
});

test('상세를 열고 닫을 때 뒤의 캘린더(첫 화면·지역 캘린더) 위치를 지킨다', async () => {
  const { shouldScrollTop } = await import('../src/hooks/useScrollTopOnNavigate.js');
  const region = '/regions/%EA%B2%BD%EA%B8%B0%EB%8F%84',
    detail = '/announcements/apt/1/1';
  assert.equal(shouldScrollTop('/', detail, 'PUSH'), false);
  assert.equal(shouldScrollTop(region, detail, 'PUSH'), false, '지역 캘린더에서 상세를 열어도 목록 위치 유지');
  assert.equal(shouldScrollTop(`${region}/%ED%8C%8C%EC%A3%BC%EC%8B%9C`, detail, 'PUSH'), false);
  assert.equal(shouldScrollTop(detail, region, 'POP'), false, '뒤로가기로 닫기');
  assert.equal(shouldScrollTop(detail, '/', 'REPLACE'), false, '주소로 바로 연 상세 닫기');
  assert.equal(shouldScrollTop(detail, '/announcements/apt/2/2', 'PUSH'), false, '같은 지역 다른 청약');
  assert.equal(shouldScrollTop(detail, region, 'PUSH'), true, '상세 안 링크로 다른 지역 캘린더를 새로 열면 맨 위');
  assert.equal(shouldScrollTop('/regions', detail, 'PUSH'), true, '지역 목록 화면은 캘린더가 아니다');
  assert.equal(shouldScrollTop(region, '/', 'REPLACE'), false, '지역 캘린더에서 조건을 바꿔 첫 화면 주소로 교체');
  assert.equal(shouldScrollTop('/', region, 'PUSH'), true, '다른 캘린더를 새로 열면 맨 위');
  assert.equal(shouldScrollTop('/', '/my', 'PUSH'), true);
  assert.equal(shouldScrollTop('/', '/my', 'PUSH', '#x'), false);
});

test('처음 연 칸으로 돌아온 경우도 뒤로가기로 본다(앱 안에서 이동한 뒤)', async () => {
  const { isReturnVisit, hasMovedInApp } = await import('../src/hooks/useScrollTopOnNavigate.js');
  assert.equal(hasMovedInApp(), false);
  assert.equal(isReturnVisit('POP', 'default'), false, '새 창으로 처음 연 칸');
  assert.equal(isReturnVisit('POP', 'abc'), true);
  assert.equal(isReturnVisit('PUSH', 'abc'), false);
});
