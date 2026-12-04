import { useEffect, useRef } from 'react';
import { useLocation, useNavigationType } from 'react-router-dom';

// 캘린더 목록 화면: 첫 화면과 지역 캘린더(/regions/시·도[/시·군·구]). 지역 목록 화면(/regions)은 다른 화면이라 넣지 않는다.
const isList = (path: string) => path === '/' || path === '/showSubscriptDetail' || /^\/regions\/[^/]+/.test(path);
// 공고 상세는 캘린더 목록 위에 뜨는 창이다(주소만 /announcements/…로 바뀌고 뒤의 목록은 그대로 있다).
const isDetail = (path: string) => path.startsWith('/announcements/');

// 문서를 연 뒤 앱 안에서 다른 화면으로 한 번이라도 이동했는지. 처음 연 칸은 뒤로가기로 돌아와도 key가 'default'라
// 그것만으로는 '새로 들어옴'과 '돌아옴'을 가를 수 없어 함께 본다(FAQ·이번 주 청약의 #이동 판단).
let movedInApp = false;
export const hasMovedInApp = () => movedInApp;
/**
 * 뒤로가기·앞으로가기로 이미 본 칸에 돌아왔는지(처음 연 칸으로 돌아온 경우 포함). 새 창·외부 링크로 처음 연 칸은 거짓.
 * navigationType: 'POP' | 'PUSH' | 'REPLACE', key: location.key
 */
export const isReturnVisit = (navigationType: string, key: string): boolean =>
  navigationType === 'POP' && (key !== 'default' || movedInApp);

/**
 * 경로가 바뀔 때 맨 위로 올릴지(순수 함수, 테스트용으로 내보낸다).
 * - 뒤로가기·앞으로가기(POP)와 #앵커 이동은 브라우저가 복원한 위치를 지킨다.
 * - 목록 → 상세, 상세 → 다른 상세(같은 지역 다른 청약 등)는 목록이 뒤에 그대로 있으므로 위치를 지킨다.
 * - 상세 → 목록: 닫기(교체 이동)는 지키고, 상세 안 링크로 다른 캘린더를 새로 여는 이동(PUSH)은 새 화면이라 맨 위로.
 * - 그 밖의 다른 화면으로 새로 이동하면 맨 위에서 보여 준다.
 * from: 직전 경로, to: 새 경로, type: 'POP' | 'PUSH' | 'REPLACE'
 */
export function shouldScrollTop(from: string, to: string, type: string, hash = ''): boolean {
  if (type === 'POP' || hash || from === to) return false;
  if (isList(from) && isDetail(to)) return false;
  if (isDetail(from) && isDetail(to)) return false;
  if (isDetail(from) && isList(to)) return type === 'PUSH';
  // 지역 캘린더에서 검색 조건을 바꾸면 주소만 첫 화면으로 교체된다(같은 캘린더 화면). 보던 위치를 지킨다.
  if (isList(from) && isList(to) && type === 'REPLACE') return false;
  return true;
}

/**
 * 다른 화면으로 새로 이동하면 맨 위에서 보여준다(규칙은 shouldScrollTop).
 * 같은 화면에서 검색 조건·팝업만 바뀌는 경우(경로가 같음)는 건드리지 않는다. 레이아웃(MainLayout)에서 한 번 부른다.
 * useNavigationType: 이번 이동이 PUSH(새 이동)·REPLACE(교체)·POP(뒤로/앞으로) 중 무엇인지 알려 준다.
 * previous는 useRef라 값이 바뀌어도 다시 렌더하지 않는다. 직전 경로를 기억하는 용도로만 쓴다.
 */
export function useScrollTopOnNavigate(): void {
  const { pathname, hash } = useLocation();
  const type = useNavigationType();
  const previous = useRef(pathname);
  useEffect(() => {
    const from = previous.current;
    previous.current = pathname;
    if (from !== pathname) movedInApp = true;
    if (shouldScrollTop(from, pathname, type, hash)) window.scrollTo(0, 0);
    // 의존성 배열에 pathname만 둔다. 경로가 바뀔 때만 실행하고, 검색어(?)나 팝업 state 변화에는 반응하지 않는다.
  }, [pathname]); // eslint-disable-line react-hooks/exhaustive-deps
}
