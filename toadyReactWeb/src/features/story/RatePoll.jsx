import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Alert, Button, Skeleton } from '@mui/material';
import HowToVoteOutlined from '@mui/icons-material/HowToVoteOutlined';
import CheckRounded from '@mui/icons-material/CheckRounded';
import apiClient from '@/api/client';
import { anonymousVisitorId, trackAction } from '@/features/analytics/trackAction';
import { formatRate, pollView } from './pollRules';
import { useState } from 'react';
import './story.css';

// 익명 투표 식별자는 로그인 토큰과 함께 보내지 않는다(회원 정보와 연결하지 않음). 조회·투표 모두 auth:false.
const visitor = () => {
  try {
    return anonymousVisitorId();
  } catch {
    return null;
  }
};

/** 경쟁률 탭의 예상 투표. 접수 마감 전에는 고르고, 경쟁률이 공개되면 실제 구간과 맞힌 비율을 보여준다. */
// 쓰는 곳: views/main/subscriptRate/SubscriptRate.jsx(APT 공고만). API: GET·POST /api/v1/polls/rate/apt/{주택관리번호}/{공고번호}.
export default function RatePoll({ houseManageNo, pblancNo }) {
  // useState(visitor): 함수를 넘겨 처음 한 번만 방문자 ID를 읽는다.
  const [visitorId] = useState(visitor);
  const [editing, setEditing] = useState(false);
  const key = ['ratePoll', houseManageNo, pblancNo];
  const client = useQueryClient();
  const path = `/api/v1/polls/rate/apt/${encodeURIComponent(houseManageNo)}/${encodeURIComponent(pblancNo)}`;
  const query = useQuery({
    queryKey: key,
    queryFn: () => apiClient.get(path, { visitorId }, { auth: false }),
    enabled: Boolean(houseManageNo && pblancNo),
    staleTime: 60000,
    retry: false,
  });
  // useMutation: 서버 값을 바꾸는 요청(투표). onSuccess에서 응답으로 조회 캐시를 바로 바꿔(setQueryData) 다시 받지 않는다.
  // vote.isPending(요청 중)·vote.isError(실패)를 화면에서 쓴다.
  const vote = useMutation({
    mutationFn: choice => apiClient.post(path, { visitorId, choice }, { auth: false }),
    onSuccess: data => {
      client.setQueryData(key, data);
      setEditing(false);
      trackAction('poll_vote', `apt/${houseManageNo}/${pblancNo}`);
    },
  });
  if (query.isLoading) return <Skeleton variant="rounded" height={120} />;
  const view = pollView(query.data);
  // 투표 저장소가 아직 준비되지 않았거나(배포 전) 공고가 없으면 조용히 숨긴다.
  if (query.isError || !view || !visitorId) return null;
  if (!view.open && view.total === 0) return null;
  const choosing = view.open && (!view.voted || editing);
  // 결과 공개 여부는 실제 구간으로 판단한다(모든 주택형이 1순위 미달이면 경쟁률 숫자 없이 '미달' 구간만 온다).
  const revealed = view.actualChoice !== null;
  const actualText =
    view.actualRate !== null
      ? `가장 인기 있는 주택형의 1순위 경쟁률은 ${formatRate(view.actualRate)}였어요.`
      : '모든 주택형이 1순위에서 미달됐어요.';
  const closes = view.closesOn ? `${Number(view.closesOn.slice(5, 7))}월 ${Number(view.closesOn.slice(8, 10))}일` : '';

  return (
    <section className="rate-poll" aria-labelledby="rate-poll-title">
      <div className="rate-poll-head">
        <HowToVoteOutlined />
        <div>
          <h3 id="rate-poll-title">{revealed ? '경쟁률 예상, 맞히셨나요?' : '경쟁률 맞히기'}</h3>
          <p>{revealed ? actualText : '가장 인기 있는 주택형의 1순위 경쟁률, 몇 대 1일까요?'}</p>
        </div>
        {view.total > 0 && <span className="rate-poll-count">{view.total.toLocaleString('ko-KR')}명 참여</span>}
      </div>
      {/* 고르는 중이면 구간 버튼, 아니면 결과 막대(비율만큼 배경 막대 너비) */}
      {choosing ? (
        <div className="rate-poll-options" role="group" aria-label="예상 경쟁률 구간">
          {view.options.map(option => (
            <button
              type="button"
              key={option.index}
              disabled={vote.isPending}
              className={option.mine ? 'is-mine' : ''}
              aria-pressed={option.mine}
              onClick={() => vote.mutate(option.index)}
            >
              {option.label}
            </button>
          ))}
        </div>
      ) : (
        <ul className="rate-poll-results">
          {view.options.map(option => (
            <li key={option.index} className={`${option.mine ? 'is-mine' : ''} ${option.actual ? 'is-actual' : ''}`}>
              <span className="rate-poll-bar" style={{ width: `${option.percent}%` }} />
              <span className="rate-poll-label">
                {option.label}
                {option.actual && <em>실제</em>}
                {option.mine && (
                  <em className="is-mine">
                    <CheckRounded fontSize="inherit" />내 예상
                  </em>
                )}
              </span>
              <span className="rate-poll-percent">{option.percent}%</span>
            </li>
          ))}
        </ul>
      )}
      {vote.isError && (
        <Alert severity="warning" sx={{ mt: 1 }}>
          {vote.error.message || '투표를 저장하지 못했어요.'}
        </Alert>
      )}
      <div className="rate-poll-foot">
        {revealed ? (
          <span>
            {view.hitPercent !== null ? `참여자 ${view.hitPercent}%가 맞혔어요.` : ''} 청약홈 공개 경쟁률 기준
          </span>
        ) : view.open ? (
          <span>
            {/* 서버는 1순위 결과가 하나라도 공개되면 투표를 닫는다. 접수 마감일은 늦어도 닫히는 날이다. */}
            {closes ? `1순위 결과가 나오기 전까지(늦어도 ${closes})` : '1순위 결과가 나오기 전까지'} 참여할 수 있어요
            {view.voted ? ' · 선택을 바꿀 수 있어요' : ''}. 결과가 나오면 여기서 확인하세요.
          </span>
        ) : (
          <span>투표가 마감됐어요. 1순위 전체 지역 경쟁률이 모이면 실제 결과를 함께 보여드려요.</span>
        )}
        {view.open && view.voted && !editing && (
          <Button size="small" onClick={() => setEditing(true)}>
            다시 고르기
          </Button>
        )}
      </div>
    </section>
  );
}
