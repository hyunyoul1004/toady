import { calendarSelection } from '@/features/planner/browseState';
import { koreaToday } from '@/features/planner/plannerUtils';
/**
 * @file MobileApplyhomeCalendar.jsx
 * @description 모바일 반응형 청약 달력 컴포넌트
 * - 평일(월~금) 5일제 그리드
 * - 날짜별 건수 표시 (예: 04일 (8건)). 건수·목록은 데스크톱 달력과 같은 묶음(calendarGroup)이라 같은 날 같은 공고는 1건이다.
 * - 접수 기간이 여러 날인 공고는 이튿날부터 연한 '접수 기간 중' 줄로 매일 보인다(신청 가능일 규칙: features/announcement/applyDays.js).
 * - 오늘 날짜 기본 선택 및 터치 시 해당 주 바로 아래에 청약 상세 목록 아코디언 카드 노출
 * - 쓰이는 곳: SubscriptionCalendar가 화면 폭 900px 미만일 때 FullCalendar 대신 그린다(FullCalendar 파일을 받지 않는다).
 * - 월 이동 버튼은 부모(SubscriptionCalendar)에 있고, 여기서는 받은 currentDate의 달만 그린다. API는 부르지 않는다.
 * - status: 'loading' | 'error' | 'ready'. 준비 전에는 '0건'처럼 보이지 않게 건수를 숨긴다.
 */
import React, { useState, useMemo, useEffect, useRef } from 'react';
import Box from '@mui/material/Box';
import Typography from '@mui/material/Typography';
import Collapse from '@mui/material/Collapse';
import ButtonBase from '@mui/material/ButtonBase';
import CalendarMonthOutlinedIcon from '@mui/icons-material/CalendarMonthOutlined';
import { dayjs } from '@/utils/date.util';
import { RCEPT_SE_META, groupCalendarSchedules, groupsByDate, describeStages, receiptTag } from './calendarGroup';

// 공급 유형별 뱃지: PC 달력·공급유형 필터와 같은 색(RCEPT_SE_META)을 쓴다. 좁은 화면이라 이름만 짧게 줄인다.
const SHORT_LABEL = { '07': '임의공급', '08': '재공급', '05': '오피스텔' };
const RCEPT_SE_STYLE = Object.fromEntries(
  Object.entries(RCEPT_SE_META).map(([code, meta]) => [
    code,
    { label: SHORT_LABEL[code] || meta.label, bg: meta.tint, color: meta.text, border: meta.accent },
  ])
);

const WEEKDAY_NAMES = ['월', '화', '수', '목', '금'];

/**
 * 해당 월의 평일(월~금) 주차 목록 생성 헬퍼
 */
function generateMonthWeeks(targetDate) {
  const d = dayjs(targetDate);
  const year = d.year();
  const month = d.month();
  const daysInMonth = d.daysInMonth();

  const weeks = [];
  let currentWeek = [null, null, null, null, null];

  for (let day = 1; day <= daysInMonth; day++) {
    const dayObj = dayjs(new Date(year, month, day));
    const dayOfWeek = dayObj.day(); // 0(일), 1(월) ~ 5(금), 6(토)

    // 주말(토, 일) 제외
    if (dayOfWeek === 0 || dayOfWeek === 6) continue;

    const weekdayIndex = dayOfWeek - 1; // 0(월) ~ 4(금)
    currentWeek[weekdayIndex] = {
      day,
      dateStr: dayObj.format('YYYY-MM-DD'),
      dayText: String(day).padStart(2, '0'),
    };

    // 금요일이거나 월의 마지막 날이면 주차 완료
    if (weekdayIndex === 4 || day === daysInMonth) {
      if (currentWeek.some(Boolean)) {
        weeks.push(currentWeek);
      }
      currentWeek = [null, null, null, null, null];
    }
  }

  return weeks;
}

// 사용자가 고른 날짜·목록 펼침을 탭(세션 저장소)에 남긴다. 다른 메뉴를 다녀오거나 달력/목록 보기를 바꿔 이 달력이 다시 그려져도
// 같은 날짜가 선택된 채로 돌아온다(펼친 주가 바뀌면 페이지 높이가 달라져 뒤로가기 스크롤 복원도 어긋난다). 달이 다르면 쓰지 않는다.
// 지역 캘린더(/regions/…)와 첫 화면 캘린더는 따로 기억한다(한쪽에서 고른 날짜·접힘이 다른 쪽에 남지 않게).
const pickKey = () => {
  const path = typeof window === 'undefined' ? '' : window.location.pathname;
  return `toady.calendarPick:${path.startsWith('/regions/') ? path : 'home'}`;
};
function readPick(month) {
  try {
    const saved = JSON.parse(sessionStorage.getItem(pickKey()) || 'null');
    return saved && saved.month === month && /^\d{4}-\d{2}-\d{2}$/.test(saved.date || '') ? saved : null;
  } catch {
    return null;
  }
}
function writePick(month, date, open) {
  try {
    sessionStorage.setItem(pickKey(), JSON.stringify({ month, date, open }));
  } catch {
    /* 이번 화면에서만 기억 */
  }
}

