/**
 * 관심 공고 카드의 '진행 단계'(관심 → 신청 예정 → … → 계약 완료)와 단계별 다음 할 일 문구를 정하는 순수 함수.
 * 쓰는 곳: FavoriteCard.jsx, ResearchPanel.jsx(normalizeStage).
 */
import { daysUntil } from './plannerUtils.ts';
import { openReceiptText, receiptState } from '../announcement/receiptState.ts';
import { LH_APPLY_URL, receiptPlaceName } from '../announcement/receiptChannel.ts';
import { formatCompetitionRate } from '../../utils/rate.util.ts';
import type { PlannerSummary } from '../../types/domain.ts';

/** 공개 결과 요약(경쟁률·당첨가점 공개 여부와 값). */
export interface PublishedResult {
  ratePublished?: boolean;
  topRate?: number | null;
  scorePublished?: boolean;
  scoreLow?: string | number | null;
  scoreHigh?: string | number | null;
}
/** 다음 할 일 버튼: 단계 바꾸기(stage) · 외부 링크(href) · 앱 경로(to) · 공고 상세 탭(tab). */
export interface StepAction {
  label: string;
  stage?: number;
  href?: string;
  to?: string;
  tab?: string;
}
export interface NextStep {
  tone: 'info' | 'urgent' | 'done';
  text: string;
  action?: StepAction | null;
}
/** 오늘 신청 가능 여부(이번 주 청약 weekly-summary 항목). */
export interface ApplyHint {
  applyToday?: boolean;
  nextApplyDay?: string | null;
}

/** 관심 공고의 청약 진행 단계. 서버(TB_FAVORITE.STAGE)와 같은 번호를 쓴다. */
export const STAGES: { value: number; label: string }[] = [
  { value: 0, label: '관심' },
  { value: 1, label: '신청 예정' },
  { value: 2, label: '신청 완료' },
  { value: 3, label: '당첨' },
  { value: 4, label: '미당첨' },
  { value: 5, label: '계약 완료' },
];
const APPLYHOME_URL = 'https://www.applyhome.co.kr';
/** 서버에서 온 단계 값을 0~5 정수로 맞춘다. 이상한 값이면 0(관심). */
export function normalizeStage(value: unknown): number {
  const n = Number(value);
  return Number.isInteger(n) && n >= 0 && n <= 5 ? n : 0;
}
// 'YYYY-MM-DD' → '11.13' 같은 짧은 날짜.
const md = (date: string | null | undefined) =>
  date ? `${Number(date.slice(5, 7))}.${Number(date.slice(8, 10))}` : '';
/** 경쟁률 표기는 공통 규칙(utils/rate.util)을 따른다. */
export const formatRate = (rate: unknown): string => (Number.isFinite(rate) ? formatCompetitionRate(rate) : '');

/** 공개된 결과 한 줄: 1순위 최고 경쟁률과 당첨가점 범위(내 가점과 비교). 공개 전이면 빈 배열. */
export function resultFacts(result: PublishedResult | null | undefined, myScore: unknown): string[] {
  if (!result) return [];
  const facts: string[] = [];
  if (result.ratePublished)
    facts.push(
      result.topRate !== null && result.topRate !== undefined
        ? `1순위 최고 경쟁률 ${formatRate(result.topRate)}`
        : '1순위 미달(공개된 지역 기준)'
    );
  if (result.scorePublished) {
    const low = Number(result.scoreLow),
      range = [result.scoreLow, result.scoreHigh].filter(Boolean).join('~');
    let text = `당첨가점 ${range}점`;
    if (typeof myScore === 'number' && Number.isFinite(myScore) && Number.isFinite(low) && result.scoreLow)
      text +=
        myScore >= low
          ? ` · 내 가점 ${myScore}점(최저 이상)`
          : ` · 내 가점 ${myScore}점(최저보다 ${low - myScore}점 낮음)`;
    facts.push(text);
  }
  return facts;
}

/**
 * 단계와 일정에 맞는 다음 할 일 한 줄. tone: info · urgent · done.
 * action: { label, href(외부) | to(앱 경로) | tab(공고 상세 탭) }
 * apply: 그 공고의 오늘 신청 가능 여부({ applyToday, nextApplyDay }, 이번 주 청약 weekly-summary 항목). 관심 공고 요약에는
 *   순위별 접수 마감일이 없어 신청일을 직접 계산할 수 없으므로, 이번 주 청약·오늘의 요약과 같은 서버 판정(ApplyDays)을 받아 쓴다.
 *   applyToday가 false면 접수 기간 중이어도 '오늘 신청하세요'로 재촉하지 않고 다음 신청일을 알려 준다. 없으면 접수 기간으로만 본다.
 */
