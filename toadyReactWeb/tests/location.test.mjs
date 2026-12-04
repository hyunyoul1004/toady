import test from 'node:test';
import assert from 'node:assert/strict';
import {
  areaQuery,
  municipality,
  parcelCandidates,
  resolveLocation,
  searchArea,
  siteCandidate,
  sameRegion,
} from '../src/features/announcement/location/resolveLocation.ts';
import { addressCandidates, addressProvince, addressProvinces } from '../src/features/planner/researchUtils.ts';
function maps(addressRows = [], placeRows = []) {
  const calls = [];
  return {
    calls,
    services: {
      Status: { OK: 'OK' },
      Geocoder: class {
        addressSearch(q, cb) {
          calls.push(['address', q]);
          cb(addressRows, 'OK');
        }
      },
      Places: class {
        keywordSearch(q, cb) {
          calls.push(['place', q]);
          cb(placeRows, 'OK');
        }
      },
    },
  };
}
const row = {
  address_type: 'REGION_ADDR',
  x: '126.7',
  y: '37.7',
  address_name: '경기도 파주시 동패동 400-7',
  address: { address_name: '경기도 파주시 동패동 400-7', b_code: '4148012300', region_3depth_name: '동패동' },
};
test('block-only addresses never resolve to city, station or model-house markers', async () => {
  for (const address of [
    '경기도 구리시 구리갈매역세권 B-1블록',
    '경기도 파주시 파주운정3지구 주상복합 4블록',
    '인천광역시 서구 검단신도시 AA-1BL',
  ]) {
    const sdk = maps([row], [{ place_name: '견본주택', address_name: address, x: '127', y: '37' }]);
    const result = await resolveLocation(sdk, { hssplyAdres: address, houseNm: '테스트 단지' });
    assert.equal(result.status, 'UNRESOLVED');
    // 지번이 없는 주소라 '지번 없음'으로 안내한다(부지가 정해지지 않은 것이 아니다).
    assert.equal(result.parcel, false);
    assert.match(result.label, /지번 없음/);
    // 지번 검색은 하지 않고, 대략 지역(시·군·구 또는 법정동)만 한 번 묻는다. 결과는 확정 위치(latitude)가 아니라 area로만 준다.
    const queries = sdk.calls.filter(x => x[0] === 'address').map(x => x[1]);
    assert.ok(queries.length <= 1 && queries.every(q => !/\d/.test(q)), queries.join());
    assert.equal(result.latitude, undefined);
  }
});
test('new-town names are not municipalities, so a bracketed parcel still resolves', () => {
  const address = '인천광역시 서구 검단신도시 AA21블록 (불로동 123)';
  assert.ok(parcelCandidates(address).includes('인천광역시 서구 불로동 123'));
  assert.equal(sameRegion(address, '인천 서구 불로동 123'), true);
  assert.deepEqual(parcelCandidates('경기도 파주시 운정신도시 A1블록'), [], '지번이 없으면 확정하지 않는다');
});
// 일반구가 있는 시: 괄호 속 지번 앞에 시·도 + 시·군·구 전부를 붙여야 같은 시·군·구 비교를 통과한다(서버 AddressLocatorTest와 같은 사례).
test('bracketed parcels in cities with districts keep every municipality token', () => {
  assert.deepEqual(parcelCandidates('경기도 수원시 영통구 이의동 일원 (이의동 1234)'), [
    '경기도 수원시 영통구 이의동 1234',
  ]);
  assert.deepEqual(parcelCandidates('경기도 고양시 일산동구 식사지구 A1블록 (식사동 123)'), [
    '경기도 고양시 일산동구 식사동 123',
  ]);
  assert.deepEqual(parcelCandidates('경상북도 포항시 북구 신도시 (양덕동 12)'), ['경상북도 포항시 북구 양덕동 12']);
  assert.deepEqual(addressCandidates('경기도 수원시 영통구 이의동 일원 (이의동 1234)'), [
    '이의동 1234',
    '경기도 수원시 영통구 이의동 1234',
    '경기도 수원시 영통구 이의동',
  ]);
  // 용인시 수지구는 '지구'로 끝나도 일반구다. 택지 지구 이름(두 글자 이상 + 지구)·신도시는 여전히 뺀다.
  assert.deepEqual(municipality('경기도 용인시 수지구 풍덕천로 1 (풍덕천동 12-3)'), ['용인시', '수지구']);
  assert.deepEqual(municipality('경기도 하남시 감일지구 B4블록 (감일동 100)'), ['하남시']);
  assert.deepEqual(municipality('경기도 고양시 일산동구 식사지구 A1블록'), ['고양시', '일산동구']);
  assert.deepEqual(municipality('인천광역시 서구 검단신도시 AA13블록'), ['서구']);
  assert.equal(sameRegion('경기도 용인시 수지구 풍덕천로 1 (풍덕천동 12-3)', '경기 용인시 수지구 풍덕천동 12-3'), true);
  assert.equal(
    sameRegion('경기도 용인시 수지구 풍덕천로 1', '경기 용인시 기흥구 풍덕천동 12-3'),
    false,
    '같은 시의 다른 구는 다른 지역이다'
  );
  assert.ok(parcelCandidates('경기도 하남시 감일지구 B4블록 (감일동 100)').includes('경기도 하남시 감일동 100'));
  // 개편 전 이름(인천 중구)도 그대로 지금 이름 결과와 같은 곳으로 본다.
  assert.deepEqual(parcelCandidates('인천광역시 중구 사동 23-4'), ['인천광역시 중구 사동 23-4']);
  assert.equal(sameRegion('인천광역시 중구 영종대로 123 (운서동 12-3)', '인천 영종구 운서동 12-3'), true);
});
test('precise parcel, parentheses and municipality are validated together', async () => {
  const detail = { hssplyAdres: '경기도 파주시 운정3지구 (동패동 400-7번지 일원)', houseNm: '운정 단지' };
  assert.ok(parcelCandidates(detail.hssplyAdres).includes('경기도 파주시 동패동 400-7'));
  const result = await resolveLocation(maps([row]), detail);
  assert.equal(result.status, 'ADDRESS');
  assert.equal(result.bcode, '4148012300');
  const wrongParcel = {
    ...row,
    address_name: '경기도 파주시 동패동 400',
    address: { ...row.address, address_name: '경기도 파주시 동패동 400' },
  };
  const notFound = await resolveLocation(maps([wrongParcel]), detail);
  assert.equal(notFound.status, 'UNRESOLVED');
  // 지번은 있는데 지도에서 같은 지번을 찾지 못했다: '지번 없음'이 아니라 '지번 확인 실패'다.
  assert.equal(notFound.parcel, true);
  assert.match(notFound.label, /지번 확인 실패/);
  const wrongRegion = {
    ...row,
    address_name: '경기도 구리시 갈매동 400-7',
    address: { ...row.address, address_name: '경기도 구리시 갈매동 400-7' },
  };
  assert.equal((await resolveLocation(maps([wrongRegion]), detail)).status, 'UNRESOLVED');
});
test('name matches are unverified candidates and sales offices or wrong blocks are excluded', async () => {
  const address = '경기도 구리시 구리갈매역세권 B-1블록',
    house = '구리갈매역세권 B-1블록 신안인스빌 디센트';
  const place = { place_name: house, address_name: '경기도 구리시 갈매동 100', x: '127.1', y: '37.6' };
  assert.equal(
    (await resolveLocation(maps([], [place]), { hssplyAdres: address, houseNm: house })).status,
    'CANDIDATE'
  );
  assert.equal(siteCandidate({ ...place, place_name: house + ' 견본주택' }, address, house), false);
  assert.equal(siteCandidate({ ...place, place_name: house.replace('B-1', 'B-2') }, address, house), false);
});
test('province aliases match while identically named counties in different provinces are rejected', () => {
  assert.equal(sameRegion('경기도 구리시 갈매동 100', '경기 구리시 갈매동 100'), true);
  assert.equal(sameRegion('강원특별자치도 고성군 간성읍 100', '경남 고성군 고성읍 100'), false);
  assert.equal(sameRegion('부산광역시 중구 중앙대로 100', '부산 중구 중앙대로 100'), true);
  assert.equal(sameRegion('세종특별자치시 한누리대로 100', '세종특별자치시 한누리대로 100'), true);
});

