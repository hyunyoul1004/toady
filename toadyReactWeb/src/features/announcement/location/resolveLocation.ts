/**
 * 공고 공급 위치를 지도 좌표로 판정하는 공통 로직(카카오 지도 SDK의 services 사용, 서버 호출 없음).
 *
 * 위치는 세 가지로만 나눈다. 단지별 예외 데이터나 하드코딩은 쓰지 않는다.
 * - ADDRESS(정확한 주소): 지번(동·리·로·길 + 번지)이 카카오 주소 검색과 정확히 맞고 시·군·구도 같을 때.
 *   핀을 놓고 거리·같은 필지 계산에 쓴다.
 * - CANDIDATE(후보): 지번이 없어 단지명 장소 검색으로 하나만 찾았을 때. '위치 확인 전'으로 표시하고 확정하지 않는다.
 * - UNRESOLVED(미확인): 지구·블록 주소처럼 지번이 없거나, 지번이 있어도 지도 검색으로 같은 지번을 찾지 못했을 때. 핀을 놓지 않고,
 *   area에 법정동(없으면 시·군·구) 일대 좌표만 참고용으로 준다. 엉뚱한 곳에 확정 표시하지 않기 위해서다.
 *
 * 그 밖에 지도 검색창의 '지도만 옮기기'(searchArea)와 자동완성(suggestAddresses)도 여기 있다.
 * 사용처: useAnnouncementLocation, components/kakao/Kakaomap.jsx
 */
import {
  addressCandidates,
  addressProvince,
  addressProvinces,
  municipality,
  regionPrefix,
} from '../../planner/researchUtils.ts';
import { districtSuccessors } from '../../explore/districts.ts';

/* ---------- 카카오 지도 SDK(services)에서 쓰는 부분만 적은 타입 ---------- */
/** 주소 검색 결과의 지번·도로명 주소. */
export interface KakaoAddressPart {
  address_name?: string;
  b_code?: string;
  region_1depth_name?: string;
  region_2depth_name?: string;
  region_3depth_name?: string;
}
/** 주소 검색(addressSearch)·장소 검색(keywordSearch) 결과 한 줄. x는 경도, y는 위도(문자열). */
export interface KakaoRow {
  x?: string | number;
  y?: string | number;
  id?: string;
  address_name?: string;
  address_type?: string;
  address?: KakaoAddressPart | null;
  road_address?: KakaoAddressPart | null;
  road_address_name?: string;
  place_name?: string;
  category_name?: string;
  category_group_code?: string;
}
type KakaoCallback = (rows: KakaoRow[], status: string) => void;
/** 주소·장소 검색 서비스. 메서드 이름으로 부른다. */
export interface KakaoSearchService {
  addressSearch?(query: string, callback: KakaoCallback, options?: object): void;
  keywordSearch?(query: string, callback: KakaoCallback, options?: object): void;
}
type SearchMethod = 'addressSearch' | 'keywordSearch';
/** 지도 중심 좌표(kakao.maps.LatLng). */
export interface KakaoLatLng {
  getLat(): number;
  getLng(): number;
}
/** window.kakao.maps 중 services. */
export interface KakaoMaps {
  services: {
    Geocoder: new () => KakaoSearchService;
    Places: new () => KakaoSearchService;
    Status: { OK: string };
  };
}
/** 공고 상세 중 위치 판정에 쓰는 필드. operatorNotice.locationAddress는 운영자 확인 주소. */
export interface LocationDetail {
  hssplyAdres?: string | null;
  supplyLocation?: string | null;
  houseNm?: string | null;
  operatorNotice?: { locationAddress?: string | null } | null;
}
/** 법정동(없으면 시·군·구) 일대 대략 위치. */
export interface ApproxArea {
  level: 'dong' | 'district';
  name: string;
  latitude: number;
  longitude: number;
  bcode: string;
  dong: string;
  region: string;
  /** 공급 주소에 지번이 있었는가(지도 이름표 문구를 '지번 없음'과 '지번 확인 실패'로 나눈다). */
  parcel: boolean;
}
/** 위치 판정 결과: 정확한 주소 · 후보 · 미확인. */
export type LocationResult =
  | {
      status: 'ADDRESS';
      label: string;
      latitude: number;
      longitude: number;
      address: string | undefined;
      bcode: string;
      dong: string;
      region: string;
      sourceUrl: string;
    }
  | { status: 'CANDIDATE'; label: string; address: string | undefined; latitude: number; longitude: number }
  /** parcel: 공급 주소에 지번(번지)이 있었는가. 있었는데도 못 찾았으면 '지번 없음'이 아니라 '지번으로 찾지 못함'이다. */
  | { status: 'UNRESOLVED'; label: string; area: ApproxArea | null; parcel: boolean };
