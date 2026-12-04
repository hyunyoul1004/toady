/**
 * @file SubscriptRate.jsx
 * @description 공고 상세의 '경쟁률' 탭. 청약 경쟁률, 당첨 가점, 특별공급 신청현황을 표(PC)나 카드(휴대폰)로 보여 준다.
 *
 * - 사용처: views/main/Main.jsx 상세 영역에서 lazy로 불러온다(index.js의 default export).
 * - 데이터: useAnnouncements.js의 React Query 훅 3개(경쟁률·APT 가점·APT 특별공급). 서버(toadyWebApi)가 청약홈 수집 자료를 내려준다.
 * - 공고 유형(getCompetitionType)이 APT면 순위·지역까지 나눈 청약홈 형식 표를, 그 밖의 유형은 rateFormat.normalizeRateRows로 맞춘 단순 표를 그린다.
 * - 값 해석(미달 표기·미공개 등)은 rateFormat.ts, 모바일 카드는 MobileCompetitionCards.jsx에 있다.
 */
import ImageExportButton from '@/features/announcement/export/ImageExportButton';
import { competitionImageSections } from '@/features/announcement/export/exportData';
import useMediaQuery from '@mui/material/useMediaQuery';
import ScoreCompareCard from '@/features/score/ScoreCompareCard';
import RatePoll from '@/features/story/RatePoll';
import {
  MobileCompetitionCards,
  MobileRateRowCards,
  MobileSpecialSupplyCards,
  RateSummary,
  RateValue,
  scoreText,
} from './MobileCompetitionCards';
import {
  formatCount,
  formatUnit,
  normalizeRateRows,
  emptyScoreText,
  rankLabel,
  resultDisplayText,
  resultLabel,
  secondRankPending,
  secondRankPossible,
  secondRankWindow,
  specialApplicants,
  summarizeRates,
  countAptUnits,
} from './rateFormat';
import { koreaToday } from '@/features/planner/plannerUtils';
import { getCompetitionType } from '@/features/announcement/api/announcementApi';
import Button from '@mui/material/Button';
import React, { useEffect, useMemo, useRef, useState } from 'react';
import Box from '@mui/material/Box';
import Paper from '@mui/material/Paper';
import Typography from '@mui/material/Typography';
import Table from '@mui/material/Table';
import TableBody from '@mui/material/TableBody';
import TableCell from '@mui/material/TableCell';
import TableContainer from '@mui/material/TableContainer';
import TableHead from '@mui/material/TableHead';
import TableRow from '@mui/material/TableRow';
import Accordion from '@mui/material/Accordion';
import AccordionSummary from '@mui/material/AccordionSummary';
import AccordionDetails from '@mui/material/AccordionDetails';
import ExpandMoreIcon from '@mui/icons-material/ExpandMore';
import CircularProgress from '@mui/material/CircularProgress';
import Alert from '@mui/material/Alert';
import Chip from '@mui/material/Chip';

import {
  useCompetitionRatesQuery,
  useAptScoresQuery,
  useAptSpecialSupplyStatusQuery,
} from '@/features/announcement/hooks/useAnnouncements';

/**
 * 표가 실제로 화면보다 넓을 때만 좌우 스크롤 안내를 보여 준다.
 * 넓은 화면에서 표가 다 보이면 안내·스크롤 포커스를 두지 않는다.
 */