test('지구·블록 주소는 법정동(여러 동이면 시·군·구) 일대만 추정으로 준다', async () => {
  assert.deepEqual(areaQuery('경기도 안산시 단원구 신길동 일원 안산신길2 공공주택지구 내 B-1블록'), {
    query: '경기도 안산시 단원구 신길동',
    level: 'dong',
    name: '신길동',
  });
  assert.deepEqual(areaQuery('경기도 구리시 구리갈매역세권 B-1블록'), {
    query: '경기도 구리시',
    level: 'district',
    name: '구리시',
  });
  assert.deepEqual(
    areaQuery('인천광역시 계양구 귤현동, 동양동, 박촌동 일원 인천계양 공공주택지구'),
    { query: '인천광역시 계양구', level: 'district', name: '계양구' },
    '여러 동에 걸치면 한 동을 고르지 않는다'
  );
  assert.equal(areaQuery('경기'), null);
  const region = {
    address_type: 'REGION',
    x: '126.8',
    y: '37.3',
    address_name: '경기 안산시 단원구 신길동',
    address: {
      address_name: '경기 안산시 단원구 신길동',
      b_code: '4127310500',
      region_1depth_name: '경기',
      region_2depth_name: '안산시 단원구',
      region_3depth_name: '신길동',
    },
  };
  const result = await resolveLocation(maps([region]), {
    hssplyAdres: '경기도 안산시 단원구 신길동 일원 안산신길2 공공주택지구 내 B-1블록',
    houseNm: '',
  });
  assert.equal(result.status, 'UNRESOLVED');
  assert.deepEqual(
    { level: result.area.level, name: result.area.name, bcode: result.area.bcode, dong: result.area.dong },
    { level: 'dong', name: '신길동', bcode: '4127310500', dong: '신길동' }
  );
  const other = {
    ...region,
    address_name: '경기 시흥시 신길동',
    address: { ...region.address, address_name: '경기 시흥시 신길동' },
  };
  assert.equal(
    (await resolveLocation(maps([other]), { hssplyAdres: '경기도 안산시 단원구 신길동 일원 B-1블록', houseNm: '' }))
      .area,
    null,
    '다른 시·군·구의 같은 동 이름은 쓰지 않는다'
  );
});
test('map search moves to a dong, road or place without confirming a location', async () => {
  const dong = {
    address_type: 'REGION',
    x: '126.75',
    y: '37.71',
    address_name: '경기 파주시 운정1동',
    address: { region_1depth_name: '경기', region_2depth_name: '파주시', region_3depth_name: '운정1동' },
  };
  const sdk = maps([dong]);
  const found = await searchArea(sdk, '운정동', '인천 계양구');
  assert.deepEqual(found, { name: '경기 파주시 운정1동', latitude: 37.71, longitude: 126.75, level: 5 });
  // 공고 지역을 붙인 검색어를 먼저 묻는다(같은 이름의 동이 여러 지역에 있을 때 공고 지역이 앞서게).
  assert.equal(sdk.calls[0][1], '인천 계양구 운정동');
  const district = {
    ...dong,
    address_name: '인천 부평구',
    address: { region_1depth_name: '인천', region_2depth_name: '부평구', region_3depth_name: '' },
  };
  assert.equal((await searchArea(maps([district]), '부평구')).level, 6);
  const road = { address_type: 'ROAD', x: '127.05', y: '37.29', address_name: '경기 수원시 영통구 광교중앙로' };
  assert.equal((await searchArea(maps([road]), '광교중앙로')).level, 4);
  // 주소로 못 찾으면 장소 이름으로, 그것도 없으면 null(지도를 옮기지 않는다).
  const place = await searchArea(
    maps([], [{ place_name: '운정역 경의중앙선', address_name: '경기 파주시 와동동', x: '126.74', y: '37.72' }]),
    '운정역'
  );
  assert.equal(place.name, '운정역 경의중앙선');
  assert.equal(await searchArea(maps([], []), '없는곳'), null);
  assert.equal(await searchArea(maps([], []), '  '), null);
});
test('address suggestions mark exact addresses and drop duplicate place names', async () => {
  const { suggestAddresses } = await import('../src/features/announcement/location/resolveLocation.ts');
  const exact = {
    address_type: 'ROAD_ADDR',
    x: '127.03',
    y: '37.5',
    address_name: '서울 강남구 테헤란로 152',
    address: { address_name: '서울 강남구 역삼동 737' },
  };
  const area = { address_type: 'REGION', x: '126.65', y: '37.38', address_name: '인천 연수구 송도동' };
  const places = [
    { id: '1', place_name: '인천 연수구 송도동', category_group_code: 'PO3', address_name: 'x', x: '126.6', y: '37.3' },
    {
      id: '2',
      place_name: '송도한옥마을',
      category_group_code: 'AT4',
      road_address_name: '인천 연수구 테크노파크로 180',
      x: '126.64',
      y: '37.39',
    },
    {
      id: '3',
      place_name: '이씨조상묘',
      category_group_code: '',
      category_name: '',
      address_name: 'y',
      x: '126.6',
      y: '37.3',
    },
  ];
  const items = await suggestAddresses(maps([exact, area], places), '송도');
  // 분류가 없는 장소(묘 등)는 후보에서 뺀다.
  assert.ok(!items.some(item => item.label === '이씨조상묘'));
  assert.deepEqual(
    items.map(item => [item.kind, item.label, item.exact]),
    [
      ['address', '서울 강남구 테헤란로 152', true],
      ['address', '인천 연수구 송도동', false],
      ['place', '송도한옥마을', false],
    ]
  );
  assert.equal(items[0].detail, '서울 강남구 역삼동 737');
  assert.deepEqual(await suggestAddresses(maps([exact]), '송'), [], '한 글자는 묻지 않는다');
});