/** 지도 검색창 자동완성 항목. exact는 번지·건물번호까지 있는 주소. */
export interface AddressSuggestion {
  kind: 'address' | 'place';
  key: string;
  label: string;
  detail: string;
  lat: number;
  lng: number;
  exact: boolean;
}

// 비교 전에 글자 모양(전각·반각 등)과 공백을 하나로 맞춘다.
const normalize = (value: unknown) =>
  String(value || '')
    .normalize('NFKC')
    .replace(/\s+/g, ' ')
    .trim();
// 이름 비교용: 한글·영문·숫자만 남기고 소문자로.
const compact = (value: unknown) =>
  normalize(value)
    .replace(/[^가-힣a-zA-Z0-9]/g, '')
    .toLowerCase();
// 좌표가 숫자이고 대략 한국 범위(경도 124~132, 위도 32~40) 안인지.
const coordinates = (row: KakaoRow) =>
  Number.isFinite(Number(row.x)) &&
  Number.isFinite(Number(row.y)) &&
  Number(row.x) >= 124 &&
  Number(row.x) <= 132 &&
  Number(row.y) >= 32 &&
  Number(row.y) <= 40;
// 견본주택·홍보관은 실제 부지가 아니므로 장소 검색 후보에서 뺀다.
const salesOffice = /견본|모델하우스|홍보관|분양사무|분양홍보|주택전시/;
// 시·도 판정·시·군·구 추출은 주소 후보(researchUtils.addressCandidates)와 같은 함수를 쓴다(서버 AddressLocator와 같은 규칙).
const province = addressProvince;
export { municipality };
/**
 * 찾은 주소(found)가 공고 주소와 같은 시·도·시·군·구인지. 다른 지역의 같은 지번이 잡히는 것을 막는다.
 * 개편 전 이름의 공고 주소('인천광역시 중구 …')는 지금 이름('인천 제물포구 …')으로 돌아온 결과도 같은 곳으로 본다(서버 AddressLocator.sameRegion과 같다).
 */
export function sameRegion(address: unknown, found: unknown): boolean {
  return regionVariants(address).some(variant => sameRegionAsWritten(variant, found));
}
/** 주소 그대로와, 첫 시·군·구를 개편 뒤 이름(시·도 포함)으로 바꾼 주소들(districts.ts RENAMED_DISTRICTS). */
export function regionVariants(address: unknown): string[] {
  const text = normalize(address),
    sido = province(text),
    cities = municipality(text);
  if (!sido || !cities.length) return [text];
  const tokens = text.split(' '),
    at = tokens.indexOf(cities[0]);
  return [
    text,
    ...districtSuccessors(sido, cities[0]).map(next => {
      const [nextSido, nextDistrict] = next.split(' '),
        copy = [...tokens];
      copy[0] = nextSido;
      copy[at] = nextDistrict;
      return copy.join(' ');
    }),
  ];
}
// 시·도는 후보가 겹치면 같다고 본다('전남광주통합특별시 북구' ↔ '광주 북구'). '광주시 …'(경기 광주시)처럼 시·도를 모르는 주소는 시·군·구로만 비교한다.
function sameRegionAsWritten(address: string, found: unknown): boolean {
  const expected = addressProvinces(address),
    actual = addressProvinces(found),
    cities = municipality(address);
  return (
    Boolean(expected.length || cities.length) &&
    (!expected.length || expected.some(name => actual.includes(name))) &&
    cities.every(part => normalize(found).split(' ').includes(part))
  );
}
/**
 * 주소 검색에 넣을 지번 후보들. 괄호 안 지번('(동패동 1234)')도 시·도·시·군·구를 붙여 후보로 넣는다.
 * 번지까지 있는 값만 남긴다. 번지가 없으면 후보가 비어 ADDRESS로 확정되지 않는다.
 */
