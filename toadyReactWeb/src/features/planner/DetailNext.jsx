/**
 * 공고 상세의 '다음 행동' 화면 조각. 계산은 detailNextRules.ts(순수 함수)에 있다.
 * - DetailHighlights: 핵심 요약 아래 한두 줄. 결과가 공개된 공고는 1순위 최고 경쟁률·당첨가점(관심 공고 카드와 같은 resultFacts),
 *   다가오는 일정이 있으면 '다음 일정'과 '일정 알림 받기'(누르면 Main이 상단 저장·알림 영역을 열어 이어 준다).
 * - NearbyAnnouncements: 상세 끝의 '같은 지역 다른 공고'(공개 페이지와 같은 목록). 누르면 지금 상세 위에 한 칸 쌓아 연다.
 * API: POST /api/v1/planner/results(공개 결과), GET /api/v1/public/nearby-announcements/{id}(같은 지역 공고). 둘 다 로그인 없이 읽는다.
 */
import { useEffect, useRef } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Link, useLocation, useNavigate } from 'react-router-dom';
import { Button, Chip, Skeleton } from '@mui/material';
import NotificationsActiveOutlined from '@mui/icons-material/NotificationsActiveOutlined';
import NotificationsNoneRounded from '@mui/icons-material/NotificationsNoneRounded';
import EmojiEventsOutlined from '@mui/icons-material/EmojiEventsOutlined';
import EventOutlined from '@mui/icons-material/EventOutlined';
import ChevronRightRounded from '@mui/icons-material/ChevronRightRounded';
import apiClient from '@/api/client';
import { trackAction } from '@/features/analytics/trackAction';
import { usePushStore } from '@/features/push/pushStore';
import { useMyScore } from '@/features/score/myScore';
import { stackedDetailTarget } from '@/utils/overlay.util';
import { resultFacts } from './stageRules';
import { usePlanner } from './usePlanner';
import {
  alertActive,
  alertUseful,
  nearbyLine,
  nextDetailEvent,
  nextEventText,
  resultLookupNeeded,
} from './detailNextRules';

/** 공고 하나의 공개 결과. 나의 청약과 같은 API를 한 건으로 부른다. */
function useDetailResult(id, startDate, today) {
  const enabled = resultLookupNeeded(id, startDate, today);
  const query = useQuery({
    queryKey: ['detailResult', id],
    enabled,
    staleTime: 600000,
    retry: 1,
    queryFn: () => apiClient.post('/api/v1/planner/results', { ids: [id] }, { auth: false }),
  });
  return enabled && Array.isArray(query.data) ? query.data.find(result => result.id === id) || null : null;
}

/**
 * 결과·다음 일정 한 줄씩. summary: summaryOf(detail). onShowRate: 경쟁률 탭으로, onRequestAlert: 상단 저장·알림 영역을 열어 알림을 켜게 한다.
 * alertsOff(운영자가 숨긴 공고: 메일·푸시를 보내지 않음)이거나 내일 이후 일정이 없으면 알림 버튼도 '알림 받는 중'도 그리지 않는다
 * (오지 않을 알림을 약속하지 않는다).
 */