export function MobileApplyhomeCalendar({ currentDate, subscriptList, handleOpen, status = 'ready' }) {
  // 불러오는 중·오류일 때 빈 달력을 '0건/일정 없음'으로 보이지 않는다.
  const ready = status === 'ready';
  const initialPick = useMemo(() => readPick(dayjs(currentDate).format('YYYY-MM')), []); // eslint-disable-line react-hooks/exhaustive-deps
  const [selectedDate, setSelectedDate] = useState('');
  const [isListOpen, setIsListOpen] = useState(initialPick ? initialPick.open !== false : true);
  // 사용자가 직접 누른 날짜. 데이터가 다시 와도 이 선택을 지키려고 기억해 둔다(표시용이 아니라 ref).
  const userSelectedDate = useRef(initialPick?.date || '');

  // 날짜 클릭 시 토글 동작: 같은 날짜를 다시 누르면 닫힘/열림 토글, 다른 날짜는 선택 및 열림
  const handleDateClick = dateStr => {
    userSelectedDate.current = dateStr;
    const month = dateStr.slice(0, 7);
    if (selectedDate === dateStr) {
      setIsListOpen(prev => {
        writePick(month, dateStr, !prev);
        return !prev;
      });
    } else {
      setSelectedDate(dateStr);
      setIsListOpen(true);
      writePick(month, dateStr, true);
    }
  };

  // 1. 날짜별 청약 공고 맵: PC 달력과 같은 묶음(같은 날 같은 공고는 한 줄, 단계 순 → '접수 중' 줄 → 가나다 순).
  const eventsByDate = useMemo(() => groupsByDate(groupCalendarSchedules(subscriptList || [])), [subscriptList]);

  // 2. 평일 주차 목록 계산
  const weeks = useMemo(() => {
    return generateMonthWeeks(currentDate);
  }, [currentDate]);

  // 검색·월·데이터가 바뀌어도 확인 가능한 일정 날짜를 선택하고, 유효한 사용자 선택은 유지한다.
  // calendarSelection 규칙: 사용자가 고른 날짜에 일정이 있으면 유지 → 이번 달이면 오늘(KST) 이후 첫 일정일 → 그 밖에는 그달 첫 일정일.
  const calendarMonth = dayjs(currentDate).format('YYYY-MM');
  const today = koreaToday();
  const fallback = weeks[0]?.find(Boolean)?.dateStr || `${calendarMonth}-01`;
  useEffect(() => {
    setSelectedDate(
      calendarSelection(calendarMonth, Object.keys(eventsByDate), today, userSelectedDate.current, fallback)
    );
  }, [calendarMonth, eventsByDate, today, fallback]);
  // 목록은 달이 바뀔 때만 다시 펼친다(필터·데이터만 바뀌면 사용자가 접은 상태를 유지).
  // 처음 그릴 때는 남겨 둔 펼침 상태를 지킨다(다른 메뉴를 다녀온 경우).
  const shownMonth = useRef(calendarMonth);
  useEffect(() => {
    if (shownMonth.current === calendarMonth) return;
    shownMonth.current = calendarMonth;
    setIsListOpen(true);
  }, [calendarMonth]);

  // 현재 선택된 날짜의 공고 목록
  const selectedEvents = useMemo(() => {
    if (!selectedDate) return [];
    return eventsByDate[selectedDate] || [];
  }, [eventsByDate, selectedDate]);

  return (
    <Box
      role="region"
      aria-label="모바일 청약 달력"
      data-selected-date={selectedDate}
      sx={{ width: '100%', bgcolor: '#ffffff', borderRadius: 2, overflow: 'hidden' }}
    >
      {/* 요일 헤더 (월 화 수 목 금) */}
      <Box
        sx={{
          display: 'grid',
          gridTemplateColumns: 'repeat(5, 1fr)',
          bgcolor: '#f8fafc',
          borderTop: '1px solid #e2e8f0',
          borderBottom: '1px solid #e2e8f0',
          py: 1,
          textAlign: 'center',
        }}
      >
        {WEEKDAY_NAMES.map(name => (
          <Typography
            key={name}
            sx={{
              fontSize: '0.86rem',
              fontWeight: 700,
              color: '#64748b',
            }}
          >
            {name}
          </Typography>
        ))}
      </Box>

      {/* 달력 주차별 렌더링. 고른 날짜가 있는 주 바로 아래에 그날 목록을 끼워 넣는다. */}
      <Box sx={{ py: 1 }}>
        {weeks.map((week, weekIdx) => {
          // 해당 주에 선택된 날짜가 포함되어 있는지 확인
          const isSelectedInWeek = week.some(cell => cell && cell.dateStr === selectedDate);
          const isWeekExpanded = isSelectedInWeek && isListOpen;
          // 선택한 날짜가 첫·마지막 칸이면 목록 상자의 그쪽 위 모서리를 각지게 해 날짜 칸 테두리와 끊기지 않게 잇는다.
          const selectedCol = week.findIndex(cell => cell && cell.dateStr === selectedDate);

          return (
            <React.Fragment key={weekIdx}>
              {/* 5일 날짜 셀 그리드 */}
              <Box
                sx={{
                  display: 'grid',
                  gridTemplateColumns: 'repeat(5, 1fr)',
                  textAlign: 'center',
                  position: 'relative',
                  zIndex: isWeekExpanded ? 2 : 1,
                  mt: 0.5,
                  mb: isWeekExpanded ? 0 : 0.5,
                }}
              >
                {week.map((cell, dayIdx) => {
                  if (!cell) {
                    return <Box key={`empty-${dayIdx}`} sx={{ p: 1 }} />;
                  }

                  const isSelected = cell.dateStr === selectedDate;
                  const isExpanded = isSelected && isListOpen;
                  const dayEvents = eventsByDate[cell.dateStr] || [];
                  const count = dayEvents.length;

                  return (
                    <Box
                      component="button"
                      type="button"
                      aria-label={`${cell.dateStr} 청약 일정 ${count}건`}
                      aria-pressed={isSelected}
                      aria-expanded={isExpanded}
                      aria-controls={isExpanded ? 'mobile-calendar-day-list' : undefined}
                      key={cell.dateStr}
                      onClick={() => handleDateClick(cell.dateStr)}
                      sx={{
                        py: 0.8,
                        px: 0.3,
                        width: '100%',
                        fontFamily: 'inherit',
                        color: 'inherit',
                        cursor: 'pointer',
                        borderRadius: isExpanded ? '8px 8px 0 0' : 1.5,
                        border: isExpanded
                          ? '1.5px solid #3b82f6'
                          : isSelected
                            ? '1.5px solid #93c5fd'
                            : '1.5px solid transparent',
                        borderBottom: isExpanded ? 'none' : undefined,
                        bgcolor: isExpanded ? '#ffffff' : isSelected ? '#eff6ff' : 'transparent',
                        position: isExpanded ? 'relative' : isSelected ? 'relative' : 'static',
                        zIndex: isExpanded ? 5 : isSelected ? 2 : 1,
                        transition: 'all 0.15s ease',
                        '&:hover': {
                          bgcolor: isExpanded ? '#ffffff' : '#f8fafc',
                        },
                      }}
                    >
                      {/* 일자 (02, 03 ...) */}
                      <Typography
                        component="span"
                        sx={{
                          display: 'block',
                          fontSize: '1rem',
                          fontWeight: isSelected ? 800 : 600,
                          color: isSelected ? '#2563eb' : '#1e293b',
                          lineHeight: 1.2,
                        }}
                      >
                        {cell.dayText}
                      </Typography>

                      {/* 건수 표시 (예: (8건), (0건)) */}
                      <Typography
                        component="span"
                        sx={{
                          display: 'block',
                          fontSize: '0.72rem',
                          fontWeight: isSelected ? 700 : 500,
                          color: count > 0 ? '#2563eb' : '#64748b',
                          mt: 0.3,
                          lineHeight: 1,
                        }}
                      >
                        {ready ? `(${count}건)` : '·'}
                      </Typography>

                      {/* 펼쳐졌을 때: 선택된 날짜와 하단 목록 박스의 테두리를 하나로 잇는 흰색 마스킹 바 */}
                      {isExpanded && (
                        <Box
                          component="span"
                          aria-hidden="true"
                          sx={{
                            display: 'block',
                            position: 'absolute',
                            bottom: -2,
                            left: 0,
                            right: 0,
                            height: 4,
                            bgcolor: '#ffffff',
                            zIndex: 6,
                          }}
                        />
                      )}
                    </Box>
                  );
                })}
              </Box>

              {/* 선택된 날짜가 속한 주차 바로 아래에 청약 상세 목록 토글 카드 노출 (부드러운 Collapse 적용) */}
              {isSelectedInWeek && (
                <Collapse in={isListOpen} timeout={250} unmountOnExit>
                  <Box
                    id="mobile-calendar-day-list"
                    sx={{
                      // 날짜 칸과 같은 가로 범위에 둬야 양 끝 날짜의 세로 테두리가 목록 상자 테두리와 이어진다.
                      mx: 0,
                      // 날짜 칸 테두리(1.5px)를 목록 상자 윗선 두께보다 0.5px 덜 겹치게 둔다. 다 겹치면 3배율 화면 등에서 반올림 차이로
                      // 날짜 칸 세로선이 윗선 아래로 1픽셀 삐져나온다. 덜 겹치면 세로선 끝이 항상 윗선 안에 묻힌다.
                      mt: '-1px',
                      mb: 1.5,
                      p: 1.5,
                      borderRadius: `${selectedCol === 0 ? 0 : 8}px ${selectedCol === week.length - 1 ? 0 : 8}px 8px 8px`,
                      border: '1.5px solid #3b82f6',
                      bgcolor: '#ffffff',
                      boxShadow: '0 4px 12px rgba(37,99,235,0.08)',
                      position: 'relative',
                      zIndex: 1,
                    }}
                  >
                    {/* 상단 헤더: 선택 날짜 건수 안내 + 우측 목록 접기 버튼 */}
                    <Box
                      sx={{
                        display: 'flex',
                        alignItems: 'center',
                        justifyContent: 'space-between',
                        pb: 1,
                        mb: 1.2,
                        borderBottom: '1px solid #f1f5f9',
                      }}
                    >
                      <Typography
                        sx={{
                          fontSize: '0.82rem',
                          fontWeight: 800,
                          color: '#1e40af',
                          display: 'inline-flex',
                          alignItems: 'center',
                          gap: 0.5,
                        }}
                      >
                        <CalendarMonthOutlinedIcon sx={{ fontSize: '1rem' }} aria-hidden="true" />
                        {dayjs(selectedDate).format('M월 D일')} 청약 일정{ready ? ` (${selectedEvents.length}건)` : ''}
                      </Typography>
                      <ButtonBase
                        onClick={e => {
                          e.stopPropagation();
                          setIsListOpen(false);
                        }}
                        aria-expanded={isListOpen}
                        aria-controls="mobile-calendar-day-list"
                        aria-label={`${dayjs(selectedDate).format('M월 D일')} 일정 목록 접기`}
                        sx={{
                          fontFamily: 'inherit',
                          display: 'inline-flex',
                          alignItems: 'center',
                          gap: 0.3,
                          fontSize: '0.72rem',
                          fontWeight: 700,
                          color: '#64748b',
                          cursor: 'pointer',
                          px: 0.8,
                          py: 0.3,
                          borderRadius: 1,
                          bgcolor: '#f1f5f9',
                          transition: 'all 0.15s ease',
                          '&:hover, &.Mui-focusVisible': { bgcolor: '#e2e8f0', color: '#0f172a' },
                          '&.Mui-focusVisible': { outline: '2px solid #2563eb', outlineOffset: 1 },
                        }}
                      >
                        목록 접기 <span aria-hidden="true">✕</span>
                      </ButtonBase>
                    </Box>

                    {selectedEvents.length > 0 ? (
                      <Box
                        component="ul"
                        sx={{ display: 'flex', flexDirection: 'column', gap: 1, listStyle: 'none', m: 0, p: 0 }}
                      >
                        {selectedEvents.map((item, idx) => {
                          const styleInfo = RCEPT_SE_STYLE[item.primaryRceptSe] || {
                            label: '공급',
                            bg: '#64748b',
                            color: '#ffffff',
                            border: 'transparent',
                          };

                          const commentTag = item.commentCount > 0 ? ` (${item.commentCount})` : '';
                          // 단계가 둘 이상이거나 지역이 갈리거나 '접수 기간 중' 줄이면 그날 단계 설명을 한 줄 더 보여 준다.
                          const stageText = describeStages(item);
                          const showStageText =
                            item.ongoing ||
                            item.stages.length > 1 ||
                            item.stages.some(stage => stage.areaLabels.length > 0) ||
                            Boolean(receiptTag(item));

                          return (
                            <li key={item.key}>
                              <ButtonBase
                                onClick={() => {
                                  if (typeof handleOpen === 'function') {
                                    handleOpen(item.subscriptSeq);
                                  }
                                }}
                                aria-label={`${item.houseNm}, ${stageText}${receiptTag(item) ? ', LH청약플러스 접수' : ''}${item.commentCount > 0 ? `, 이야기 ${item.commentCount}개` : ''} 상세 보기`}
                                sx={{
                                  width: '100%',
                                  justifyContent: 'flex-start',
                                  textAlign: 'left',
                                  fontFamily: 'inherit',
                                  display: 'flex',
                                  alignItems: 'center',
                                  gap: 1.2,
                                  py: 0.8,
                                  px: 0.5,
                                  borderBottom: idx < selectedEvents.length - 1 ? '1px solid #f1f5f9' : 'none',
                                  cursor: 'pointer',
                                  borderRadius: 1.5,
                                  transition: 'background-color 0.15s ease',
                                  '&:active, &:hover, &.Mui-focusVisible': {
                                    bgcolor: '#eff6ff',
                                  },
                                  '&.Mui-focusVisible': { outline: '2px solid #2563eb', outlineOffset: 1 },
                                }}
                              >
                                {/* 공급유형 뱃지 */}
                                <Box
                                  component="span"
                                  aria-hidden="true"
                                  sx={{
                                    minWidth: 54,
                                    height: 26,
                                    display: 'flex',
                                    alignItems: 'center',
                                    justifyContent: 'center',
                                    // '접수 기간 중' 줄은 흰 바탕·점선 테두리로 시작일 줄보다 약하게 보인다.
                                    bgcolor: item.ongoing ? '#ffffff' : styleInfo.bg,
                                    color: styleInfo.color,
                                    border:
                                      styleInfo.border !== 'transparent'
                                        ? `1px ${item.ongoing ? 'dashed' : 'solid'} ${styleInfo.border}`
                                        : 'none',
                                    borderRadius: 1,
                                    fontSize: '0.78rem',
                                    fontWeight: 700,
                                    px: 0.6,
                                    flexShrink: 0,
                                  }}
                                >
                                  {styleInfo.label}
                                </Box>

                                {/* 아파트명 + (필요할 때) 그날 단계 설명 */}
                                <Box component="span" aria-hidden="true" sx={{ flex: 1, minWidth: 0 }}>
                                  <Typography
                                    component="span"
                                    sx={{
                                      display: 'block',
                                      fontSize: '0.88rem',
                                      fontWeight: item.ongoing ? 500 : 600,
                                      color: item.ongoing ? '#475569' : '#1e293b',
                                      lineHeight: 1.35,
                                      wordBreak: 'keep-all',
                                    }}
                                  >
                                    {item.houseNm}
                                    {commentTag}
                                  </Typography>
                                  {showStageText && (
                                    <Typography
                                      component="span"
                                      sx={{
                                        display: 'block',
                                        fontSize: '0.74rem',
                                        color: '#64748b',
                                        mt: 0.2,
                                        lineHeight: 1.3,
                                      }}
                                    >
                                      {stageText}
                                      {receiptTag(item) && (
                                        <Box
                                          component="span"
                                          sx={{
                                            ml: 0.6,
                                            px: 0.5,
                                            py: '1px',
                                            borderRadius: 0.75,
                                            bgcolor: '#e8f1fb',
                                            color: '#1d4f8a',
                                            fontSize: '0.68rem',
                                            fontWeight: 700,
                                          }}
                                        >
                                          {receiptTag(item)}
                                        </Box>
                                      )}
                                    </Typography>
                                  )}
                                </Box>
                              </ButtonBase>
                            </li>
                          );
                        })}
                      </Box>
                    ) : (
                      <Typography
                        sx={{
                          py: 2,
                          textAlign: 'center',
                          fontSize: '0.85rem',
                          color: '#64748b',
                        }}
                      >
                        {status === 'loading'
                          ? '일정을 불러오는 중입니다.'
                          : status === 'error'
                            ? '일정을 불러오지 못했습니다. 잠시 후 다시 시도해 주세요.'
                            : '선택하신 날짜에 예정된 청약 일정이 없습니다.'}
                      </Typography>
                    )}
                  </Box>
                </Collapse>
              )}
            </React.Fragment>
          );
        })}
      </Box>
    </Box>
  );
}

export default MobileApplyhomeCalendar;