export function parcelCandidates(address: unknown): string[] {
  // 괄호 앞 지역은 시·도 + 시·군·구 전부('경기도 수원시 영통구'). 첫 시·군·구만 붙이면 일반구가 있는 시에서 sameRegion이 후보를 버린다.
  const raw = normalize(address),
    prefix = regionPrefix(raw);
  const inside = raw.match(/\(([^)]+)\)/)?.[1];
  const values = addressCandidates(raw);
  if (inside && prefix) values.unshift(`${prefix} ${inside}`.replace(/번지|\s*일원.*$/g, ''));
  // 행정동/지구/블록 이름만으로는 실제 부지를 특정하지 않는다.
  return [...new Set(values)].filter(
    value => /(?:동|리|로|길)\s+(?:산\s*)?\d+(?:-\d+)?(?:\s|$)/.test(value) && sameRegion(raw, value)
  );
}
/** 주소 검색 결과 한 줄이 '정확한 주소'인지: 좌표 정상 + 지번 단위 결과 + 요청한 지번과 같음 + 같은 시·군·구. */
function precise(row: KakaoRow, address: string, candidate: string): boolean {
  const coord = coordinates(row);
  const actual = row.address?.address_name || row.road_address?.address_name || row.address_name;
  const parcel = (value: unknown) =>
    normalize(value)
      .match(/([가-힣\d]+(?:동|리|로|길))\s+(산\s*)?(\d+(?:-\d+)?)/)
      ?.slice(1)
      .map(x => x || '')
      .join('');
  const requested = parcel(candidate);
  const matches = [row.address?.address_name, row.road_address?.address_name, row.address_name].some(
    value => requested && parcel(value) === requested
  );
  return (
    coord &&
    (row.address_type === 'REGION_ADDR' || row.address_type === 'ROAD_ADDR') &&
    matches &&
    sameRegion(address, actual)
  );
}
/** 카카오 콜백 API를 Promise로 감싼다. timeoutMs 안에 답이 없으면 오류로 끝낸다. */
function request(
  service: KakaoSearchService,
  method: SearchMethod,
  query: string,
  ok: string,
  timeoutMs: number
): Promise<KakaoRow[]> {
  return new Promise((resolve, reject) => {
    const timer = setTimeout(
      () => reject(Error('위치 검색 응답이 지연되고 있어요. 잠시 후 다시 시도해 주세요.')),
      timeoutMs
    );
    // 결과 없음(ZERO_RESULT)만 '찾지 못함'으로 본다. 카카오 쪽 일시 오류(ERROR)를 빈 결과로 보면 정확한 주소도
    // '지번 없음'으로 판정되어 1시간 동안 그대로 남으므로, 오류로 돌려 다시 묻게 한다(메시지의 '지도'로 재시도 대상).
    // 서비스마다 있는 메서드만 부른다(Geocoder.addressSearch, Places.keywordSearch).
    (service[method] as NonNullable<KakaoSearchService[SearchMethod]>)(query, (rows, status) => {
      clearTimeout(timer);
      if (status === 'ERROR')
        reject(Error('지도 검색 서비스가 잠시 응답하지 않아 위치를 확인하지 못했어요. 잠시 후 다시 시도해 주세요.'));
      else resolve(status === ok ? rows : []);
    });
  });
}
/** 장소 검색 결과가 이 단지의 후보인지: 같은 지역, 이름이 단지명을 포함, 주소의 블록 번호(B-1블록 등)도 이름에 있음. */
export function siteCandidate(row: KakaoRow, address: string, house: string): boolean {
  if (
    !coordinates(row) ||
    salesOffice.test(row.place_name || '') ||
    !sameRegion(address, row.address_name || row.road_address_name)
  )
    return false;
  const title = compact(row.place_name),
    name = compact(house.replace(/\([^)]*\)/g, ''));
  if (!name || !(title === name || title.includes(name))) return false;
  const blocks = [...normalize(address + ' ' + house).matchAll(/([a-zA-Z]+[-\s]?\d+|\d+)\s*(?:블록|블럭|BL\b)/gi)].map(
    m => compact(m[1])
  );
  return blocks.every(block => title.includes(block));
}
/**
 * 공고 위치 판정(파일 맨 위 설명 참고). 공통 주소 검증을 통과한 공급 지번만 주소 기준 결과로 사용한다. 장소 검색은 후보로만 남긴다.
 * 순서: ① 운영자 확인 주소 → ② 공급 주소의 지번 → ③ 단지명 장소 검색(후보) → ④ 미확인(대략 지역만).
 * maps: window.kakao.maps
 * 반환: ADDRESS면 { latitude, longitude, address, bcode(법정동 코드 10자리), dong, region },
 *       CANDIDATE면 { address, latitude, longitude }, UNRESOLVED면 { area }(area는 null일 수 있다)
 */