function ScrollTable({ label, sx, children }) {
  // ref로 실제 DOM(표를 감싼 상자)을 잡아 너비를 잰다. 측정 결과만 state로 두어 안내 문구를 다시 그린다.
  const ref = useRef(null);
  const [overflow, setOverflow] = useState(false);
  // 빈 의존성 배열: 처음 그려질 때 한 번 감시를 시작하고, 사라질 때 return한 함수(cleanup)로 감시를 끝낸다.
  // ResizeObserver는 창 크기뿐 아니라 표 내용이 바뀌어 폭이 달라질 때도 알려 준다. 없는 옛 브라우저는 resize 이벤트로 대신한다.
  useEffect(() => {
    const el = ref.current;
    if (!el) return undefined;
    const check = () => setOverflow(el.scrollWidth > el.clientWidth + 1);
    check();
    if (typeof ResizeObserver === 'undefined') {
      window.addEventListener('resize', check);
      return () => window.removeEventListener('resize', check);
    }
    const observer = new ResizeObserver(check);
    observer.observe(el);
    if (el.firstElementChild) observer.observe(el.firstElementChild);
    return () => observer.disconnect();
  }, []);
  return (
    <>
      {overflow && (
        <span className="competition-scroll-hint">표를 좌우로 스크롤하면 전체 항목을 확인할 수 있어요.</span>
      )}
      <TableContainer
        ref={ref}
        tabIndex={overflow ? 0 : undefined}
        role="region"
        aria-label={overflow ? `${label} · 좌우로 스크롤` : label}
        component={Paper}
        variant="outlined"
        sx={{ borderRadius: 1.5, border: '1px solid #cbd5e1', maxWidth: '100%', overflowX: 'auto', ...sx }}
      >
        {children}
      </TableContainer>
    </>
  );
}

/**
 * 청약홈 그리드 공통 셀 스타일
 */
const gridCellStyle = {
  borderRight: '1px solid #e2e8f0',
  borderBottom: '1px solid #e2e8f0',
  fontSize: '0.82rem',
  color: '#1e293b',
  py: 1,
  px: 1.2,
};

/** 머리글 칸 스타일. 공통 셀 스타일 위에 배경·굵기만 덮어쓴다. */
const headerCellStyle = {
  ...gridCellStyle,
  bgcolor: '#f8fafc',
  fontWeight: 800,
  color: '#0f172a',
  textAlign: 'center',
  whiteSpace: 'nowrap',
};

/**
 * 경쟁률 탭 본체.
 * @param subscriptDetail 공고 상세 데이터(houseManageNo·pblancNo와 공고 유형 판단에 쓰는 값)
 */
