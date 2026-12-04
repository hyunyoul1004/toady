/**
 * 브라우저 흐름 테스트(E2E) 설정. 빌드한 화면을 vite preview로 띄우고 Chromium으로 PC·모바일 크기에서 돌린다.
 * API는 실제 서버 대신 e2e/fixtures/api.json에 기록해 둔 응답으로 돌려준다(e2e/support/api.js). 그래서 CI에도 DB·서버가 필요 없고,
 * 날짜도 기록한 시각으로 고정해 매번 같은 화면에서 확인한다.
 * 실행: npm run e2e  · 응답 새로 기록: npm run e2e:record (운영 공개 API를 읽기만 한다)
 */
import { defineConfig, devices } from '@playwright/test';

const PORT = 4173;

export default defineConfig({
  testDir: './e2e',
  // 같은 화면을 여러 테스트가 동시에 열어도 서로 영향이 없다(응답은 기록본, 저장소는 테스트마다 새 브라우저 문맥).
  fullyParallel: true,
  forbidOnly: Boolean(process.env.CI),
  retries: process.env.CI ? 1 : 0,
  // 기록할 때는 운영 서버에 요청이 몰리지 않게 하나씩 돈다.
  workers: process.env.E2E_RECORD ? 1 : undefined,
  // 기록 중 하나라도 실패하면(운영 오류·요청 제한) 바로 멈춘다. 운영에 요청을 더 보내지 않는다.
  maxFailures: process.env.E2E_RECORD ? 1 : undefined,
  // 기록 중에는 운영 응답을 기다리고 요청 사이를 띄우므로 화면이 늦게 그려진다. 기다리는 시간을 늘린다.
  timeout: process.env.E2E_RECORD ? 120_000 : 30_000,
  expect: { timeout: process.env.E2E_RECORD ? 20_000 : 5_000 },
  reporter: process.env.CI ? [['list'], ['html', { open: 'never' }]] : 'list',
  use: {
    baseURL: `http://localhost:${PORT}`,
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
    locale: 'ko-KR',
    timezoneId: 'Asia/Seoul',
    // 서비스 워커가 가로챈 요청은 Playwright의 응답 바꾸기(page.route)를 거치지 않으므로 테스트에서는 등록하지 않는다.
    serviceWorkers: 'block',
  },
  projects: [
    { name: 'pc', use: { ...devices['Desktop Chrome'], viewport: { width: 1440, height: 900 } } },
    // 모바일: 375px 폭과 터치 기기(모바일 레이아웃·하단 탭). Chromium으로 돌린다.
    { name: 'mobile', use: { ...devices['Pixel 7'], viewport: { width: 375, height: 812 } } },
  ],
  webServer: {
    // CI는 바로 앞 단계(Build frontend)에서 이미 빌드했으므로 미리보기만 띄운다. 로컬은 늘 최신 소스로 다시 빌드한다.
    command: `${process.env.CI ? '' : 'npm run build && '}npx vite preview --port ${PORT} --strictPort`,
    url: `http://localhost:${PORT}`,
    reuseExistingServer: !process.env.CI,
    timeout: 180_000,
  },
});