export async function resolveLocation(
  maps: KakaoMaps,
  detail: LocationDetail,
  { timeoutMs = 2500 }: { timeoutMs?: number } = {}
): Promise<LocationResult> {
  const address = normalize(detail.hssplyAdres || detail.supplyLocation),
    house = normalize(detail.houseNm);
  const geocoder = new maps.services.Geocoder(),
    ok = maps.services.Status.OK;
  // 운영자가 모집공고문 등으로 확인해 넣은 지번·도로명 주소(관리자 '위치 확인'). 공급 주소와 같은 검증(정확한 지번 일치·같은 시군구)을
  // 통과할 때만 쓴다. 통과하지 못하면 아래의 공통 판정(공급 주소 → 단지명 후보 → 지번 없음)으로 그대로 이어진다.
  const confirmed = normalize(detail.operatorNotice?.locationAddress || '');
  if (confirmed) {
    for (const candidate of parcelCandidates(confirmed).slice(0, 2)) {
      const rows = await request(geocoder, 'addressSearch', candidate, ok, timeoutMs);
      const found = rows.find(
        row =>
          precise(row, confirmed, candidate) &&
          sameRegion(address || confirmed, row.address?.address_name || row.address_name)
      );
      if (found)
        return {
          status: 'ADDRESS',
          label: '운영자 확인 주소 기준 위치',
          latitude: Number(found.y),
          longitude: Number(found.x),
          address: found.address?.address_name || found.address_name,
          bcode: found.address?.b_code || '',
          dong: found.address?.region_3depth_name || '',
          region: [found.address?.region_1depth_name, found.address?.region_2depth_name].filter(Boolean).join(' '),
          sourceUrl: '',
        };
    }
  }
  const candidates = parcelCandidates(address);
  for (const candidate of candidates.slice(0, 3)) {
    const rows = await request(geocoder, 'addressSearch', candidate, ok, timeoutMs);
    const found = rows.find(row => precise(row, address, candidate));
    if (found)
      return {
        status: 'ADDRESS',
        label: '공급 주소 기준 위치',
        latitude: Number(found.y),
        longitude: Number(found.x),
        address: found.address?.address_name || found.address_name,
        bcode: found.address?.b_code || '',
        dong: found.address?.region_3depth_name || '',
        // 시·도 + 시·군·구(예: '경기 파주시'). 주변 실거래 단지의 위치 확인 정확도를 높이는 데 쓴다.
        region: [found.address?.region_1depth_name, found.address?.region_2depth_name].filter(Boolean).join(' '),
        sourceUrl: '',
      };
  }
  // 지번으로 못 찾았으면 단지명으로 장소 검색. 후보가 딱 하나일 때만 CANDIDATE로 돌려준다(여럿이면 고르지 않는다).
  if (house) {
    const places = new maps.services.Places();
    const rows = await request(places, 'keywordSearch', `${municipality(address).join(' ')} ${house}`, ok, timeoutMs);
    const candidates = rows.filter(row => siteCandidate(row, address, house));
    if (candidates.length === 1)
      return {
        status: 'CANDIDATE',
        label: '단지명 검색 후보 · 위치 확인 전',
        address: candidates[0].address_name,
        latitude: Number(candidates[0].y),
        longitude: Number(candidates[0].x),
      };
  }
  // 정확한 위치를 찾지 못했다: 주소에 적힌 법정동(없으면 시·군·구)의 대략 위치만 따로 준다(핀을 놓지 않는다).
  // 지번이 있었는데도 여기까지 왔으면(새로 나뉜 지번, 지도에 아직 없는 지번 등) 주소가 없는 것이 아니라 지도에서 찾지 못한 것이다.
  const parcel = candidates.length > 0;
  const area = areaQuery(address);
  let approx: ApproxArea | null = null;
  if (area) {
    const rows = await request(geocoder, 'addressSearch', area.query, ok, timeoutMs).catch((): KakaoRow[] => []);
    const found = rows.find(
      row => coordinates(row) && sameRegion(address, row.address_name) && /^\d{10}$/.test(row.address?.b_code || '')
    );
    if (found)
      approx = {
        level: area.level,
        name: area.name,
        latitude: Number(found.y),
        longitude: Number(found.x),
        bcode: found.address?.b_code as string,
        dong: area.level === 'dong' ? found.address?.region_3depth_name || '' : '',
        region: [found.address?.region_1depth_name, found.address?.region_2depth_name].filter(Boolean).join(' '),
        parcel,
      };
  }
  return {
    status: 'UNRESOLVED',
    label: parcel ? '지번 확인 실패 · 일대만 표시' : '지구·블록 주소 · 지번 없음',
    area: approx,
    parcel,
  };
}