export function nextStep(
  stage: number,
  summary: Partial<PlannerSummary> = {},
  today: string,
  result?: PublishedResult | null,
  apply?: ApplyHint | null
): NextStep {
  const start = daysUntil(summary.startDate, today),
    winner = daysUntil(summary.winnerDate, today);
  const contract = (summary.events || []).find(event => event.label === '계약 시작')?.date;
  if (stage <= 1) {
    if (start !== null && start > 0)
      return {
        tone: 'info',
        text: `접수 D-${start} (${md(summary.startDate)}) · 신청 전 체크리스트를 확인하세요`,
        action: stage === 0 ? { label: '신청 예정으로', stage: 1 } : null,
      };
    // 접수 중·종료는 목록·달력과 같은 기준(receiptState: 시작 후 400일 상한, 먼 미래 마감은 상시 접수)으로 본다.
    const receipt = receiptState(summary.startDate, summary.endDate, today);
    // 신청처: LH청약플러스 접수 공고(receiptChannel 'LH')는 청약홈 대신 LH청약플러스로 안내한다.
    const place = receiptPlaceName(summary.receiptChannel),
      placeUrl = summary.receiptChannel === 'LH' ? LH_APPLY_URL : APPLYHOME_URL;
    if (receipt.state === 'open' && apply?.applyToday === false)
      return {
        tone: 'info',
        text: `접수 기간 중 · ${apply.nextApplyDay ? `다음 신청일 ${md(apply.nextApplyDay)}` : '오늘은 신청일이 아니에요'}`,
        action: { label: place, href: placeUrl },
      };
    if (receipt.state === 'open')
      return {
        tone: 'urgent',
        text:
          receipt.daysLeft === 0
            ? `오늘 접수 마감이에요 · ${place}에서 신청하세요`
            : `${receipt.always ? openReceiptText(receipt) : `접수 중 · 마감 D-${receipt.daysLeft}`} · ${place}에서 신청하세요`,
        action: { label: place, href: placeUrl },
      };
    if (receipt.state === 'closed')
      return {
        tone: 'info',
        text: '접수가 끝났어요. 신청했다면 ‘신청 완료’로 바꾸면 이 카드에서 발표일과 결과를 보여 드려요.',
        action: { label: '신청 완료로', stage: 2 },
      };
    return { tone: 'info', text: '일정이 정해지면 여기에 표시돼요.' };
  }
  if (stage === 2) {
    if (winner !== null && winner > 0)
      return {
        tone: 'info',
        text: `당첨자 발표 D-${winner} (${md(summary.winnerDate)})${result?.ratePublished ? ' · 경쟁률이 공개됐어요' : ''}`,
        action: result?.ratePublished ? { label: '경쟁률 보기', tab: 'rate' } : null,
      };
    if (winner !== null) {
      // 결과 확인도 신청한 곳(접수처)에서 한다: LH청약플러스 접수 공고는 LH청약플러스로 안내한다.
      const place = receiptPlaceName(summary.receiptChannel),
        placeUrl = summary.receiptChannel === 'LH' ? LH_APPLY_URL : APPLYHOME_URL;
      return {
        tone: 'urgent',
        text: `당첨자가 발표됐어요. ${place}에서 결과를 확인하고 기록해 두세요.`,
        action: { label: place, href: placeUrl },
      };
    }
    return { tone: 'info', text: '발표일이 공개되면 여기에 표시돼요.' };
  }
  if (stage === 3) {
    const left = daysUntil(contract, today);
    if (left !== null && left >= 0)
      return {
        tone: 'urgent',
        text: `축하해요! 계약 ${left === 0 ? '오늘' : `D-${left}`} (${md(contract)}) · 계약금과 서류를 준비하세요`,
        action: { label: '공고 보기', tab: 'detail' },
      };
    return {
      tone: 'done',
      text: '축하해요! 계약을 마쳤다면 ‘계약 완료’로 바꿔 두세요.',
      action: { label: '계약 완료로', stage: 5 },
    };
  }
  if (stage === 5) {
    // 계약 뒤에는 입주까지 남은 기간과 주변 시세(분양가 비교)를 이어서 챙긴다.
    const moveIn = moveInText(summary.moveInMonth, today);
    return {
      tone: 'done',
      text: moveIn
        ? `계약 완료! ${moveIn} · 주변 시세로 분양가를 비교해 보세요`
        : '계약 완료! 주변 시세로 분양가를 비교해 보세요. 입주 일정이 정해지면 공고에서 확인할 수 있어요.',
      action: { label: '주변 시세', tab: 'map' },
    };
  }
  if (stage === 4) {
    return result?.scorePublished
      ? {
          tone: 'info',
          text: '공개 당첨가점과 내 가점을 비교하고 다음 청약을 준비해요.',
          action: { label: '다음 청약 찾기', to: '/match' },
        }
      : {
          tone: 'info',
          text: '당첨가점이 공개되면 비교해 드릴게요. 다음 청약도 찾아보세요.',
          action: { label: '다음 청약 찾기', to: '/match' },
        };
  }
  return { tone: 'info', text: '단계를 골라 주세요.' };
}

/** 입주 예정월까지 남은 기간: '입주 예정 2029년 1월 · 약 2년 2개월 남음'. 지났으면 '입주 시작(2029년 1월)'. 모르면 ''. */
export function moveInText(month: string | null | undefined, today: string | null | undefined): string {
  if (!/^\d{4}-\d{2}$/.test(month || '') || !/^\d{4}-\d{2}/.test(today || '')) return '';
  const [year, mon] = (month as string).split('-').map(Number);
  const now = today as string;
  const left = (year - Number(now.slice(0, 4))) * 12 + (mon - Number(now.slice(5, 7)));
  const label = `${year}년 ${mon}월`;
  if (left <= 0) return `입주 시작(${label})`;
  const years = Math.floor(left / 12),
    months = left % 12;
  return `입주 예정 ${label} · 약 ${[years ? `${years}년` : '', months ? `${months}개월` : ''].filter(Boolean).join(' ')} 남음`;
}