test('a temporary Kakao search error is a failure to retry, not an unresolved site', async () => {
  const failing = {
    services: {
      Status: { OK: 'OK' },
      Geocoder: class {
        addressSearch(q, cb) {
          cb([], 'ERROR');
        }
      },
      Places: class {
        keywordSearch(q, cb) {
          cb([], 'ERROR');
        }
      },
    },
  };
  await assert.rejects(
    resolveLocation(
      failing,
      { houseNm: '테스트 단지', hssplyAdres: '서울특별시 강남구 역삼동 123-4' },
      { timeoutMs: 200 }
    ),
    /지도/
  );
  const empty = {
    services: {
      Status: { OK: 'OK' },
      Geocoder: class {
        addressSearch(q, cb) {
          cb([], 'ZERO_RESULT');
        }
      },
      Places: class {
        keywordSearch(q, cb) {
          cb([], 'ZERO_RESULT');
        }
      },
    },
  };
  const result = await resolveLocation(
    empty,
    { houseNm: '테스트 단지', hssplyAdres: '서울특별시 강남구 역삼동 123-4' },
    { timeoutMs: 200 }
  );
  assert.notEqual(result.status, 'ADDRESS', '결과 없음은 그대로 찾지 못함으로 판정한다');
});
test('operator-confirmed address is used only when it passes the same parcel and region checks', async () => {
  const detail = {
    hssplyAdres: '경기도 파주시 파주운정3지구 주상복합 4블록',
    houseNm: '블록 단지',
    operatorNotice: { locationAddress: '경기도 파주시 동패동 400-7' },
  };
  const ok = await resolveLocation(maps([row]), detail);
  assert.equal(ok.status, 'ADDRESS');
  assert.equal(ok.label, '운영자 확인 주소 기준 위치');
  assert.equal(ok.bcode, '4148012300');
  // 지도 검색 결과가 확인 주소와 지번이 다르거나 다른 시·군이면 쓰지 않고 공통 판정(지번 없음)으로 간다.
  const wrongParcel = {
    ...row,
    address_name: '경기도 파주시 동패동 401',
    address: { ...row.address, address_name: '경기도 파주시 동패동 401' },
  };
  assert.equal((await resolveLocation(maps([wrongParcel]), detail)).status, 'UNRESOLVED');
  const otherCity = {
    hssplyAdres: '경기도 구리시 갈매역세권 B-1블록',
    houseNm: '블록 단지',
    operatorNotice: { locationAddress: '경기도 파주시 동패동 400-7' },
  };
  assert.equal(
    (await resolveLocation(maps([row]), otherCity)).status,
    'UNRESOLVED',
    '공급 주소와 다른 시·군의 확인 주소는 쓰지 않는다'
  );
});