export function SubscriptRate({ subscriptDetail }) {
  // MUI useMediaQuery: 화면 폭이 조건에 맞으면 true. 창 크기가 바뀌면 다시 그려진다.
  const isSmallScreen = useMediaQuery('(max-width:599px)');
  const type = getCompetitionType(subscriptDetail);
  const houseManageNo = subscriptDetail?.houseManageNo;
  const pblancNo = subscriptDetail?.pblancNo || houseManageNo;
  // 세 쿼리가 공통으로 쓰는 공고 식별 문자열. queryKey에 들어가서 공고마다 캐시가 따로 잡힌다.
  const idKey = `${type}/${houseManageNo}/${pblancNo}`;

  const isApt = type === 'apt';

  // 1. 청약 경쟁률 쿼리
  // 두 번째 인자는 React Query의 enabled. false면 요청을 보내지 않는다(공고 번호가 없거나 APT가 아닐 때).
  const {
    data: compRes,
    isLoading: isCompLoading,
    isError: isCompError,
    refetch: refetchCompetition,
  } = useCompetitionRatesQuery(idKey, Boolean(houseManageNo));

  // 2. APT 당첨 가점 쿼리 (APT인 경우만)
  const {
    data: scoresRes,
    isLoading: isScoresLoading,
    isError: isScoresError,
    refetch: refetchScores,
  } = useAptScoresQuery(idKey, Boolean(houseManageNo && isApt));

  // 3. APT 특별공급 신청현황 쿼리 (APT인 경우만)
  const {
    data: specialRes,
    isLoading: isSpecialLoading,
    isError: isSpecialError,
    refetch: refetchSpecial,
  } = useAptSpecialSupplyStatusQuery(idKey, Boolean(houseManageNo && isApt));

  // `|| []`는 렌더마다 새 배열을 만들어서, 아래 useMemo들이 매번 다시 계산되지 않도록 useMemo로 한 번 감싼다.
  const competitionList = useMemo(() => compRes?.data || [], [compRes]);
  const scoresList = useMemo(() => scoresRes?.data || [], [scoresRes]);
  const specialList = useMemo(() => specialRes?.data || [], [specialRes]);
  // 요약 띠·APT 외 표는 공고 유형과 무관한 공통 계산(rateFormat.ts)을 쓴다.
  const rateSummary = useMemo(() => summarizeRates(type, competitionList), [type, competitionList]);
  const nonAptTable = useMemo(
    () => (isApt ? null : normalizeRateRows(type, competitionList)),
    [isApt, type, competitionList]
  );
  // 이미지 저장용 표. 렌더마다 다시 만들지 않게 자료가 바뀔 때만 계산한다.
  const imageSections = useMemo(
    () => competitionImageSections(type, competitionList, scoresList, specialList),
    [type, competitionList, scoresList, specialList]
  );
  // 2순위 결과 지연 안내(APT). 청약홈 공공데이터가 2순위 결과를 하루쯤 늦게 준다.
  const today = koreaToday();
  const showSecondRankDelay = useMemo(
    () => isApt && secondRankPending(subscriptDetail, competitionList, today),
    [isApt, subscriptDetail, competitionList, today]
  );
  // 2순위 접수일이 지났는데 자료가 아직 없을 수 있는 기간이면 결과 칸에 '접수 종료'를 단정하지 않는다(rateFormat.resultLabel).
  const secondRankOpenWindow = isApt && secondRankWindow(subscriptDetail, today);

  /**
   * APT 경쟁률 및 당첨가점 통합 데이터 매핑
   * 평평한 경쟁률 행을 주택형 → 순위 순으로 묶고, 표에서 rowSpan(세로 병합)을 계산할 수 있게 펼친 행(flatRows)을 만든다.
   * 가점은 같은 주택형의 가점 행을 경쟁률 행 순서대로 한 줄씩 옆에 붙인다(지역 단위로 맞추지는 않는다).
   */
  const groupedAptData = useMemo(() => {
    if (!competitionList || competitionList.length === 0) return [];

    const groups = [];
    const houseMap = new Map();

    competitionList.forEach(item => {
      const houseKey = item.houseTy || item.modelNo || '기타';
      if (!houseMap.has(houseKey)) {
        const newGroup = {
          houseTy: item.houseTy,
          modelNo: item.modelNo,
          suplyHshldco: item.suplyHshldco,
          subscrptResultNm: item.subscrptResultNm,
          itemsByRank: {},
          ranks: [],
        };
        houseMap.set(houseKey, newGroup);
        groups.push(newGroup);
      }
      const g = houseMap.get(houseKey);
      const rank = rankLabel(item.subscrptRankCode);

      if (!g.itemsByRank[rank]) {
        g.itemsByRank[rank] = [];
        g.ranks.push(rank);
      }
      g.itemsByRank[rank].push(item);
    });

    return groups.map(g => {
      // 1) 1순위와 2순위 전개
      const flatRows = [];
      g.ranks.forEach(rank => {
        const items = g.itemsByRank[rank];
        items.forEach((item, itemIdx) => {
          flatRows.push({
            item,
            rank,
            isFirstOfRank: itemIdx === 0,
            rankRowCount: items.length,
          });
        });
      });

      // 2) 매칭되는 당첨 가점 목록
      const matchedScores = scoresList.filter(s => s.houseTy === g.houseTy || (s.modelNo && s.modelNo === g.modelNo));

      // 3) 청약 결과 문구 산출
      // 주택형 단위로 1순위 전체 접수 건수와 공급 세대수를 비교하고, 2순위 접수가 있으면 그쪽을 따른다(rateFormat.resultLabel).
      // 화면 표와 모바일 카드가 이 resultText를 함께 쓴다.
      const resultText =
        g.subscrptResultNm ||
        resultLabel(g.itemsByRank, g.suplyHshldco, {
          secondRankOpen:
            secondRankOpenWindow &&
            !g.itemsByRank['2순위'] &&
            secondRankPossible(g.itemsByRank['1순위'], g.suplyHshldco),
        });

      return {
        ...g,
        flatRows,
        totalRows: flatRows.length,
        scores: matchedScores,
        resultText,
      };
    });
  }, [competitionList, scoresList, secondRankOpenWindow]);

  // APT 청약홈 표준 테이블 렌더링
  // 로딩 → 오류 → 빈 자료 → (휴대폰이면 카드) → 표 순으로 먼저 걸리는 쪽을 돌려준다.
  const renderAptIntegratedTable = () => {
    if (isCompLoading || isScoresLoading) {
      return (
        <Box sx={{ display: 'flex', justifyContent: 'center', p: 4 }}>
          <CircularProgress size={30} />
        </Box>
      );
    }

    if (isCompError || isScoresError) {
      return (
        <Alert
          severity="error"
          action={
            <Button
              color="inherit"
              onClick={() => {
                refetchCompetition();
                refetchScores();
              }}
            >
              다시 시도
            </Button>
          }
        >
          경쟁률·당첨가점 정보를 불러오지 못했어요.
        </Alert>
      );
    }

    if (!groupedAptData || groupedAptData.length === 0) {
      return (
        <Alert severity="info" sx={{ borderRadius: 1.5, fontSize: '0.82rem' }}>
          아직 공개된 경쟁률이 없어요. 접수가 끝나면 청약홈 발표에 맞춰 반영돼요.
        </Alert>
      );
    }

    if (isSmallScreen)
      return <MobileCompetitionCards groups={groupedAptData} emptyScore={emptyScoreText(subscriptDetail, today)} />;

    return (
      <ScrollTable label="주택형별 경쟁률·당첨가점 표">
        <Table size="small" sx={{ minWidth: 860, borderCollapse: 'collapse' }}>
          <TableHead>
            {/* 1단 헤더 */}
            <TableRow>
              <TableCell rowSpan={2} align="center" sx={headerCellStyle}>
                주택형
              </TableCell>
              <TableCell rowSpan={2} align="center" sx={headerCellStyle}>
                일반공급
                <br />
                세대수
              </TableCell>
              <TableCell colSpan={2} rowSpan={2} align="center" sx={headerCellStyle}>
                순위
              </TableCell>
              <TableCell rowSpan={2} align="center" sx={headerCellStyle}>
                접수
                <br />
                건수
              </TableCell>
              <TableCell rowSpan={2} align="center" sx={headerCellStyle}>
                순위내 경쟁률
                <br />
                (미달 세대수)
              </TableCell>
              <TableCell rowSpan={2} align="center" sx={headerCellStyle}>
                청약결과
              </TableCell>
              <TableCell colSpan={4} align="center" sx={{ ...headerCellStyle, borderRight: 0 }}>
                당첨가점
              </TableCell>
            </TableRow>
            {/* 2단 헤더 (당첨가점 하위) */}
            <TableRow>
              <TableCell align="center" sx={{ ...headerCellStyle, fontSize: '0.78rem' }}>
                지역
              </TableCell>
              <TableCell align="center" sx={{ ...headerCellStyle, fontSize: '0.78rem' }}>
                최저
              </TableCell>
              <TableCell align="center" sx={{ ...headerCellStyle, fontSize: '0.78rem' }}>
                최고
              </TableCell>
              <TableCell align="center" sx={{ ...headerCellStyle, fontSize: '0.78rem', borderRight: 0 }}>
                평균
              </TableCell>
            </TableRow>
          </TableHead>

          <TableBody>
            {groupedAptData.map((group, gIdx) => {
              const { flatRows, totalRows, scores, resultText } = group;
              const hasScores = scores && scores.length > 0;

              return flatRows.map((rowInfo, rIdx) => {
                const { item, rank, isFirstOfRank, rankRowCount } = rowInfo;
                const scoreItem = hasScores ? scores[rIdx] : null;

                return (
                  <TableRow key={`${gIdx}-${rIdx}`} hover sx={{ '&:hover': { bgcolor: '#f8fafc' } }}>
                    {/* 1. 주택형 (그룹 첫 행에 rowSpan) */}
                    {rIdx === 0 && (
                      <TableCell
                        rowSpan={totalRows}
                        align="center"
                        sx={{ ...gridCellStyle, fontWeight: 800, bgcolor: '#ffffff' }}
                      >
                        {formatUnit(group.houseTy, group.modelNo)}
                      </TableCell>
                    )}

                    {/* 2. 공급세대수 (그룹 첫 행에 rowSpan) */}
                    {rIdx === 0 && (
                      <TableCell
                        rowSpan={totalRows}
                        align="center"
                        sx={{ ...gridCellStyle, fontWeight: 700, bgcolor: '#ffffff' }}
                      >
                        {formatCount(group.suplyHshldco)}
                      </TableCell>
                    )}

                    {/* 3. 순위 (1순위/2순위 첫 행에 rowSpan) */}
                    {isFirstOfRank && (
                      <TableCell
                        rowSpan={rankRowCount}
                        align="center"
                        sx={{
                          ...gridCellStyle,
                          fontWeight: 700,
                          bgcolor: rank === '1순위' ? '#ffffff' : '#fafafa',
                          color: rank === '1순위' ? '#0f172a' : '#64748b',
                        }}
                      >
                        {rank}
                      </TableCell>
                    )}

                    {/* 4. 지역 (해당지역, 기타경기, 기타지역 등) */}
                    <TableCell align="center" sx={gridCellStyle}>
                      {item.resideSenm || item.resideSecd || '-'}
                    </TableCell>

                    {/* 5. 접수건수 */}
                    <TableCell align="center" sx={{ ...gridCellStyle, fontWeight: 600 }}>
                      {formatCount(item.reqCnt)}
                    </TableCell>

                    {/* 6. 순위내 경쟁률 */}
                    <TableCell align="center" sx={gridCellStyle}>
                      <RateValue value={item.cmpetRate} reqCnt={item.reqCnt} />
                    </TableCell>

                    {/* 7. 청약결과 (그룹 첫 행에 rowSpan) */}
                    {rIdx === 0 && (
                      <TableCell
                        rowSpan={totalRows}
                        align="center"
                        sx={{
                          ...gridCellStyle,
                          fontWeight: 700,
                          color: '#0f172a',
                          whiteSpace: 'pre-line',
                          lineHeight: 1.4,
                          bgcolor: '#ffffff',
                        }}
                      >
                        {resultDisplayText(resultText)}
                      </TableCell>
                    )}

                    {/* 8~11. 당첨가점 (지역, 최저, 최고, 평균)
                        가점 행이 경쟁률 행보다 적으면 남은 칸은 가점이 끝나는 행(rIdx === scores.length)에서 한 번에 병합한다 */}
                    {!hasScores ? (
                      // 가점이 아직 없는 경우. 문구는 모바일 카드와 같은 emptyScoreText를 쓴다.
                      rIdx === 0 && (
                        <TableCell
                          rowSpan={totalRows}
                          colSpan={4}
                          align="center"
                          sx={{
                            ...gridCellStyle,
                            borderRight: 0,
                            color: '#64748b',
                            fontSize: '0.84rem',
                            fontWeight: 600,
                            bgcolor: '#ffffff',
                          }}
                        >
                          {emptyScoreText(subscriptDetail, today)}
                        </TableCell>
                      )
                    ) : scoreItem ? (
                      // 가점 데이터가 행별로 매칭되는 경우
                      <React.Fragment key={`score-${rIdx}`}>
                        <TableCell align="center" sx={gridCellStyle}>
                          {scoreItem.resideSenm || scoreItem.resideSecd || '-'}
                        </TableCell>
                        <TableCell align="center" sx={{ ...gridCellStyle, fontWeight: 700, color: '#059669' }}>
                          {scoreText(scoreItem.lwetScore)}
                        </TableCell>
                        <TableCell align="center" sx={{ ...gridCellStyle, fontWeight: 700, color: '#dc2626' }}>
                          {scoreText(scoreItem.topScore)}
                        </TableCell>
                        <TableCell
                          align="center"
                          sx={{ ...gridCellStyle, borderRight: 0, fontWeight: 800, color: '#2563eb' }}
                        >
                          {scoreText(scoreItem.avrgScore)}
                        </TableCell>
                      </React.Fragment>
                    ) : (
                      // 가점 데이터 개수가 경쟁률 행 수보다 적은 경우 빈 셀 채우기
                      rIdx === scores.length && (
                        <TableCell
                          rowSpan={totalRows - scores.length}
                          colSpan={4}
                          align="center"
                          sx={{ ...gridCellStyle, borderRight: 0, color: '#94a3b8' }}
                        >
                          -
                        </TableCell>
                      )
                    )}
                  </TableRow>
                );
              });
            })}
          </TableBody>
        </Table>
      </ScrollTable>
    );
  };

  // 비 APT 유형(오피스텔, 임대 등) 테이블 렌더링
  const renderNonAptTable = () => {
    if (isCompLoading) {
      return (
        <Box sx={{ display: 'flex', justifyContent: 'center', p: 4 }}>
          <CircularProgress size={30} />
        </Box>
      );
    }

    if (isCompError) {
      return (
        <Alert
          severity="error"
          action={
            <Button color="inherit" onClick={() => refetchCompetition()}>
              다시 시도
            </Button>
          }
        >
          경쟁률 정보를 불러오지 못했어요.
        </Alert>
      );
    }

    if (!competitionList || competitionList.length === 0) {
      return (
        <Alert severity="info" sx={{ borderRadius: 1.5, fontSize: '0.82rem' }}>
          등록된 경쟁률 데이터가 없어요.
        </Alert>
      );
    }

    // 오피스텔·공공지원 민간임대·취소후재공급·잔여세대·임의공급을 같은 정규화 결과로 그린다.
    const { groups, showCategory, categoryLabel, extras } = nonAptTable;
    if (isSmallScreen) return <MobileRateRowCards table={nonAptTable} />;
    const isCancel = type === 'cancel-resupply';

    return (
      <ScrollTable label="주택형별 경쟁률 표">
        <Table size="small" sx={{ minWidth: 520 + extras.length * 90, borderCollapse: 'collapse' }}>
          <TableHead>
            <TableRow>
              <TableCell align="center" sx={headerCellStyle}>
                주택형
              </TableCell>
              {showCategory && (
                <TableCell align="center" sx={headerCellStyle}>
                  {categoryLabel}
                </TableCell>
              )}
              <TableCell align="center" sx={headerCellStyle}>
                {isCancel ? '일반공급 세대' : '공급세대수'}
              </TableCell>
              <TableCell align="center" sx={headerCellStyle}>
                {isCancel ? '일반공급 접수' : '접수건수'}
              </TableCell>
              <TableCell
                align="center"
                sx={{
                  ...headerCellStyle,
                  borderRight: extras.length ? headerCellStyle.borderRight : 0,
                  color: '#1d4f8f',
                }}
              >
                {isCancel ? '일반공급 경쟁률' : '경쟁률'}
              </TableCell>
              {extras.map((extra, i) => (
                <TableCell
                  key={extra.key}
                  align="center"
                  sx={{ ...headerCellStyle, ...(i === extras.length - 1 ? { borderRight: 0 } : {}) }}
                >
                  {extra.label} 경쟁률
                </TableCell>
              ))}
            </TableRow>
          </TableHead>
          <TableBody>
            {/* 주택형별 묶음(groups): 주택형 칸은 합치고, 주택형 공급을 줄마다 되풀이하는 응답(오피스텔·도시형 거주자우선·기타)은 공급 칸도 합친다. */}
            {groups.flatMap(group =>
              group.rows.map((row, index) => (
                <TableRow key={row.key} hover>
                  {index === 0 && (
                    <TableCell
                      align="center"
                      rowSpan={group.rows.length}
                      sx={{ ...gridCellStyle, fontWeight: 700, whiteSpace: 'nowrap' }}
                    >
                      {row.unit}
                    </TableCell>
                  )}
                  {showCategory && (
                    <TableCell align="center" sx={gridCellStyle}>
                      {row.category || '-'}
                    </TableCell>
                  )}
                  {group.sharedSupply ? (
                    index === 0 && (
                      <TableCell align="center" rowSpan={group.rows.length} sx={gridCellStyle}>
                        {formatCount(group.supply)}
                      </TableCell>
                    )
                  ) : (
                    <TableCell align="center" sx={gridCellStyle}>
                      {formatCount(row.supply)}
                    </TableCell>
                  )}
                  <TableCell align="center" sx={gridCellStyle}>
                    {formatCount(row.applications)}
                  </TableCell>
                  <TableCell align="center" sx={{ ...gridCellStyle, ...(extras.length ? {} : { borderRight: 0 }) }}>
                    <RateValue rate={row.rate} />
                  </TableCell>
                  {extras.map((extra, i) => (
                    <TableCell
                      key={extra.key}
                      align="center"
                      sx={{ ...gridCellStyle, ...(i === extras.length - 1 ? { borderRight: 0 } : {}) }}
                    >
                      <RateValue rate={row.extras.find(item => item.key === extra.key).rate} compact />
                    </TableCell>
                  ))}
                </TableRow>
              ))
            )}
          </TableBody>
        </Table>
      </ScrollTable>
    );
  };

  return (
    <Box sx={{ width: '100%', pt: 0.5, display: 'flex', flexDirection: 'column', gap: 2 }}>
      {/* 내 가점과 당첨가점 비교 카드, 경쟁률 예상 투표(APT만) */}
      {isApt && !isScoresError && <ScoreCompareCard rows={scoresList} loading={isScoresLoading} />}
      {isApt && houseManageNo && <RatePoll houseManageNo={houseManageNo} pblancNo={pblancNo} />}
      {/* 1. 청약 경쟁률 & 당첨가점 통합 섹션 */}
      <Box>
        <Box
          sx={{
            display: 'flex',
            alignItems: 'center',
            justifyContent: 'space-between',
            gap: 1,
            flexWrap: 'wrap',
            mb: 1.2,
          }}
        >
          <Box sx={{ display: 'flex', alignItems: 'center', gap: 1 }}>
            <Typography sx={{ fontWeight: 800, fontSize: '0.95rem', color: '#0f172a' }}>
              청약 경쟁률 및 당첨가점
            </Typography>
            {/* 행 수(순위·지역별)가 아니라 요약 띠와 같은 계산(summarizeRates)의 주택형 수. '건'은 띠의 접수 건수와 섞여 쓰지 않는다. */}
            {rateSummary?.unitCount > 0 && (
              <Chip
                label={`주택형 ${rateSummary.unitCount}개`}
                size="small"
                sx={{ height: 20, fontSize: '0.72rem', fontWeight: 700, bgcolor: '#eff6ff', color: '#2563eb' }}
              />
            )}
          </Box>
          <ImageExportButton
            detail={subscriptDetail}
            kind="rate"
            sections={imageSections}
            disabled={
              isCompLoading ||
              isCompError ||
              (isApt && (isScoresLoading || isScoresError || isSpecialLoading || isSpecialError))
            }
            label="경쟁률·가점 이미지 저장"
          />
        </Box>

        {/* 표 위 요약 띠(최고 경쟁률·미달 주택형·공급 대비 접수) */}
        {!isCompLoading && !isCompError && <RateSummary summary={rateSummary} />}
        {isApt ? renderAptIntegratedTable() : renderNonAptTable()}
        {showSecondRankDelay && !isCompLoading && !isCompError && (
          <Typography component="p" role="note" sx={{ mt: 0.8, fontSize: '0.75rem', color: '#64748b' }}>
            2순위 결과는 청약홈 공개 후 다음 날쯤 반영돼요.
          </Typography>
        )}
      </Box>

      {/* 2. APT 특별공급 신청현황 (APT인 경우만 표시) */}
      {isApt && (
        <Accordion
          defaultExpanded
          sx={{
            border: '1px solid #cbd5e1',
            borderRadius: '8px !important',
            boxShadow: 'none',
            '&:before': { display: 'none' },
          }}
        >
          <AccordionSummary expandIcon={<ExpandMoreIcon />} sx={{ bgcolor: '#f8fafc', borderRadius: 2 }}>
            <Box sx={{ display: 'flex', alignItems: 'center', gap: 1 }}>
              <Typography sx={{ fontWeight: 800, fontSize: '0.92rem', color: '#1e293b' }}>특별공급 신청현황</Typography>
              {specialList.length > 0 && (
                <Chip
                  label={`주택형 ${countAptUnits(specialList)}개`}
                  size="small"
                  sx={{ height: 20, fontSize: '0.72rem', fontWeight: 700, bgcolor: '#eff6ff', color: '#2563eb' }}
                />
              )}
            </Box>
          </AccordionSummary>
          <AccordionDetails sx={{ p: 1.5 }}>
            {isSpecialLoading ? (
              <Box sx={{ display: 'flex', justifyContent: 'center', p: 3 }}>
                <CircularProgress size={26} />
              </Box>
            ) : isSpecialError ? (
              <Alert
                severity="error"
                action={
                  <Button color="inherit" onClick={() => refetchSpecial()}>
                    다시 시도
                  </Button>
                }
              >
                특별공급 신청현황을 불러오지 못했어요.
              </Alert>
            ) : specialList.length === 0 ? (
              <Alert severity="info" sx={{ borderRadius: 1.5, fontSize: '0.82rem' }}>
                특별공급 신청현황 데이터가 등록되지 않았어요.
              </Alert>
            ) : isSmallScreen ? (
              <MobileSpecialSupplyCards items={specialList} />
            ) : (
              <ScrollTable label="특별공급 신청현황 표">
                <Table size="small" sx={{ minWidth: 650, borderCollapse: 'collapse' }}>
                  <TableHead>
                    <TableRow>
                      <TableCell align="center" rowSpan={2} sx={headerCellStyle}>
                        주택형
                      </TableCell>
                      <TableCell align="center" rowSpan={2} sx={headerCellStyle}>
                        배정세대
                      </TableCell>
                      <TableCell align="center" colSpan={3} sx={headerCellStyle}>
                        다자녀가구 (접수)
                      </TableCell>
                      <TableCell align="center" rowSpan={2} sx={headerCellStyle}>
                        신혼부부 (접수)
                      </TableCell>
                      <TableCell align="center" rowSpan={2} sx={headerCellStyle}>
                        생애최초 (접수)
                      </TableCell>
                      <TableCell align="center" rowSpan={2} sx={{ ...headerCellStyle, borderRight: 0 }}>
                        접수결과
                      </TableCell>
                    </TableRow>
                    <TableRow>
                      <TableCell align="center" sx={{ ...headerCellStyle, fontSize: '0.76rem' }}>
                        해당
                      </TableCell>
                      <TableCell align="center" sx={{ ...headerCellStyle, fontSize: '0.76rem' }}>
                        기타경기
                      </TableCell>
                      <TableCell align="center" sx={{ ...headerCellStyle, fontSize: '0.76rem' }}>
                        기타지역
                      </TableCell>
                    </TableRow>
                  </TableHead>
                  <TableBody>
                    {specialList.map((row, idx) => (
                      <TableRow key={idx} hover>
                        <TableCell align="center" sx={{ ...gridCellStyle, fontWeight: 700, whiteSpace: 'nowrap' }}>
                          {formatUnit(row.houseTy, row.modelNo)}
                        </TableCell>
                        <TableCell align="center" sx={gridCellStyle}>
                          {formatCount(row.spsplyHshldco)}
                        </TableCell>
                        <TableCell align="center" sx={gridCellStyle}>
                          {formatCount(row.crspareaMnychCnt)}
                        </TableCell>
                        <TableCell align="center" sx={gridCellStyle}>
                          {formatCount(row.ctprvnMnychCnt)}
                        </TableCell>
                        <TableCell align="center" sx={gridCellStyle}>
                          {formatCount(row.etcAreaMnychCnt)}
                        </TableCell>
                        {/* 신혼부부·생애최초: 접수 건수 합계(해당+기타경기+기타지역), 아래 작은 글씨로 배정 세대 */}
                        <TableCell align="center" sx={gridCellStyle}>
                          {formatCount(specialApplicants(row, 'NwwdsNmtw'))}
                          <Box component="small" sx={{ display: 'block', color: '#64748b', fontSize: '0.7rem' }}>
                            배정 {formatCount(row.nwwdsNmtwHshldco)}
                          </Box>
                        </TableCell>
                        <TableCell align="center" sx={gridCellStyle}>
                          {formatCount(specialApplicants(row, 'LfeFrst'))}
                          <Box component="small" sx={{ display: 'block', color: '#64748b', fontSize: '0.7rem' }}>
                            배정 {formatCount(row.lfeFrstHshldco)}
                          </Box>
                        </TableCell>
                        <TableCell align="center" sx={{ ...gridCellStyle, borderRight: 0 }}>
                          <Chip
                            label={row.subscrptResultNm || '-'}
                            size="small"
                            sx={{ height: 20, fontSize: '0.72rem', fontWeight: 700 }}
                          />
                        </TableCell>
                      </TableRow>
                    ))}
                  </TableBody>
                </Table>
              </ScrollTable>
            )}
          </AccordionDetails>
        </Accordion>
      )}
    </Box>
  );
}

export default SubscriptRate;
