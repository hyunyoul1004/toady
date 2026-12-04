import { useEffect, useRef, useState } from 'react';
import { Link, useLocation, useNavigationType, useSearchParams } from 'react-router-dom';
import { isReturnVisit } from '@/hooks/useScrollTopOnNavigate';
import { useQuery } from '@tanstack/react-query';
import { Alert, Button, Skeleton, ToggleButton, ToggleButtonGroup } from '@mui/material';
import ChevronRightRounded from '@mui/icons-material/ChevronRightRounded';
import IosShareRounded from '@mui/icons-material/IosShareRounded';
import { shareLink, weeklyShareText } from '@/utils/share.util';
import { trackAction } from '@/features/analytics/trackAction';
import apiClient from '@/api/client';
import { Main } from '@/views/main/Main';
import { updatePageSeo, resetDefaultSeo } from '@/utils/seo.util';
import { byStatus, dayLabel, periodLabel, TYPE_NAME, weekBreakdown, weekCounts, weeklyStatus } from './exploreRules';
import { appliesToday } from '@/features/announcement/applyDays';
import { useInPageDetail } from './useInPageDetail';
import './explore.css';

const PAGE = 10;
const SHOWN_KEY = 'toady.week.shown';
/** 펼친 개수는 이 탭에서만 기억한다(다른 화면에 갔다가 뒤로 와도 같은 길이로 보여 스크롤 복원이 맞게). */
const readShown = () => {
  try {
    return Math.max(PAGE, Number(sessionStorage.getItem(SHOWN_KEY)) || PAGE);
  } catch {
    return PAGE;
  }
};

/** 공고 한 줄 카드. 누르면 이 화면 위에 상세를 연다. 접수 기간 중이면 오늘 신청일인지(오늘 신청/접수 기간 중)로 나눠 보여 준다. */
function ItemCard({ item, onOpen }) {
  const status = weeklyStatus(item);
  return (
    <li>
      <button type="button" className="explore-card" onClick={() => onOpen(item.id)}>
        <span className="explore-card-top">
          <span className={`explore-status is-${status.key}`}>{status.text}</span>
          <span className="explore-type">{TYPE_NAME[item.type] || item.houseKind || '공고'}</span>
        </span>
        <strong>{item.houseNm}</strong>
        <span className="explore-meta">
          접수 {periodLabel(item.start, item.end)}
          {status.note && <span className="explore-meta-note"> · {status.note}</span>}
        </span>
        {item.address && <span className="explore-address">{item.address}</span>}
        <ChevronRightRounded className="explore-chevron" />
      </button>
    </li>
  );
}

/** 제목·건수가 있는 구역. 건수가 0이면 빈 안내를 보여 준다. */
function Section({ id, title, count, empty, children }) {
  return (
    <section className="explore-section" aria-labelledby={id}>
      <h2 id={id}>
        {title} <span>{count}건</span>
      </h2>
      {count ? children : <p className="explore-empty">{empty}</p>}
    </section>
  );
}

/**
 * 앱 안 '이번 주 청약': 이번 주 접수 · 이번 주 당첨자 발표(APT) · 다음 주 접수 시작.
 * 검색용 서버 페이지(/weekly)와 같은 기준이며, 공고를 누르면 이 화면 위에 상세가 열린다.
 * 데이터: /api/v1/public/weekly-summary(오늘의 요약·나의 청약 빈 화면과 같은 캐시). 라우터: routes/AppRoutes.jsx.
 */
