/** 경쟁률 예상 투표(RatePoll) 화면 계산. 쓰는 곳: RatePoll.jsx. */
import { formatCompetitionRate } from '../../utils/rate.util.js';
/**
 * 응답 수 → 정수 비율. 응답 수 합이 전체와 같으면 최대 나머지 방식(내림한 뒤 남은 몫을 소수점이 큰 순서로 1씩)으로 합을 정확히 100으로 맞춘다
 * (그냥 반올림하면 33.5·33.5·33처럼 101이 될 수 있다). 합이 전체와 다르면(응답 집계 중) 각자 반올림한다.
 */
export function pollPercents(counts = [], total = 0) {
  if (!total) return counts.map(() => 0);
  const exact = counts.map(count => (count / total) * 100);
  if (counts.reduce((sum, count) => sum + count, 0) !== total) return exact.map(Math.round);
  const result = exact.map(Math.floor);
  let left = 100 - result.reduce((sum, value) => sum + value, 0);
  exact
    .map((value, index) => ({ index, rest: value - Math.floor(value) }))
    .sort((a, b) => b.rest - a.rest || a.index - b.index)
    .forEach(({ index, rest }) => {
      if (left > 0 && rest > 0) {
        result[index] += 1;
        left -= 1;
      }
    });
  return result;
}
/** 투표 응답을 화면용으로 정리한다. 비율(percent)은 합이 100이 되게 맞춘 표시용 값이다(pollPercents). */
export function pollView(data) {
  if (!data || !Array.isArray(data.counts)) return null;
  const total = Number(data.total) || 0;
  const percents = pollPercents(
    data.labels.map((_, index) => Number(data.counts[index]) || 0),
    total
  );
  const options = data.labels.map((label, index) => {
    const count = Number(data.counts[index]) || 0;
    return {
      index,
      label,
      count,
      percent: percents[index],
      mine: data.myChoice === index,
      actual: data.actualChoice === index,
    };
  });
  // 가장 많이 고른 구간(동률이면 앞의 것). 아무도 고르지 않았으면 null.
  const top = options.reduce((best, option) => (option.count > (best?.count ?? 0) ? option : best), null);
  // 실제 결과 구간을 고른 사람 비율 = 맞힌 비율.
  const hitPercent =
    data.actualChoice === null || data.actualChoice === undefined || !total
      ? null
      : (percents[data.actualChoice] ?? Math.round(((Number(data.counts[data.actualChoice]) || 0) / total) * 100));
  return {
    open: Boolean(data.open),
    total,
    voted: data.myChoice !== null && data.myChoice !== undefined,
    closesOn: data.closesOn,
    actualRate: data.actualRate ?? null,
    actualChoice: data.actualChoice ?? null,
    options,
    top,
    hitPercent,
  };
}
/** 경쟁률 표기는 공통 규칙(utils/rate.util)을 따른다. */
export const formatRate = rate => formatCompetitionRate(rate);