// 법정동·읍·면·가·리로 끝나는 단어.
const DONG_TOKEN = /^[가-힣0-9]+(동|읍|면|가|리)$/;
/**
 * 지구·블록 주소에서 대략 위치를 찾을 검색어: 시·도 + 시·군·구 + (처음 나오는 법정동·읍·면). 동이 없으면 시·군·구만.
 * 예: '경기도 안산시 단원구 신길동 일원 안산신길2 공공주택지구 내 B-1블록' → '경기도 안산시 단원구 신길동'(level dong),
 *     '경기도 구리시 구리갈매역세권 B-1블록' → '경기도 구리시'(level district). 시·군·구를 모르면 null.
 */
export function areaQuery(address: unknown): { query: string; level: 'dong' | 'district'; name: string } | null {
  const raw = normalize(address)
    .replace(/\([^)]*\)|\[[^\]]*\]/g, ' ')
    .replace(/[,·]/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();
  const cities = municipality(raw);
  if (!cities.length) return null;
  const tokens = raw.split(' ');
  const after = tokens.slice(tokens.indexOf(cities[cities.length - 1]) + 1);
  const dongs = after.filter(token => DONG_TOKEN.test(token) && !/(지구|단지|블록|블럭)$/.test(token));
  // 여러 동에 걸친 지구(예: 귤현동·동양동·박촌동 일원)는 한 동을 골라 오해를 주지 않도록 시·군·구로 올린다.
  const dong = new Set(dongs).size === 1 ? dongs[0] : null;
  const head = [province(raw) ? tokens[0] : '', ...cities].filter(Boolean);
  return dong
    ? { query: [...head, dong].join(' '), level: 'dong' as const, name: dong }
    : { query: head.join(' '), level: 'district' as const, name: cities[cities.length - 1] };
}

