/**
 * 캘린더 검색어(지역·단지·생활권) 저장값을 읽고 정리한다. 저장 키는 'toady.searchAreas'.
 * 쓰는 곳: views/main/Main.jsx, interestAreaRules.ts.
 */
import { safeRead } from './plannerUtils.ts';
import type { ReadableStorage } from './plannerUtils.ts';

/** 검색 대상 구분: 시·도, 시·군·구, 단지, 생활권. */
export type SearchTargetType = 'city' | 'district' | 'apartment' | 'living_area';
/** 정리된 검색 대상. 예전 저장값처럼 구분을 알 수 없으면 이름(문자열)만 남는다. */
export interface SearchTargetItem {
  type: SearchTargetType;
  label: string;
  key: string;
  cityName?: string;
  districtName?: string;
  houseNm?: string;
  terms?: string[];
}
export type SearchTarget = string | SearchTargetItem;
/** 검색 목록 항목(구분을 되살릴 때 이름으로 찾는다). */
export interface SearchOption {
  label: string;
  [field: string]: unknown;
}
const TARGET_TYPES: readonly string[] = ['city', 'district', 'apartment', 'living_area'];
const OPTIONAL_KEYS = ['cityName', 'districtName', 'houseNm'] as const;

/** 검색어의 표시명뿐 아니라 지역/단지/생활권 구분을 유지해 복귀 후 검색 의미가 바뀌지 않게 한다. */
export function normalizeSearchTargets(values: unknown, options: readonly SearchOption[] = []): SearchTarget[] {
  if (!Array.isArray(values)) return [];
  // 저장값은 손으로 고쳐질 수도 있으니 길이·개수를 잘라 안전한 값만 남긴다.
  const clean = (value: unknown): string => (typeof value === 'string' ? value.trim().slice(0, 200) : '');
  return (values as unknown[]).slice(0, 10).flatMap((value): SearchTarget[] => {
    const record = value as Record<string, unknown> | null | undefined;
    const label = clean(typeof value === 'string' ? value : record?.label);
    if (!label) return [];
    // 예전에 이름(문자열)만 저장된 값은 검색 목록(options)에서 같은 이름을 찾아 구분(type)을 되살린다.
    const target: string | Record<string, unknown> =
      typeof value === 'string'
        ? options.find(option => option.label === label) || value
        : (record as Record<string, unknown>);
    if (typeof target === 'string') return [label];
    if (typeof target.type !== 'string' || !TARGET_TYPES.includes(target.type)) return [label];
    const type = target.type as SearchTargetType;
    const item: SearchTargetItem = { type, label, key: clean(target.key) || `${type}:${label}` };
    for (const key of OPTIONAL_KEYS) if (clean(target[key])) item[key] = clean(target[key]);
    if (type === 'living_area' && Array.isArray(target.terms))
      item.terms = (target.terms as unknown[])
        .filter(term => typeof term === 'string' && term.trim())
        .slice(0, 30)
        .map(clean);
    return [item];
  });
}
/** localStorage에서 검색어를 읽어 정리한 배열. 깨진 값이면 빈 배열. */
export function readSearchTargets(storage: ReadableStorage, options: readonly SearchOption[] = []): SearchTarget[] {
  return normalizeSearchTargets(safeRead(storage, 'toady.searchAreas', []), options);
}