export default function ThisWeekPage() {
  // 상세 열기/닫기는 히스토리와 연결된다(useInPageDetail). 브라우저 뒤로가기로 상세가 닫힌다.
  const detail = useInPageDetail('/this-week', 'weeklyDetail');
  const weekly = useQuery({
    queryKey: ['weeklySummary'],
    queryFn: () => apiClient.get('/api/v1/public/weekly-summary'),
    staleTime: 600000,
    retry: 1,
  });
  const location = useLocation();
  const [searchParams, setSearchParams] = useSearchParams();
  // '오늘 신청'만 보기는 주소(?filter=open)에 둬서 상세·다른 화면에 갔다가 돌아와도 유지한다(오늘의 요약 '오늘 접수'에서 들어오는 주소).
  const filter = searchParams.get('filter') === 'open' ? 'open' : 'all';
  const setFilter = value => {
    const next = new URLSearchParams(searchParams);
    if (value === 'open') next.set('filter', 'open');
    else next.delete('filter');
    // replace로 히스토리를 늘리지 않고, state를 넘겨 지금 칸의 표시(상세 marker 등)를 잃지 않게 한다.
    setSearchParams(next, { replace: true, state: location.state });
  };
  const [shown, setShownState] = useState(readShown);
  // 함수형 업데이트(update(previous))도 받게 감싸고, 바뀐 값을 sessionStorage에도 같이 쓴다.
  const setShown = update =>
    setShownState(previous => {
      const value = typeof update === 'function' ? update(previous) : update;
      try {
        sessionStorage.setItem(SHOWN_KEY, String(value));
      } catch {
        /* 저장소가 막혀도 이번 화면에서는 동작한다 */
      }
      return value;
    });
  useEffect(() => {
    if (detail.detailId) return undefined;
    updatePageSeo({
      title: '이번 주 청약 일정 · 접수·당첨자 발표·다음 주 시작 · TOADY',
      description: '이번 주 접수하는 청약 공고와 당첨자 발표, 다음 주에 접수를 시작하는 공고를 한 번에 확인하세요.',
      path: '/weekly',
    });
    return () => resetDefaultSeo();
  }, [detail.detailId]);

  // 숫자를 누르면 해당 목록으로 내려간다(주소에 #을 남기지 않아 뒤로가기가 꼬이지 않게).
  const jump = id => document.getElementById(id)?.scrollIntoView({ behavior: 'smooth', block: 'start' });
  const data = weekly.data;
  const current = byStatus(data?.current || []);
  // '오늘 신청'은 오늘의 요약 '오늘 접수' 숫자와 같은 판정(appliesToday)이다.
  const filtered = filter === 'open' ? current.filter(appliesToday) : current;
  const winners = data?.winners || [];
  const nextWeek = data?.nextWeek || [];
  const openCount = current.filter(appliesToday).length;
  // 큰 숫자·공유 문구는 서버가 센 접수 중·예정 건수(/weekly HTML과 같은 숫자). 이번 주 마감 공고까지 센 전체 일정 수는 아래 줄에 나눠 보여 준다.
  const counts = weekCounts(data);
  // 이번 주 모음 공유: 검색·미리보기용 서버 페이지(/weekly) 주소를 보낸다(카톡 미리보기에 요약이 보인다).
  const [shareNote, setShareNote] = useState('');
  const share = async () => {
    const result = await shareLink({
      title: '이번 주 청약 · TOADY',
      text: weeklyShareText({ current: counts.active, winners: winners.length, nextWeek: nextWeek.length }),
      url: 'https://www.toady.co.kr/weekly',
    });
    if (result === 'shared' || result === 'copied') trackAction('share', 'tool/weekly');
    setShareNote(
      result === 'copied'
        ? '공유 문구와 링크를 복사했어요.'
        : result === 'failed'
          ? '공유하지 못했어요. 주소창의 링크를 복사해 주세요.'
          : ''
    );
  };
  // 오늘의 요약 숫자에서 들어오면(#week-winners) 자료를 받은 뒤 그 목록으로 내려간다.
  // 처음 들어올 때 한 번만 내려간다(상세를 닫고 돌아올 때 보던 위치에서 다시 점프하지 않게).
  // useRef라 값이 바뀌어도 다시 그리지 않고, 화면이 살아 있는 동안 값이 유지된다.
  // 뒤로가기·앞으로가기(POP)로 돌아오면 브라우저가 복원한 읽던 위치를 지킨다(다른 메뉴를 다녀와 다시 그려져도 #목록으로 점프하지 않게).
  // 처음 불러온 칸(알림·외부 링크로 새 창)도 POP이라 isReturnVisit로 가른다. 그때는 #목록으로 내려간다.
  const navigationType = useNavigationType();
  const jumped = useRef(isReturnVisit(navigationType, location.key));
  useEffect(() => {
    if (!data || !location.hash || jumped.current) return;
    jumped.current = true;
    // 목록이 그려진 다음 프레임에 스크롤한다(requestAnimationFrame).
    requestAnimationFrame(() => document.getElementById(location.hash.slice(1))?.scrollIntoView({ block: 'start' }));
  }, [Boolean(data), location.hash]); // eslint-disable-line react-hooks/exhaustive-deps

  return (
    <div className="explore-page">
      <header className="explore-hero">
        <span className="explore-eyebrow">
          {data ? `${dayLabel(data.monday)} ~ ${dayLabel(data.sunday)}` : '이번 주'}
        </span>
        <h1>이번 주 청약</h1>
        <p>
          이번 주 접수 일정(이번 주 마감 포함)과 당첨자 발표, 다음 주에 시작하는 공고를 모았어요. 매일 새 공고가
          반영돼요.
        </p>
        <div className="explore-stats">
          <button type="button" onClick={() => jump('week-current')}>
            <strong>{data ? counts.active : '–'}</strong>
            <span>접수 중·예정</span>
          </button>
          <button type="button" onClick={() => jump('week-winners')}>
            <strong>{data ? winners.length : '–'}</strong>
            <span>당첨자 발표</span>
          </button>
          <button type="button" onClick={() => jump('week-next')}>
            <strong>{data ? nextWeek.length : '–'}</strong>
            <span>다음 주 시작</span>
          </button>
        </div>
        {data && <p className="explore-breakdown">{weekBreakdown(counts)}</p>}
        {data && (
          <div className="explore-share">
            <Button size="small" variant="outlined" startIcon={<IosShareRounded />} onClick={share}>
              이번 주 청약 공유하기
            </Button>
            {shareNote && <span role="status">{shareNote}</span>}
          </div>
        )}
      </header>

      {weekly.isLoading ? (
        <div className="explore-loading">
          <Skeleton variant="rounded" height={120} />
          <Skeleton variant="rounded" height={120} />
        </div>
      ) : weekly.isError ? (
        <Alert
          severity="warning"
          action={
            <Button color="inherit" size="small" onClick={() => weekly.refetch()}>
              다시 시도
            </Button>
          }
        >
          이번 주 청약을 불러오지 못했어요.
        </Alert>
      ) : (
        <>
          <Section
            id="week-current"
            title="이번 주 접수 일정"
            count={current.length}
            empty="이번 주에 접수하는 공고가 없어요."
          >
            {/* 오늘 신청 공고가 일부만 있을 때(또는 이미 오늘 신청만 보는 중일 때) 전체/오늘 신청 필터를 보여 준다. */}
            {(filter === 'open' || (openCount > 0 && openCount < current.length)) && (
              <ToggleButtonGroup
                size="small"
                exclusive
                value={filter}
                onChange={(_, value) => {
                  if (value) {
                    setFilter(value);
                    setShown(PAGE);
                  }
                }}
                className="explore-filter"
                aria-label="이번 주 접수 보기"
              >
                <ToggleButton value="all">전체 {current.length}</ToggleButton>
                <ToggleButton value="open">오늘 신청 {openCount}</ToggleButton>
              </ToggleButtonGroup>
            )}
            {filtered.length ? (
              <ul className="explore-list">
                {filtered.slice(0, shown).map(item => (
                  <ItemCard key={item.id} item={item} onOpen={detail.open} />
                ))}
              </ul>
            ) : (
              <p className="explore-empty">
                오늘 신청할 수 있는 공고가 없어요. '전체'에서 이번 주 접수 기간 중·예정·마감 공고를 볼 수 있어요.
              </p>
            )}
            {filtered.length > shown && (
              <Button
                fullWidth
                variant="outlined"
                className="explore-more"
                onClick={() => setShown(value => value + PAGE)}
              >
                더 보기 ({filtered.length - shown}건)
              </Button>
            )}
          </Section>

          {/* 당첨자 발표는 경쟁률 탭(rate)으로 바로 연다. */}
          <Section
            id="week-winners"
            title="이번 주 당첨자 발표"
            count={winners.length}
            empty="이번 주 당첨자 발표 아파트 공고가 없어요."
          >
            <ul className="explore-list is-compact">
              {winners.map(winner => (
                <li key={winner.id}>
                  <button type="button" className="explore-card" onClick={() => detail.open(winner.id, 'rate')}>
                    <span className="explore-card-top">
                      <span className="explore-status is-winner">{dayLabel(winner.date)} 발표</span>
                    </span>
                    <strong>{winner.houseNm}</strong>
                    {winner.address && <span className="explore-address">{winner.address}</span>}
                    <span className="explore-meta is-link">경쟁률·당첨가점 보기</span>
                    <ChevronRightRounded className="explore-chevron" />
                  </button>
                </li>
              ))}
            </ul>
          </Section>

          <Section
            id="week-next"
            title={
              data
                ? `다음 주 접수 시작 · ${dayLabel(data.nextMonday)} ~ ${dayLabel(data.nextSunday)}`
                : '다음 주 접수 시작'
            }
            count={nextWeek.length}
            empty="다음 주에 접수를 시작하는 공고가 아직 없어요."
          >
            <ul className="explore-list">
              {nextWeek.map(item => (
                <ItemCard key={item.id} item={item} onOpen={detail.open} />
              ))}
            </ul>
          </Section>

          <div className="explore-actions">
            <Button
              variant="contained"
              disableElevation
              component={Link}
              to={`/?focus=all&month=${(data?.today || '').slice(0, 7)}`}
              state={{ browseView: 'calendar' }}
            >
              청약 캘린더에서 보기
            </Button>
            <Button variant="outlined" component={Link} to="/regions">
              지역별 청약
            </Button>
          </div>
          <p className="explore-note">
            출처: 청약홈 공개 데이터. 당첨자 발표는 아파트(APT) 공고 기준이며, 일정은 공식 모집공고를 함께 확인해
            주세요.
          </p>
        </>
      )}
      {detail.detailId && <Main detailOnly onDetailClose={detail.close} />}
    </div>
  );
}