test('행정구역 개편 전 주소는 카카오가 돌려주는 지금 이름과 같은 곳(서버 AddressLocatorTest와 같은 사례)', async () => {
  assert.equal(sameRegion('인천광역시 중구 사동 23-4번지 일원', '인천 제물포구 사동 23-4'), true);
  assert.equal(sameRegion('인천광역시 중구 운서동 2850', '인천 영종구 운서동 2850'), true);
  assert.equal(sameRegion('인천광역시 동구 송림동 1', '인천 제물포구 송림동 1'), true);
  assert.equal(sameRegion('인천광역시 서구 청라동 1-1', '인천 서해구 청라동 1-1'), true);
  assert.equal(sameRegion('인천광역시 서구 당하동 1093', '인천 검단구 당하동 1093'), true);
  assert.equal(sameRegion('경상북도 군위군 군위읍 동부리 1', '대구 군위군 군위읍 동부리 1'), true);
  assert.equal(sameRegion('인천광역시 중구 사동 23-4', '인천 서해구 사동 23-4'), false);
  assert.equal(sameRegion('서울특별시 중구 중림동 1', '인천 제물포구 중림동 1'), false);
  assert.equal(sameRegion('대구광역시 서구 내당동 1', '인천 서해구 내당동 1'), false);
  assert.equal(
    sameRegion('인천광역시 제물포구 도화동 1', '인천 중구 도화동 1'),
    false,
    '지금 이름 주소는 예전 이름 결과로 확정하지 않는다'
  );
  // e편한세상 동인천 베이프런트 오피스텔(urban/2024950083): 예전 주소인데 정확한 지번이라 확정한다.
  const found = {
    ...row,
    address_name: '인천 제물포구 사동 23-4',
    address: { address_name: '인천 제물포구 사동 23-4', b_code: '2811010100', region_3depth_name: '사동' },
  };
  const result = await resolveLocation(maps([found]), {
    hssplyAdres: '인천광역시 중구 사동 23-4번지 일원',
    houseNm: 'e편한세상 동인천 베이프런트 오피스텔',
  });
  assert.equal(result.status, 'ADDRESS');
});