/**
 * 지도 검색창의 '지도만 옮기기': 정확한 주소가 아니어도(동·도로명·지역·장소 이름) 그 일대로 지도를 옮길 위치를 찾는다.
 * 위치를 확정하지 않으므로 핀·거리 기준으로 쓰지 않는다. 공고 지역을 붙인 주소 → 입력 그대로의 주소 → 장소 이름 순으로 찾는다.
 * 돌려주는 level은 결과 범위에 맞춘 카카오 지도 축소 단계(동 5, 시·군·구 6, 시·도 8, 장소 4).
 */
export async function searchArea(
  maps: KakaoMaps,
  text: unknown,
  regionPrefix = '',
  { timeoutMs = 2500 }: { timeoutMs?: number } = {}
): Promise<{ name: string | undefined; latitude: number; longitude: number; level: number } | null> {
  const value = normalize(text);
  if (!value) return null;
  const geocoder = new maps.services.Geocoder(),
    ok = maps.services.Status.OK;
  const queries = [...new Set([regionPrefix ? `${regionPrefix.trim()} ${value}` : '', value].filter(Boolean))];
  for (const query of queries) {
    const rows = await request(geocoder, 'addressSearch', query, ok, timeoutMs).catch((): KakaoRow[] => []);
    const row = rows.find(coordinates);
    if (!row) continue;
    const region: KakaoAddressPart = row.address || row.road_address || {};
    const level =
      row.address_type === 'REGION' ? (region.region_3depth_name ? 5 : region.region_2depth_name ? 6 : 8) : 4;
    return { name: row.address_name, latitude: Number(row.y), longitude: Number(row.x), level };
  }
  const places = new maps.services.Places();
  const rows = await request(places, 'keywordSearch', queries[0], ok, timeoutMs).catch((): KakaoRow[] => []);
  const place =
    rows.find(coordinates) ||
    (queries.length > 1
      ? (await request(places, 'keywordSearch', value, ok, timeoutMs).catch((): KakaoRow[] => [])).find(coordinates)
      : null);
  return place
    ? { name: place.place_name || place.address_name, latitude: Number(place.y), longitude: Number(place.x), level: 4 }
    : null;
}

// 청약 지역을 살필 때 쓸모 있는 장소만 후보로 둔다(묘·상점 같은 잡음 제외).
// 카카오 분류: 지하철역·학교·어린이집·대형마트·공공기관·병원·관광명소·문화시설. 아파트·주거·교통(기차역·터미널)은 분류 이름으로 고른다.
const PLACE_GROUPS = new Set(['SW8', 'SC4', 'PS3', 'MT1', 'PO3', 'HP8', 'AT4', 'CT1']);
const PLACE_NAMES = /아파트|주거시설|교통,수송|기차역|터미널|공원|산업단지|대학교/;
const PLACE_NOISE = /주차장|주유소|충전소|중개/;
export const usefulPlace = (row: KakaoRow): boolean =>
  !PLACE_NOISE.test(row.category_name || '') &&
  (PLACE_GROUPS.has(row.category_group_code ?? '') || PLACE_NAMES.test(row.category_name || ''));
// 같은 검색어를 다시 입력하면(지우고 다시 쓰기 등) 카카오에 다시 묻지 않는다. 최근 50개만 기억한다.
const suggestCache = new Map<string, AddressSuggestion[]>();
/**
 * 지도 검색창 자동완성의 주소·장소 후보(카카오 주소 검색과 장소 검색). center가 있으면 가까운 장소가 먼저 오도록 한다.
 * 돌려주는 항목: { kind: 'address'|'place', key, label, detail, lat, lng, exact } — exact는 번지·건물번호까지 있는 주소.
 */
