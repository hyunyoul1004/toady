/**
 * 시·도 목록과 시·도(정식 이름) → 실제 시·군·구 이름(일반구 제외). 서버 Regions.java의 ALL·ALIASES·DISTRICTS와 같은 목록이어야 한다(tests/match.test.mjs가 대조).
 * 웹의 지역 판정(regionRules.ts regionOf, 지역별 청약·캘린더 지역 검색·공급지역 체크박스)은 이 파일 하나만 본다.
 * 검색창 자동완성 목록(Citys.js)은 동·지구 이름을 보여 주는 용도이고 지역 판정에는 쓰지 않는다.
 */
/** 정식 이름·줄임말(서버 Regions.ALL과 같은 순서). */
/** 시·도 정식 이름과 줄임말. */
export interface Sido {
  name: string;
  shortName: string;
}
export const SIDOS: Sido[] = (
  [
    ['서울특별시', '서울'],
    ['부산광역시', '부산'],
    ['대구광역시', '대구'],
    ['인천광역시', '인천'],
    ['광주광역시', '광주'],
    ['대전광역시', '대전'],
    ['울산광역시', '울산'],
    ['세종특별자치시', '세종'],
    ['경기도', '경기'],
    ['강원특별자치도', '강원'],
    ['충청북도', '충북'],
    ['충청남도', '충남'],
    ['전북특별자치도', '전북'],
    ['전라남도', '전남'],
    ['경상북도', '경북'],
    ['경상남도', '경남'],
    ['제주특별자치도', '제주'],
  ] as const
).map(([name, shortName]) => ({ name, shortName }));
/** 예전 이름·흔한 표기 → 줄임말(서버 Regions.ALIASES와 같은 목록). '광주시'는 경기 광주시와 헷갈리므로 넣지 않는다. */
export const SIDO_ALIASES: Record<string, string> = {
  서울시: '서울',
  부산시: '부산',
  대구시: '대구',
  인천시: '인천',
  대전시: '대전',
  울산시: '울산',
  세종시: '세종',
  강원도: '강원',
  전라북도: '전북',
  제주도: '제주',
};
const SPACED: Record<string, string> = {
  서울특별시:
    '종로구 중구 용산구 성동구 광진구 동대문구 중랑구 성북구 강북구 도봉구 노원구 은평구 서대문구 마포구 양천구 강서구 구로구 금천구 영등포구 동작구 관악구 서초구 강남구 송파구 강동구',
  부산광역시:
    '중구 서구 동구 영도구 부산진구 동래구 남구 북구 해운대구 사하구 금정구 강서구 연제구 수영구 사상구 기장군',
  대구광역시: '중구 동구 서구 남구 북구 수성구 달서구 달성군 군위군',
  인천광역시: '중구 동구 미추홀구 연수구 남동구 부평구 계양구 서구 강화군 옹진군 영종구 제물포구 검단구 서해구',
  광주광역시: '동구 서구 남구 북구 광산구',
  대전광역시: '동구 중구 서구 유성구 대덕구',
  울산광역시: '중구 남구 동구 북구 울주군',
  세종특별자치시: '',
  경기도:
    '수원시 성남시 의정부시 안양시 부천시 광명시 평택시 동두천시 안산시 고양시 과천시 구리시 남양주시 오산시 시흥시 군포시 의왕시 하남시 용인시 파주시 이천시 안성시 김포시 화성시 광주시 양주시 포천시 여주시 연천군 가평군 양평군',
  강원특별자치도:
    '춘천시 원주시 강릉시 동해시 태백시 속초시 삼척시 홍천군 횡성군 영월군 평창군 정선군 철원군 화천군 양구군 인제군 고성군 양양군',
  충청북도: '청주시 충주시 제천시 보은군 옥천군 영동군 증평군 진천군 괴산군 음성군 단양군',
  충청남도: '천안시 공주시 보령시 아산시 서산시 논산시 계룡시 당진시 금산군 부여군 서천군 청양군 홍성군 예산군 태안군',
  전북특별자치도: '전주시 군산시 익산시 정읍시 남원시 김제시 완주군 진안군 무주군 장수군 임실군 순창군 고창군 부안군',
  전라남도:
    '목포시 여수시 순천시 나주시 광양시 담양군 곡성군 구례군 고흥군 보성군 화순군 장흥군 강진군 해남군 영암군 무안군 함평군 영광군 장성군 완도군 진도군 신안군',
  경상북도:
    '포항시 경주시 김천시 안동시 구미시 영주시 영천시 상주시 문경시 경산시 군위군 의성군 청송군 영양군 영덕군 청도군 고령군 성주군 칠곡군 예천군 봉화군 울진군 울릉군',
  경상남도:
    '창원시 진주시 통영시 사천시 김해시 밀양시 거제시 양산시 의령군 함안군 창녕군 고성군 남해군 하동군 산청군 함양군 거창군 합천군',
  제주특별자치도: '제주시 서귀포시',
};
export const DISTRICTS: Record<string, string[]> = Object.fromEntries(
  Object.entries(SPACED).map(([city, names]) => [city, names ? names.split(' ') : []])
);
/**
 * 행정구역 개편으로 이름이 바뀐 시·군·구: '시·도 예전 이름' → 지금 이름들(서버 Regions.RENAMED와 같은 목록, tests/match.test.mjs가 대조).
 * 카카오 주소 검색은 예전 주소를 넣어도 지금 이름으로 돌려준다(예: '인천 중구 사동 23-4' → '인천 제물포구 사동 23-4').
 */
export const RENAMED_DISTRICTS: Record<string, string[]> = {
  '인천 중구': ['인천 제물포구', '인천 영종구'],
  '인천 동구': ['인천 제물포구'],
  '인천 서구': ['인천 서해구', '인천 검단구'],
  '경북 군위군': ['대구 군위군'],
};
/** 예전 시·군·구의 지금 이름들('인천','중구' → ['인천 제물포구','인천 영종구']). 바뀌지 않았으면 빈 배열. */
export const districtSuccessors = (sidoShort: string, district: string): string[] =>
  RENAMED_DISTRICTS[`${sidoShort} ${district}`] || [];
/** '수원특례시' → '수원시'(서버 Regions.canonical과 같은 규칙). 특례시는 행정구역상 시라서 '시'로 맞춘다. */
export function canonicalDistrict(token: unknown): string {
  const text = String(token ?? '').trim();
  return text.length > 3 && text.endsWith('특례시') ? `${text.slice(0, -3)}시` : text;
}
/** 그 시·도의 실제 시·군·구 이름(특례시 표기 포함)이면 정식 이름, 아니면 null(서버 Regions.district). */
export function districtOf(cityName: string, token: unknown): string | null {
  const text = canonicalDistrict(token);
  return text && (DISTRICTS[cityName] || []).includes(text) ? text : null;
}
/** 그 시·도의 실제 시·군·구 이름인지. */
export const isDistrictOf = (cityName: string, name: unknown): boolean => districtOf(cityName, name) === name;
