/**
 * 화면 이동 흐름: 상세를 열고 닫거나 뒤로가기해도 보던 위치가 그대로인지, 쌓아 연 상세에서 돌아오는지, 메뉴 왕복 뒤 위치가 남는지.
 * 공유 링크로 바로 들어온 상세, 뒤로·앞으로가기, 검색 조건 유지, 팝업·메뉴의 뒤로가기 닫기, 쌓아 연 상세의 한 번에 닫기도 본다.
 * 지금까지 브라우저로 손수 확인하던 흐름을 PC(1440)·모바일(375) 두 크기에서 자동으로 확인한다.
 */
import { expect, scrollTo, test } from './support/api.js';

const isMobile = testInfo => testInfo.project.name === 'mobile';

/** 화면 가운데쯤 보이는 공고 하나를 누른다. PC는 달력 일정, 모바일은 날짜별 목록 카드. */
async function openVisibleAnnouncement(page, testInfo, skip = 0) {
  const candidates = isMobile(testInfo)
    ? page.locator('[aria-label="모바일 청약 달력"] [aria-label$="상세 보기"]')
    : page.locator('a.fc-event');
  await expect(candidates.first()).toBeAttached();
  // 화면 안에 보이는 공고 중 skip번째(같은 공고만 거듭 열지 않게 건너뛸 수 있다).
  const index = await candidates.evaluateAll(
    (nodes, skipCount) =>
      nodes
        .map((node, i) => [node.getBoundingClientRect(), i])
        .filter(([box]) => box.top > 120 && box.bottom < window.innerHeight - 120 && box.width > 0)
        .map(([, i]) => i)[skipCount] ?? -1,
    skip
  );
  expect(index, '화면 안에 누를 공고가 있어야 한다').toBeGreaterThanOrEqual(0);
  const target = candidates.nth(index);
  // 직전에 닫은 상세(서랍·배경막)가 사라지며 아직 덮고 있으면, Playwright는 클릭할 자리를 찾느라 화면을 스크롤한다.
  // 사람처럼 '그 자리에 공고가 보일 때' 누르도록, 공고 가운데의 맨 위 요소가 그 공고가 될 때까지 기다린다.
  await expect
    .poll(() =>
      target.evaluate(node => {
        const box = node.getBoundingClientRect();
        const top = document.elementFromPoint(box.left + box.width / 2, box.top + box.height / 2);
        return Boolean(top && (top === node || node.contains(top)));
      })
    )
    .toBe(true);
  await target.click();
  await expect(page).toHaveURL(/\/announcements\//);
  await expect(page.getByRole('dialog')).toBeVisible();
}

const scrollY = page => page.evaluate(() => Math.round(window.scrollY));
/** 상세 본문 스크롤 영역(PC 서랍·모바일 전체 화면 모두 이 영역이 스크롤된다). */
const detailScroller = page => page.getByTestId('announcement-scroll');
const detailScrollTop = page => detailScroller(page).evaluate(node => Math.round(node.scrollTop));
/** 열린 상세의 제목(h1). 같은 지역 목록의 단추 글자와 섞이지 않게 제목만 본다. */
const detailHeading = page => page.getByRole('dialog').getByRole('heading', { level: 1 });

/** 불러오는 중 자리(스켈레톤)가 모두 사라져 화면 높이가 자리를 잡을 때까지 기다린다(늦게 그려진 위쪽 영역이 스크롤 위치를 밀지 않게). */
async function waitForContent(page) {
  await expect(page.locator('.MuiSkeleton-root')).toHaveCount(0);
}

/** 첫 화면 달력이 그려질 때까지 기다리고, 모바일은 공고가 있는 첫 날짜를 눌러 그날 목록을 연다. 그다음 y까지 내린다. */
async function openCalendar(page, testInfo, y, { goto = true } = {}) {
  if (goto) await page.goto('/');
  // 요약·목록이 모두 그려진 뒤에 내린다.
  await expect(page.getByRole('heading', { name: /오늘의 요약/ })).toBeVisible();
  if (isMobile(testInfo)) {
    const day = page.getByRole('button', { name: /청약 일정 [1-9]\d*건/ }).first();
    await expect(day).toBeVisible();
    // 이미 펼친 날짜면 다시 눌러 접지 않는다.
    if ((await day.getAttribute('aria-expanded')) !== 'true') await day.click();
    await expect(page.locator('[aria-label="모바일 청약 달력"] [aria-label$="상세 보기"]').first()).toBeVisible();
  } else {
    await expect(page.locator('a.fc-event').first()).toBeVisible();
  }
  await waitForContent(page);
  await scrollTo(page, y);
}

/** 같은 지역 다른 청약 목록이 있는 공고를 달력에서 찾아 연다(공고에 따라 목록이 없을 수 있다). */
async function openAnnouncementWithNearby(page, testInfo) {
  for (let attempt = 0; attempt < 6; attempt++) {
    await openVisibleAnnouncement(page, testInfo, attempt);
    // isVisible은 기다리지 않으므로, 목록 응답이 올 때까지 waitFor로 잠시 기다린다.
    const listed = await page
      .locator('.detail-nearby li button')
      .first()
      .waitFor({ state: 'visible', timeout: 5000 })
      .then(() => true)
      .catch(() => false);
    if (listed) return;
    await page.goBack();
    await expect(page.getByRole('dialog')).toBeHidden();
  }
  throw Error('같은 지역 목록이 있는 공고가 달력에 있어야 한다');
}

/** 같은 지역 다른 청약의 첫 공고를 눌러 상세를 하나 더 쌓는다. 새 상세의 제목이 그 공고 이름으로 바뀔 때까지 기다린다. */
async function openFirstNearby(page) {
  const nearby = page.locator('.detail-nearby');
  await nearby.scrollIntoViewIfNeeded();
  const name = (await nearby.locator('li button strong').first().textContent()).trim();
  await nearby.locator('li button').first().click();
  await expect(detailHeading(page)).toHaveText(name);
  return name;
}

test.describe('청약 캘린더 → 공고 상세', () => {
  test('닫기와 뒤로가기 모두 보던 위치로 돌아온다', async ({ page }, testInfo) => {
    const y = isMobile(testInfo) ? 600 : 1000;
    await openCalendar(page, testInfo, y);

    await openVisibleAnnouncement(page, testInfo);
    await page.getByRole('button', { name: '닫기', exact: true }).click();
    // 상세가 닫히는 동안(애니메이션) 달력을 가리고 있으면 Playwright가 다음 클릭 대상을 이리저리 스크롤해 맞추므로, 다 닫힐 때까지 기다린다.
    await expect(page.getByRole('dialog')).toBeHidden();
    await expect(page).toHaveURL(/\/$/);
    await expect.poll(() => scrollY(page)).toBe(y);

    await openVisibleAnnouncement(page, testInfo);
    await page.goBack();
    await expect(page.getByRole('dialog')).toBeHidden();
    await expect.poll(() => scrollY(page)).toBe(y);
  });

  test('지역 캘린더에서도 상세를 닫으면 위치가 그대로다', async ({ page }, testInfo) => {
    test.skip(isMobile(testInfo), '모바일 지역 캘린더는 첫 화면과 같은 날짜 목록이라 위 테스트로 확인한다');
    await page.goto('/regions/' + encodeURIComponent('경기도'));
    await expect(page).toHaveTitle(/경기도 청약 일정/);
    await expect(page.locator('a.fc-event').first()).toBeVisible();
    await waitForContent(page);
    await scrollTo(page, 900);
    await openVisibleAnnouncement(page, testInfo);
    await page.goBack();
    await expect(page).toHaveURL(/\/regions\//);
    await expect.poll(() => scrollY(page)).toBe(900);
  });

  test('탭을 바꿔도 뒤로가기 한 번이면 상세가 닫힌다', async ({ page }, testInfo) => {
    await openCalendar(page, testInfo, isMobile(testInfo) ? 600 : 1000);
    await openVisibleAnnouncement(page, testInfo);
    await page.getByRole('tab', { name: '경쟁률' }).click();
    await expect(page).toHaveURL(/tabType=rate/);
    await page.getByRole('tab', { name: '이야기' }).click();
    await expect(page).toHaveURL(/tabType=comment/);
    await page.goBack();
    await expect(page.getByRole('dialog')).toBeHidden();
    await expect(page).toHaveURL(/\/$/);
  });
});

test.describe('같은 지역 다른 청약', () => {
  test('다른 공고로 갔다가 뒤로가기하면 원래 공고의 목록 위치로 돌아온다', async ({ page }, testInfo) => {
    await openCalendar(page, testInfo, isMobile(testInfo) ? 600 : 1000);
    await openAnnouncementWithNearby(page, testInfo);
    const first = page.url();
    const firstName = (await detailHeading(page).textContent()).trim();
    await page.locator('.detail-nearby').scrollIntoViewIfNeeded();
    // 목록까지 내린 상세 본문의 스크롤 위치. 뒤로 오면 이 위치로 돌아와야 한다.
    const top = await detailScrollTop(page);
    expect(top, '같은 지역 목록은 상세 아래쪽에 있어 본문을 내려야 보인다').toBeGreaterThan(0);

    await openFirstNearby(page);
    expect(page.url()).not.toBe(first);

    await page.goBack();
    expect(page.url()).toBe(first);
    await expect(detailHeading(page)).toHaveText(firstName);
    // 원래 공고의 본문이 맨 위로 튀지 않고 보던 위치(목록)로 돌아온다. 목록이 본문 맨 아래라, 돌아온 뒤 머리글이 접혀
    // 스크롤 여유가 줄었으면 갈 수 있는 맨 아래가 그 위치다.
    const restored = () =>
      detailScroller(page).evaluate(
        (node, saved) => Math.abs(Math.round(node.scrollTop) - Math.min(saved, node.scrollHeight - node.clientHeight)),
        top
      );
    await expect.poll(restored).toBeLessThanOrEqual(5);
    await expect(page.locator('.detail-nearby')).toBeInViewport();
  });

  test('쌓아 연 상세의 닫기는 쌓인 상세를 한 번에 닫고 달력 위치로 돌아온다', async ({ page }, testInfo) => {
    const y = isMobile(testInfo) ? 600 : 1000;
    await openCalendar(page, testInfo, y);
    await openAnnouncementWithNearby(page, testInfo);
    await openFirstNearby(page);

    await page.getByRole('button', { name: '닫기', exact: true }).click();
    await expect(page.getByRole('dialog')).toBeHidden();
    await expect(page).toHaveURL(/\/$/);
    await expect.poll(() => scrollY(page)).toBe(y);
  });
});

test.describe('공유 링크로 바로 연 상세', () => {
  test('뒤로가기는 사이트를 떠나지 않고 상세만 닫고, 앞으로가기하면 다시 열린다', async ({ page }, testInfo) => {
    // 달력에서 공고 주소 하나를 얻은 뒤, 다른 사이트(빈 페이지)를 거쳐 그 주소로 바로 들어온다(카카오톡 링크처럼).
    await openCalendar(page, testInfo, isMobile(testInfo) ? 600 : 1000);
    await openVisibleAnnouncement(page, testInfo);
    const detailUrl = page.url();
    const name = (await detailHeading(page).textContent()).trim();
    await page.goto('about:blank');
    await page.goto(detailUrl);
    await expect(detailHeading(page)).toHaveText(name);

    await page.goBack();
    // 빈 페이지(사이트 밖)로 나가지 않고 같은 사이트의 캘린더가 남는다.
    await expect(page).toHaveURL(/^http:\/\/localhost:\d+\/$/);
    await expect(page.getByRole('dialog')).toBeHidden();
    await expect(page.getByRole('heading', { name: /오늘의 요약/ })).toBeVisible();

    await page.goForward();
    await expect(page).toHaveURL(detailUrl);
    await expect(detailHeading(page)).toHaveText(name);
  });

  test('앱에서 연 상세도 뒤로갔다 앞으로가면 다시 열린다', async ({ page }, testInfo) => {
    const y = isMobile(testInfo) ? 600 : 1000;
    await openCalendar(page, testInfo, y);
    await openVisibleAnnouncement(page, testInfo);
    const detailUrl = page.url();
    const name = (await detailHeading(page).textContent()).trim();
    await page.goBack();
    await expect(page.getByRole('dialog')).toBeHidden();
    await page.goForward();
    await expect(page).toHaveURL(detailUrl);
    await expect(detailHeading(page)).toHaveText(name);
  });
});

test.describe('검색 조건 유지', () => {
  test('유형을 끈 채 상세·다른 메뉴를 다녀와도 조건이 남는다', async ({ page }, testInfo) => {
    await page.goto('/');
    await expect(page.getByRole('heading', { name: /오늘의 요약/ })).toBeVisible();
    const filterButton = page.getByRole('button', { name: /^필터/ });
    await filterButton.click();
    const type = page.getByRole('button', { name: '민간임대', exact: true });
    await expect(type).toHaveAttribute('aria-pressed', 'true');
    await type.click();
    await expect(type).toHaveAttribute('aria-pressed', 'false');
    await expect(filterButton).toHaveText(/필터 1/);
    // 필터 칸을 접고 달력에서 상세를 열었다 닫는다.
    await filterButton.click();
    await openCalendar(page, testInfo, isMobile(testInfo) ? 600 : 1000, { goto: false });
    await openVisibleAnnouncement(page, testInfo);
    await page.getByRole('button', { name: '닫기', exact: true }).click();
    await expect(page.getByRole('dialog')).toBeHidden();
    await expect(filterButton).toHaveText(/필터 1/);

    // 다른 메뉴(맞춤 청약)로 갔다가 메뉴로 캘린더에 돌아온다.
    const nav = isMobile(testInfo) ? page.locator('nav.mobile-tabbar') : page.getByRole('navigation').first();
    await nav.getByRole('button', { name: '맞춤 청약' }).click();
    await expect(page).toHaveURL(/\/match/);
    await nav.getByRole('button', { name: isMobile(testInfo) ? '캘린더' : '청약 캘린더' }).click();
    await expect(page).toHaveURL(/\/$/);
    await expect(filterButton).toHaveText(/필터 1/);
    await filterButton.click();
    await expect(type).toHaveAttribute('aria-pressed', 'false');
    await expect(page.getByRole('button', { name: '1순위', exact: true })).toHaveAttribute('aria-pressed', 'true');
  });
});

test.describe('팝업·메뉴는 뒤로가기로 닫힌다', () => {
  test('로그인 창', async ({ page }, testInfo) => {
    await page.goto('/');
    await expect(page.getByRole('heading', { name: /오늘의 요약/ })).toBeVisible();
    if (isMobile(testInfo)) {
      // 모바일은 메뉴에서 로그인을 연다(메뉴와 로그인은 같은 레이어라 로그인으로 바뀐다).
      await page
        .locator('nav.mobile-tabbar')
        .getByRole('button', { name: /더보기/ })
        .click();
    }
    await page.getByRole('button', { name: '로그인', exact: true }).click();
    const login = page.getByRole('dialog').filter({ has: page.getByRole('heading', { name: '로그인', exact: true }) });
    await expect(login).toBeVisible();
    await page.goBack();
    await expect(login).toBeHidden();
    await expect(page.getByRole('dialog')).toHaveCount(0);
    await expect(page).toHaveURL(/\/$/);
    await expect(page.getByRole('heading', { name: /오늘의 요약/ })).toBeVisible();
  });

  test('모바일 더보기 메뉴', async ({ page }, testInfo) => {
    test.skip(!isMobile(testInfo), 'PC는 메뉴가 늘 왼쪽에 보여 여닫지 않는다');
    await page.goto('/');
    await expect(page.getByRole('heading', { name: /오늘의 요약/ })).toBeVisible();
    await page
      .locator('nav.mobile-tabbar')
      .getByRole('button', { name: /더보기/ })
      .click();
    // 메뉴 서랍은 '메뉴 닫기' 단추가 보이면 열린 것이다.
    const menu = page.getByRole('button', { name: '메뉴 닫기' });
    await expect(menu).toBeVisible();
    await page.goBack();
    await expect(menu).toBeHidden();
    await expect(page).toHaveURL(/\/$/);
  });

  test('상세의 공유 메뉴', async ({ page }, testInfo) => {
    await openCalendar(page, testInfo, isMobile(testInfo) ? 600 : 1000);
    await openVisibleAnnouncement(page, testInfo);
    const detailUrl = page.url();
    const share = page.getByRole('button', { name: '공고 공유하기' });
    // 카카오 키(VITE_KAKAO_MAP_KEY) 없이 빌드하면 메뉴 없이 바로 링크를 공유한다. 운영·CI 빌드는 키가 있어 메뉴가 열린다.
    test.skip((await share.getAttribute('aria-haspopup')) !== 'menu', '카카오 키 없이 빌드해 공유 메뉴가 없다');
    await share.click();
    const menu = page.getByRole('menu');
    await expect(menu).toBeVisible();
    await page.goBack();
    await expect(menu).toBeHidden();
    // 공유 메뉴만 닫히고 상세는 그대로다.
    await expect(page).toHaveURL(detailUrl);
    await expect(detailHeading(page)).toBeVisible();
  });
});

test.describe('메뉴 왕복', () => {
  test('이번 주 청약에서 상세·다른 메뉴를 다녀와도 위치가 남는다', async ({ page }, testInfo) => {
    await page.goto('/this-week');
    const cards = page.locator('button.explore-card');
    await expect(cards.first()).toBeVisible();
    await waitForContent(page);
    const y = 700;
    await scrollTo(page, y);

    const card = await cards.evaluateAll(nodes =>
      nodes.findIndex(node => {
        const box = node.getBoundingClientRect();
        return box.top > 120 && box.bottom < window.innerHeight - 120;
      })
    );
    await cards.nth(card).click();
    await expect(page.getByRole('dialog')).toBeVisible();
    await page.goBack();
    await expect(page.getByRole('dialog')).toBeHidden();
    await expect.poll(() => scrollY(page)).toBe(y);

    // 다른 메뉴(청약 캘린더)는 맨 위에서 열리고, 뒤로 오면 원래 위치.
    // 모바일은 하단 탭, PC는 왼쪽 메뉴. (본문 아래 꼬리말의 같은 이름 링크를 누르면 브라우저가 그 위치까지 내려간 뒤 떠나므로 쓰지 않는다.)
    const menu = isMobile(testInfo)
      ? page.locator('nav.mobile-tabbar').getByRole('button', { name: '캘린더' })
      : page.getByRole('button', { name: '청약 캘린더' });
    await menu.first().click();
    await expect(page).toHaveURL(/\/$/);
    await expect.poll(() => scrollY(page)).toBe(0);
    await page.goBack();
    await expect(page).toHaveURL(/\/this-week$/);
    await expect.poll(() => scrollY(page)).toBe(y);
  });
});

test.describe('없는 주소', () => {
  test('찾을 수 없는 페이지 안내와 갈 곳을 보여 주고, 검색에서 뺀다', async ({ page }) => {
    await page.goto('/no-such-page/here');
    await expect(page.getByRole('heading', { name: '찾을 수 없는 페이지예요' })).toBeVisible();
    await expect(page.locator('meta[name="robots"]')).toHaveAttribute('content', /noindex/);
    await page.getByRole('link', { name: '청약 캘린더로 가기' }).click();
    await expect(page).toHaveURL(/\/$/);
    await expect(page.locator('meta[name="robots"]')).not.toHaveAttribute('content', /noindex/);
  });
});