/** 자동완성 옵션: 지도 중심(center), 최대 개수, 응답 대기 시간. */
interface SuggestOptions {
  center?: KakaoLatLng | null;
  limit?: number;
  timeoutMs?: number;
}
export async function suggestAddresses(
  maps: KakaoMaps,
  text: unknown,
  { center = null, limit = 5, timeoutMs = 2500 }: SuggestOptions = {}
): Promise<AddressSuggestion[]> {
  const value = normalize(text);
  if (value.length < 2) return [];
  // 장소 순서는 지도 중심에 따라 달라지므로 대략적인 중심(약 10km 격자)까지 키에 넣는다.
  const area = center?.getLat ? `${center.getLat().toFixed(1)},${center.getLng().toFixed(1)}` : '';
  const key = `${value}|${area}`;
  const cached = suggestCache.get(key);
  if (cached) return cached;
  const result = await askSuggestions(maps, value, { center, limit, timeoutMs });
  // 빈 결과(시간 초과일 수도 있음)는 기억하지 않는다. 다시 입력하면 다시 묻는다.
  if (!result.length) return result;
  suggestCache.set(key, result);
  if (suggestCache.size > 50) suggestCache.delete(suggestCache.keys().next().value as string);
  return result;
}
/** 주소 검색(3개)과 장소 검색(15개)을 동시에 묻고, 같은 이름은 한 번만 남겨 limit개로 자른다. 실패·시간 초과는 빈 목록. */
async function askSuggestions(
  maps: KakaoMaps,
  value: string,
  { center, limit, timeoutMs }: Required<SuggestOptions>
): Promise<AddressSuggestion[]> {
  const geocoder = new maps.services.Geocoder(),
    places = new maps.services.Places(),
    ok = maps.services.Status.OK;
  const ask = (service: KakaoSearchService, method: SearchMethod, options: object) =>
    new Promise<KakaoRow[]>(resolve => {
      const timer = setTimeout(() => resolve([]), timeoutMs);
      (service[method] as NonNullable<KakaoSearchService[SearchMethod]>)(
        value,
        (rows, status) => {
          clearTimeout(timer);
          resolve(status === ok ? rows : []);
        },
        options
      );
    });
  // 걸러 낼 몫까지 넉넉히(15개) 받아 쓸모 있는 장소만 남긴다.
  const placeOptions = center ? { location: center, size: 15 } : { size: 15 };
  const [addressRows, placeRows] = await Promise.all([
    ask(geocoder, 'addressSearch', { size: 3 }),
    ask(places, 'keywordSearch', placeOptions),
  ]);
  const seen = new Set<string>(),
    items: AddressSuggestion[] = [];
  addressRows.filter(coordinates).forEach(row => {
    const label = row.address_name as string;
    if (seen.has(label)) return;
    seen.add(label);
    const road = row.road_address?.address_name,
      parcel = row.address?.address_name;
    items.push({
      kind: 'address',
      key: `address:${label}`,
      label,
      detail: road && road !== label ? road : parcel && parcel !== label ? parcel : '주소',
      lat: Number(row.y),
      lng: Number(row.x),
      exact: row.address_type === 'REGION_ADDR' || row.address_type === 'ROAD_ADDR',
    });
  });
  placeRows
    .filter(row => coordinates(row) && usefulPlace(row))
    .forEach(row => {
      const label = row.place_name;
      if (!label || seen.has(label)) return;
      seen.add(label);
      items.push({
        kind: 'place',
        key: `place:${row.id || label}`,
        label,
        detail: row.road_address_name || row.address_name || '',
        lat: Number(row.y),
        lng: Number(row.x),
        exact: false,
      });
    });
  return items.slice(0, limit);
}