test('경기 광주시로 시작하는 주소는 광주광역시로 보지 않고, 통합특별시는 서버 AddressLocator와 같게 판정한다', () => {
  assert.equal(addressProvince('광주시 오포읍 신현리 100'), undefined);
  assert.deepEqual(municipality('광주시 오포읍 신현리 100'), ['광주시']);
  assert.equal(sameRegion('광주시 오포읍 신현리 100', '경기 광주시 오포읍 신현리 100'), true);
  assert.equal(sameRegion('광주시 오포읍 신현리 100', '광주 북구 오포읍 100'), false);
  assert.equal(addressProvince('경기도 광주시 오포읍 신현리 100'), '경기');
  assert.equal(addressProvince('광주광역시 북구 운암동 100'), '광주');
  assert.equal(addressProvince('서울시 강남구 역삼동 1'), '서울');
  assert.equal(addressProvince('충청북도 청주시 1'), '충북');
  assert.equal(addressProvince('전남광주통합특별시 북구 운암동 100'), '광주');
  assert.equal(addressProvince('전남광주통합특별시 목포시 옥암동 100'), '전남');
  assert.deepEqual(addressProvinces('전남광주통합특별시 어느지구 A1블록'), ['전남', '광주']);
  assert.equal(addressProvince('전남광주통합특별시 어느지구 A1블록'), undefined);
  assert.deepEqual(municipality('전남광주통합특별시 북구 운암동 100'), ['북구']);
  assert.equal(sameRegion('전남광주통합특별시 북구 운암동 100', '광주 북구 운암동 100'), true);
  assert.equal(sameRegion('광주광역시 북구 운암동 100', '전남광주통합특별시 북구 운암동 100'), true);
  assert.equal(sameRegion('전남광주통합특별시 북구 운암동 100', '전남 목포시 옥암동 100'), false);
  assert.equal(sameRegion('전남광주통합특별시 북구 운암동 100', '대구 북구 운암동 100'), false);
});