export function DetailHighlights({ summary, today, onShowRate, onRequestAlert, alertsOff = false }) {
  const planner = usePlanner();
  const push = usePushStore();
  const myScore = useMyScore();
  const result = useDetailResult(summary.id, summary.startDate, today);
  // 버튼을 눌러 '알림 받는 중'으로 바뀌면 버튼이 사라져 포커스가 빠지므로 칩으로 옮긴다(키보드·화면 낭독기 사용자).
  const chipRef = useRef(null),
    pressed = useRef(false);
  const facts = resultFacts(result, myScore.score);
  const next = nextDetailEvent(summary.events, today);
  const item = planner.items.find(x => x.id === summary.id);
  const active = alertActive({
    saved: Boolean(item),
    item,
    push,
    loggedIn: planner.loggedIn,
    remindersEnabled: planner.remindersEnabled,
  });
  const alerts = !alertsOff && Boolean(next) && alertUseful(summary.events, today);
  // 포커스를 옮겨도 화면은 움직이지 않는다(스크롤되면 머리글이 접혀 방금 연 알림 안내가 가려진다).
  useEffect(() => {
    if (active && pressed.current) {
      pressed.current = false;
      chipRef.current?.focus({ preventScroll: true });
    }
  }, [active]);
  // 훅은 모두 위에서 부른다. 결과가 늦게 와서 그릴 내용이 생겨도 훅 순서가 바뀌지 않게, 빈 화면은 훅 뒤에서 돌려준다.
  if (!facts.length && !next) return null;
  return (
    <div className="detail-highlights">
      {facts.length > 0 && (
        <div className="detail-highlight is-result">
          <span className="detail-highlight-label">
            <EmojiEventsOutlined />
            청약 결과
          </span>
          <strong>{facts.join(' · ')}</strong>
          {onShowRate && (
            <Button size="small" endIcon={<ChevronRightRounded />} onClick={onShowRate}>
              주택형별 결과
            </Button>
          )}
        </div>
      )}
      {next && (
        <div className="detail-highlight is-next">
          <span className="detail-highlight-label">
            <EventOutlined />
            다음 일정
          </span>
          <strong>{nextEventText(next)}</strong>
          {alerts &&
            (active ? (
              <Chip
                ref={chipRef}
                tabIndex={-1}
                size="small"
                icon={<NotificationsNoneRounded />}
                label="알림 받는 중"
                variant="outlined"
                color="primary"
              />
            ) : (
              onRequestAlert && (
                <Button
                  size="small"
                  variant="contained"
                  disableElevation
                  startIcon={<NotificationsActiveOutlined />}
                  disabled={planner.isLoading || planner.remindersLoading || Boolean(planner.error)}
                  onClick={() => {
                    pressed.current = true;
                    onRequestAlert();
                  }}
                >
                  일정 알림 받기
                </Button>
              )
            ))}
        </div>
      )}
    </div>
  );
}

const NEARBY_SHOWN = 5;
/** 상세 끝의 같은 지역 다른 공고. 지역을 모르거나 다른 공고가 없으면 아무것도 그리지 않는다. */
export function NearbyAnnouncements({ id, today }) {
  const navigate = useNavigate(),
    location = useLocation();
  const query = useQuery({
    queryKey: ['nearbyAnnouncements', id],
    enabled: Boolean(id),
    staleTime: 600000,
    retry: 1,
    queryFn: () => apiClient.get(`/api/v1/public/nearby-announcements/${id}`, {}, { auth: false }),
  });
  if (query.isLoading)
    return (
      <section className="detail-nearby" aria-busy="true">
        <Skeleton variant="text" width={180} />
        <Skeleton variant="rounded" height={56} />
        <Skeleton variant="rounded" height={56} />
      </section>
    );
  const data = query.data,
    items = Array.isArray(data?.items) ? data.items : [];
  if (query.isError || !items.length) return null;
  const open = target => {
    trackAction('related_open', target);
    const { to, state } = stackedDetailTarget(location, target, 'detail');
    navigate(to, { state });
  };
  return (
    <section className="detail-nearby" aria-label="같은 지역 다른 공고">
      <header>
        <h3>같은 {data.scope === 'sido' ? '시·도' : '시·군·구'} 다른 청약</h3>
        {data.regionLabel && <span>{data.regionLabel}</span>}
      </header>
      <ul>
        {items.slice(0, NEARBY_SHOWN).map(item => {
          const line = nearbyLine(item, today);
          return (
            <li key={item.id}>
              <button type="button" onClick={() => open(item.id)}>
                <span className={`detail-nearby-status is-${String(item.status).toLowerCase()}`}>{line.status}</span>
                <span className="detail-nearby-body">
                  <strong>{item.houseNm}</strong>
                  <small>{[line.kind, line.period].filter(Boolean).join(' · ')}</small>
                </span>
                <ChevronRightRounded aria-hidden="true" />
              </button>
            </li>
          );
        })}
      </ul>
      {data.regionPath && (
        <Button component={Link} to={data.regionPath} size="small" endIcon={<ChevronRightRounded />}>
          {data.regionLabel} 청약 전체 보기
        </Button>
      )}
    </section>
  );
}
