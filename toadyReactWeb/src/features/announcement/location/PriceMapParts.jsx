/**
 * 위치 탭 '주변 실거래가' 지도 둘레의 화면 조각들(지도 자체는 components/kakao/Kakaomap.jsx가 그린다).
 * - PriceMapFilters: 지도 위 필터 줄 / PriceMapStatus: 지도 아래 상태 줄·범례
 * - ComplexPanel: 고른 실거래 단지 / SalePanel: 이 공고·다른 분양 공고의 분양가와 주변 시세
 * - ComplexList: 단지 목록 / PriceModeToggle: 거래가·평당가 전환 / NearbySummary: 가까운 역·학교·마트
 * 데이터와 필터 상태는 usePriceMap이 들고 있고, 여기서는 받은 값을 보여 주고 setFilters·onSelect로 돌려준다.
 */
import { useEffect, useState } from 'react';
import {
  Alert,
  Box,
  Button,
  IconButton,
  MenuItem,
  Paper,
  Popover,
  Slider,
  Stack,
  TextField,
  Typography,
} from '@mui/material';
import KeyboardArrowDownRounded from '@mui/icons-material/KeyboardArrowDownRounded';
import RefreshRounded from '@mui/icons-material/RefreshRounded';
import SyncAltRounded from '@mui/icons-material/SyncAltRounded';
import CheckCircleOutlineRounded from '@mui/icons-material/CheckCircleOutlineRounded';
import CloseRounded from '@mui/icons-material/CloseRounded';
import { distanceMeters as distanceMetersSafe } from './priceMapRules';
import {
  AGE_BANDS,
  AREA_MARKS_PYEONG,
  AREA_RANGE,
  DEFAULT_FILTERS,
  PRICE_RANGE,
  areaRangeText,
  areaText,
  isAreaFiltered,
  isPriceFiltered,
  mapSummary,
  moveInText,
  saleStatusLabel,
  SUPPLY_RATIO,
  outsideText,
  priceRangeText,
  PYEONG_HINT,
  rangePrice,
  PRICE_MODES,
  SORTS,
  ageTone,
  distanceText,
  fullPrice,
  monthLabel,
  monthPrice,
  measureText,
  perPyeong,
  unitAreaLabel,
  shortPrice,
  nearbyText,
  NEARBY_KIND,
  groupSaleUnits,
  saleGroupText,
} from './priceMapRules';
import { usePriceGapFor } from '@/features/match/usePriceGap';
import { LAND_LEASE_TEXT, gapRows, gapText, gapTone } from '@/features/match/priceGapRules';
import { useHistoryOverlay } from '@/hooks/useHistoryOverlay';
import './priceMap.css';

/** 범위 팝업의 히스토리 레이어 이름(상세 탭을 바꿀 때 Main이 위치 탭 레이어로 함께 걷어 낸다). */
export const PRICE_RANGE_LAYER = 'price-map-range-price';
export const AREA_RANGE_LAYER = 'price-map-range-area';

// 드롭다운으로 고르는 필터 목록(지금은 준공 연식 하나). 면적·가격은 범위 슬라이더(RangeFilter)를 쓴다.
const SELECTS = [{ key: 'age', label: '준공 연식', options: AGE_BANDS }];
/** 평당 가격 글자(면적 단위에 맞춘다). */
const perLabel = unit => (unit === 'pyeong' ? '평당' : '3.3㎡당');
/** 면적 줄 머리글: ㎡면 전용, 평이면 추정 공급 평형. */
const areaHead = unit => (unit === 'pyeong' ? '평형(추정)' : '전용');

/** 지도 위 필터 줄: 기간(서버에서 다시 받음)·면적·가격대·연식·가격 표시. 휴대폰에서는 가로로 밀어 본다. 검색은 MapSearch 하나로 한다. */
export function PriceMapFilters({ filters, setFilters, areaDefault = null }) {
  // 면적의 기준값은 이 공고 주택형 범위(areaDefault)다. 그 범위면 '바뀐 조건'으로 보지 않는다.
  const area = areaDefault || { areaMin: AREA_RANGE.min, areaMax: AREA_RANGE.max };
  const areaChanged = filters.areaMin !== area.areaMin || filters.areaMax !== area.areaMax;
  const changed =
    SELECTS.some(({ key }) => filters[key] !== DEFAULT_FILTERS[key]) || areaChanged || isPriceFiltered(filters);
  return (
    <Box className="price-map-filters">
      <Box className="price-map-filter-row" role="group" aria-label="주변 실거래가 필터">
        <PriceFilter filters={filters} setFilters={setFilters} />
        <AreaFilter filters={filters} setFilters={setFilters} areaDefault={areaDefault} />
        {SELECTS.map(({ key, label, options }) => (
          <TextField
            key={key}
            select
            size="small"
            label={label}
            value={filters[key]}
            onChange={event => setFilters({ [key]: event.target.value })}
            className={filters[key] !== DEFAULT_FILTERS[key] ? 'is-active' : ''}
            SelectProps={{ MenuProps: { disableScrollLock: true } }}
          >
            {options.map(option => (
              <MenuItem key={option.value} value={option.value}>
                {option.label}
              </MenuItem>
            ))}
          </TextField>
        ))}
        {changed && (
          <Button
            size="small"
            onClick={() =>
              setFilters({ ...DEFAULT_FILTERS, ...area, unit: filters.unit, mode: filters.mode, query: filters.query })
            }
            sx={{ flexShrink: 0 }}
          >
            초기화
          </Button>
        )}
      </Box>
    </Box>
  );
}

/**
 * 범위 필터 공통(네이버 부동산 방식): 단추에 지금 범위를 보여 주고, 누르면 양쪽 손잡이 슬라이더로 최소·최대를 고른다.
 * 손을 뗄 때 적용한다(끌고 있는 동안은 글자만 바뀐다).
 */
function RangeFilter({
  overlayId,
  title,
  buttonText,
  active,
  range,
  value,
  onCommit,
  onReset,
  valueText,
  markLabel,
  extra,
  note,
  label,
}) {
  // 범위 팝업은 히스토리 한 단계로 연다: 휴대폰 뒤로가기로 팝업만 닫히고(상세가 닫히지 않음), 앞으로가기로 다시 열린다.
  const [openLayer, setOpenLayer] = useHistoryOverlay(overlayId);
  const open = Boolean(openLayer);
  // 기준 단추는 상태 ref로 잡아, 앞으로가기·새로고침으로 열린 채 복원될 때도 단추가 그려지자마자 붙인다.
  const [anchor, setAnchor] = useState(null);
  // draft는 끄는 동안의 임시 값이다. 손을 뗄 때만 onCommit으로 실제 필터를 바꿔, 끄는 동안 지도가 매번 다시 걸러지지 않게 한다.
  const [draft, setDraft] = useState(value);
  // 바깥 값(초기화 등)이 바뀌면 임시 값도 맞춘다. 배열 value는 렌더마다 새로 만들어지므로 두 숫자를 의존성으로 쓴다.
  useEffect(() => {
    setDraft(value);
  }, [value[0], value[1]]);
  // 닫기는 히스토리 한 칸 뒤로가기와 같다(useHistoryOverlay가 처리). 이미 닫혔으면 아무것도 하지 않는다.
  const close = () => {
    if (open) setOpenLayer(null);
  };
  return (
    <>
      <button
        type="button"
        ref={setAnchor}
        className={`price-map-area-button${active ? ' is-active' : ''}`}
        aria-haspopup="dialog"
        aria-expanded={open}
        onClick={() => setOpenLayer(true)}
      >
        <span>{buttonText}</span>
        <KeyboardArrowDownRounded fontSize="small" />
      </button>
      <Popover
        open={open && Boolean(anchor)}
        anchorEl={anchor}
        onClose={close}
        anchorOrigin={{ vertical: 'bottom', horizontal: 'left' }}
        disableScrollLock
        slotProps={{ paper: { className: 'price-map-area-popover', role: 'dialog', 'aria-label': title } }}
      >
        <Typography component="h4" sx={{ m: 0, fontSize: 16, fontWeight: 800 }}>
          {title}
        </Typography>
        <Box sx={{ display: 'flex', alignItems: 'center', gap: 1, mt: 1.5 }}>
          <Typography className="price-map-area-value">
            {label && <span className="price-map-range-label">{label}</span>}
            {valueText(draft)}
          </Typography>
          {extra}
          <IconButton
            size="small"
            sx={{ ml: 'auto', border: '1px solid #e2e8f0' }}
            aria-label={`${title} 초기화`}
            onClick={onReset}
          >
            <RefreshRounded fontSize="small" />
          </IconButton>
        </Box>
        <Box sx={{ px: 1.25, mt: 2 }}>
          <Slider
            value={draft}
            min={range.min}
            max={range.max}
            step={range.step || 1}
            disableSwap
            onChange={(_, next) => setDraft(next)}
            onChangeCommitted={(_, next) => onCommit(next)}
            marks={range.marks.map(mark => ({ value: mark, label: markLabel(mark) }))}
            getAriaValueText={markLabel}
            getAriaLabel={index => (index === 0 ? `최소 ${title}` : `최대 ${title}`)}
            valueLabelDisplay="auto"
            valueLabelFormat={markLabel}
            className="price-map-area-slider"
          />
        </Box>
        {note}
      </Popover>
    </>
  );
}

/** 매매가 범위: 단지의 대표 거래(고른 면적에서 거래가 가장 많은 면적의 최근 거래) 금액 기준. */
function PriceFilter({ filters, setFilters }) {
  const active = isPriceFiltered(filters);
  const markLabel = value =>
    value <= PRICE_RANGE.min ? '최소' : value >= PRICE_RANGE.max ? '최대' : rangePrice(value);
  return (
    <RangeFilter
      overlayId={PRICE_RANGE_LAYER}
      title="가격"
      label="매매가 "
      buttonText={active ? `매매가 ${priceRangeText(filters)}` : '매매가'}
      active={active}
      range={PRICE_RANGE}
      value={[filters.priceMin, filters.priceMax]}
      onCommit={([priceMin, priceMax]) => setFilters({ priceMin, priceMax })}
      onReset={() => setFilters({ priceMin: PRICE_RANGE.min, priceMax: PRICE_RANGE.max })}
      valueText={([priceMin, priceMax]) => {
        const text = priceRangeText({ priceMin, priceMax });
        return text === '전체' ? '전체' : text;
      }}
      markLabel={markLabel}
      note={<Typography className="price-map-area-note">최근 신고된 매매 실거래가 기준이에요(호가 아님).</Typography>}
    />
  );
}

/** 면적 범위: ㎡/평 전환을 함께 둔다. 값은 전용 ㎡로 저장하고, 평 단위는 추정 공급 평형으로 보여 준다. */
function AreaFilter({ filters, setFilters, areaDefault = null }) {
  const isDefault =
    areaDefault &&
    isAreaFiltered(areaDefault) &&
    filters.areaMin === areaDefault.areaMin &&
    filters.areaMax === areaDefault.areaMax;
  const unit = filters.unit;
  const active = isAreaFiltered(filters);
  const markLabel = value =>
    value <= AREA_RANGE.min ? '최소' : value >= AREA_RANGE.max ? '최대' : areaText(value, unit);
  return (
    <RangeFilter
      overlayId={AREA_RANGE_LAYER}
      title="면적"
      buttonText={active ? areaRangeText(filters, unit) : '면적'}
      active={active}
      range={unit === 'pyeong' ? { ...AREA_RANGE, marks: AREA_MARKS_PYEONG } : AREA_RANGE}
      value={[filters.areaMin, filters.areaMax]}
      onCommit={([areaMin, areaMax]) => setFilters({ areaMin, areaMax })}
      // 필터 줄의 '초기화'와 같게 이 공고 주택형 범위로 돌린다(공고 정보가 없으면 전체).
      onReset={() =>
        setFilters(
          areaDefault
            ? { areaMin: areaDefault.areaMin, areaMax: areaDefault.areaMax }
            : { areaMin: AREA_RANGE.min, areaMax: AREA_RANGE.max }
        )
      }
      valueText={([areaMin, areaMax]) => {
        const text = areaRangeText({ areaMin, areaMax }, unit);
        return text === '전체' ? '전체 면적' : text;
      }}
      markLabel={markLabel}
      extra={
        <button
          type="button"
          className="price-map-unit-toggle"
          onClick={() => setFilters({ unit: unit === 'pyeong' ? 'm2' : 'pyeong' })}
          aria-label={unit === 'pyeong' ? '전용 ㎡로 보기' : '공급 평형으로 보기'}
        >
          <SyncAltRounded fontSize="inherit" />
          {unit === 'pyeong' ? '㎡' : '평형'}
        </button>
      }
      note={
        <>
          <Typography className="price-map-area-note">
            <CheckCircleOutlineRounded fontSize="inherit" />
            {unit === 'pyeong' ? '공급 평형(추정) 기준으로 찾기' : '전용면적 기준으로 찾기'}
          </Typography>
          {unit === 'pyeong' && <Typography className="price-map-area-note is-hint">{PYEONG_HINT}</Typography>}
          {isDefault && (
            <Typography className="price-map-area-note is-hint">
              이 공고 주택형에 맞춘 범위예요. 바꾸면 이 공고에서만 기억해요.
            </Typography>
          )}
        </>
      }
    />
  );
}

/**
 * 지도 아래 상태 줄과 범례.
 * ① 실거래 받는 중 → ② 단지 좌표 확인 중(pending) → 부분 기간(partial) 순으로 진행 상황을 알리고,
 * 지도에 놓지 못한 단지·분양 공고(위치 미확인)가 몇 곳인지 따로 적는다.
 */
export function PriceMapStatus({
  grouping = 'single',
  approx = false,
  nearby = false,
  query,
  rows,
  outside = [],
  sales = [],
  unlocatedSales = [],
  onOpenSale,
  filters,
  pending = 0,
  districtCount = 1,
  loadingOthers = false,
  zoomedOut = false,
  grouped = '',
}) {
  const data = query.data;
  const summary = mapSummary(rows, outside);
  return (
    <Box className="price-map-status">
      <Typography variant="body2" sx={{ fontWeight: 700 }}>
        {query.isLoading
          ? '① 국토교통부 실거래를 받는 중이에요… (처음 보는 지역은 10초쯤 걸릴 수 있어요)'
          : data?.status === 'READY'
            ? `조건에 맞는 단지 ${summary.matched.toLocaleString('ko-KR')}곳${summary.outside ? ` · 조건 밖 ${summary.outside.toLocaleString('ko-KR')}곳` : ''}`
            : ''}
        {query.isFetching && !query.isLoading && (
          <Typography component="span" variant="caption" color="text.secondary">
            {' '}
            · 갱신 중
          </Typography>
        )}
      </Typography>
      {districtCount > 1 && (
        <Typography variant="caption" color="text.secondary">
          지도에 보이는 시·군·구 {districtCount}곳의 거래를 함께 보여 줘요.
          {loadingOthers ? ' 옮긴 지역을 불러오는 중…' : ''}
        </Typography>
      )}
      {grouped && (
        <Typography variant="caption" color="text.secondary">
          지도를 넓게 봐서 {grouped === 'district' ? '시·군·구' : '법정동'}별로 묶어 보여 줘요(가격은 묶음 안 단지 대표
          가격의 중간값). 묶음을 누르면 확대돼요. 분양 공고는 따로 표시해요.
        </Typography>
      )}
      {zoomedOut && (
        <Typography variant="caption" color="text.secondary">
          지도를 확대하면 옮긴 지역의 가격도 불러와요.
        </Typography>
      )}
      {summary.unplaced - pending > 0 && (
        <Typography variant="caption" color="text.secondary">
          조건에 맞는 단지 중 {(summary.unplaced - pending).toLocaleString('ko-KR')}곳은 지번으로 위치를 확정하지 못해
          지도에는 없고 아래 목록에만 있어요.
        </Typography>
      )}
      {summary.outside > 0 && (
        <Typography variant="caption" color="text.secondary">
          회색 점은 최근 거래는 있지만 고른 조건(면적·연식·가격)에 맞는 거래가 없는 단지예요. 누르면 그 단지의 면적별
          거래를 볼 수 있어요.
        </Typography>
      )}
      {pending > 0 && (
        <Typography variant="caption" color="text.secondary">
          ② 단지 {pending}곳의 지도 위치를 확인하고 있어요(공고와 같은 동부터). 잠시 뒤 지도에 더 표시돼요.
        </Typography>
      )}
      {data?.partial && (
        <Typography variant="caption" color="text.secondary">
          받은 기간의 거래부터 먼저 보여 드려요. 나머지 기간(최대 3년)을 이어서 받는 중이에요.
        </Typography>
      )}
      <Box className="price-map-legend" aria-hidden="true">
        <span>
          <i className="tone-new" />
          준공 5년 이내
        </span>
        <span>
          <i className="tone-mid" />
          10년 이내
        </span>
        <span>
          <i className="tone-old" />그 이상
        </span>
        <span>
          <i className="tone-site" />이 공고
        </span>
        {sales.some(sale => sale.status !== 'DONE') && (
          <span>
            <i className="tone-sale-open" />
            접수 중·예정
          </span>
        )}
        {sales.some(sale => sale.status === 'DONE') && (
          <span>
            <i className="tone-sale-done" />
            접수 종료(입주 전)
          </span>
        )}
        {summary.outside > 0 && grouping === 'single' && (
          <span>
            <i className="tone-outside" />
            조건 밖
          </span>
        )}
        {grouping !== 'single' && (
          <span>
            <i className="tone-group" />
            {grouping === 'district' ? '시·군·구' : '법정동'} 묶음(단지 수·가격 중간값)
          </span>
        )}
        {approx && (
          <span>
            <i className="tone-approx" />
            주소 일대(추정)
          </span>
        )}
        {nearby && (
          <span>
            <i className="tone-place" />
            가까운 역·초·마트
          </span>
        )}
      </Box>
      {unlocatedSales.length > 0 && (
        <Box className="price-map-unlocated">
          <Typography variant="caption" color="text.secondary" component="p" sx={{ m: 0 }}>
            지번이 확인되지 않아 지도에 놓지 않은 분양 공고 {unlocatedSales.length}곳(지구·블록 주소는 지번이 없어
            정확한 위치를 찾을 수 없어요):
          </Typography>
          <Box component="ul">
            {unlocatedSales.slice(0, 12).map(item => (
              <li key={item.id}>
                <button type="button" onClick={() => onOpenSale?.(item.id)}>
                  <span className="pm-sale-tag is-small">{saleStatusLabel(item.status)}</span>
                  {item.houseNm}
                </button>
              </li>
            ))}
          </Box>
        </Box>
      )}
      <Typography variant="caption" color="text.secondary" component="p" sx={{ m: 0 }}>
        가격은 단지별 마지막 거래가 있었던 달의 평균 거래가예요(국토교통부 매매 실거래 신고
        {data?.fromMonth ? `, ${data.fromMonth.replace('-', '.')}~${data.toMonth.replace('-', '.')}` : ''}, 계약일 기준,
        해제 거래 제외, 호가 아님). 1년 넘게 거래가 없던 단지는 색을 빼서 표시하고 그 달을 적어요.
        {filters.mode === 'pyeong' || filters.unit === 'pyeong'
          ? ` 평형은 전용면적×${SUPPLY_RATIO}로 추정한 공급 평형이에요(실제와 1~2평 다를 수 있어요). 평당 가격은 전용면적 3.3㎡당이에요.`
          : ''}
      </Typography>
    </Box>
  );
}

/** 공급 위치를 확정하지 못한 공고 등, 지도 가격을 보여 줄 수 없을 때의 안내. */
export function PriceMapUnavailable({ reason }) {
  return (
    <Alert severity="info" sx={{ mt: 1.5 }}>
      {reason}
    </Alert>
  );
}

/** 선택한 단지: 면적별 최근 거래·중간값과 최근 거래 목록, 같은 면적 구간의 이 공고 분양가. */
export function ComplexPanel({ row, onClose, supply, unit = 'm2' }) {
  // 고른 단지가 없으면 아무것도 그리지 않는다. (이 return 앞에 훅이 없어 일찍 끝내도 괜찮다.)
  if (!row) return null;
  const tone = ageTone(row.buildYear);
  return (
    <Paper variant="outlined" className="price-map-panel" aria-label={`${row.name} 실거래`}>
      <Box sx={{ display: 'flex', justifyContent: 'space-between', alignItems: 'flex-start', gap: 1 }}>
        <Box sx={{ minWidth: 0 }}>
          <Typography component="h4" sx={{ m: 0, fontSize: 17, fontWeight: 800, overflowWrap: 'anywhere' }}>
            {row.name}
          </Typography>
          <Typography variant="caption" color="text.secondary">
            {[
              row.dong + (row.jibun ? ` ${row.jibun}` : ''),
              row.buildYear ? `${row.buildYear}년 준공` : '',
              distanceText(row.distance) && `공고 위치에서 직선 ${distanceText(row.distance)}`,
            ]
              .filter(Boolean)
              .join(' · ')}
          </Typography>
        </Box>
        <IconButton size="small" aria-label="단지 정보 닫기" onClick={onClose}>
          <CloseRounded fontSize="small" />
        </IconButton>
      </Box>
      {row.reason && (
        <Typography variant="caption" color="text.secondary" component="p" sx={{ mt: 0.5 }}>
          지금 조건에 맞는 거래가 없어요({outsideText(row, unit)}).
        </Typography>
      )}
      {!Number.isFinite(row.lat) && (
        <Typography variant="caption" color="text.secondary" component="p" sx={{ mt: 0.5 }}>
          지번으로 위치를 확정하지 못해 지도에는 표시하지 않았어요.
        </Typography>
      )}
      {supply && (
        <Box className="price-map-compare">
          <span>이 공고 분양가 ({unitAreaLabel(supply, unit).main})</span>
          <b>{fullPrice(supply.amount)}</b>
        </Box>
      )}
      <Box className="price-map-areas" role="table" aria-label="면적별 실거래">
        <div role="row" className="price-map-areas-head">
          <span role="columnheader">{areaHead(unit)}</span>
          <span role="columnheader">마지막 거래월 평균</span>
          <span role="columnheader">1년 중간값</span>
          <span role="columnheader">건수</span>
        </div>
        {row.areas.map(item => (
          <div role="row" key={item.area} className={row.rep?.area === item.area ? 'is-rep' : ''}>
            <span role="cell">{areaText(item.area, unit)}</span>
            <span role="cell">
              <b>{shortPrice(monthPrice(item))}</b>
              <small>
                {monthLabel(item.month || item.latestDate.slice(0, 7))} {item.monthCount || 1}건 평균
              </small>
            </span>
            <span role="cell">
              {shortPrice(item.median)}
              <small>
                {perLabel(unit)} {shortPrice(perPyeong(item.median, item.area))}
              </small>
            </span>
            <span role="cell">{item.count}건</span>
          </div>
        ))}
      </Box>
      <Typography variant="caption" color="text.secondary" component="p" sx={{ mt: 1.5, mb: 0.5, fontWeight: 700 }}>
        최근 거래 {row.recent.length}건
      </Typography>
      <Box component="ul" className="price-map-recent">
        {row.recent.map((trade, index) => (
          <li key={index}>
            <span>{trade.date.slice(2).replaceAll('-', '.')}</span>
            <span>
              {unit === 'pyeong' ? areaText(trade.area, unit) : `${Number(trade.area).toFixed(1)}㎡`} · {trade.floor}층
            </span>
            <b>{fullPrice(trade.amount)}</b>
          </li>
        ))}
      </Box>
      {tone === 'new' && (
        <Typography variant="caption" color="text.secondary">
          준공 5년 이내 단지예요.
        </Typography>
      )}
    </Paper>
  );
}

/** 지도 아래 단지 목록(필터·정렬 적용). 누르면 지도에서 그 단지를 고른다. */
/** compact: 전체 화면 패널처럼 위에 제목이 이미 있는 곳에서는 제목을 빼고 여백을 줄인다. */
export function ComplexList({ rows, filters, setFilters, selectedKey, onSelect, compact = false }) {
  // 처음엔 20곳만 그리고 '더 보기'로 20곳씩 늘린다(단지가 수백 곳이어도 첫 화면이 느려지지 않게).
  const [limit, setLimit] = useState(20);
  if (!rows.length)
    return compact ? (
      <Typography variant="body2" color="text.secondary" sx={{ py: 2 }}>
        조건에 맞는 단지가 없어요. 필터를 넓히거나 지도를 옮겨 보세요.
      </Typography>
    ) : null;
  return (
    <Box sx={{ mt: compact ? 0 : 2 }}>
      <Stack direction="row" justifyContent={compact ? 'flex-end' : 'space-between'} alignItems="center" sx={{ mb: 1 }}>
        {!compact && (
          <Typography component="h4" sx={{ m: 0, fontSize: 15, fontWeight: 800 }}>
            단지 목록
          </Typography>
        )}
        <TextField
          select
          size="small"
          value={filters.sort}
          onChange={event => setFilters({ sort: event.target.value })}
          inputProps={{ 'aria-label': '단지 목록 정렬' }}
          SelectProps={{ MenuProps: { disableScrollLock: true } }}
          sx={{ minWidth: 132 }}
        >
          {SORTS.map(option => (
            <MenuItem key={option.value} value={option.value}>
              {option.label}
            </MenuItem>
          ))}
        </TextField>
      </Stack>
      <Box component="ul" className="price-map-list">
        {rows.slice(0, limit).map(row => (
          <li key={row.key}>
            <button
              type="button"
              className={row.key === selectedKey ? 'is-selected' : ''}
              onClick={() => onSelect(row)}
            >
              <span className="price-map-list-name">
                <i className={`tone-${ageTone(row.buildYear)}`} />
                {row.name}
              </span>
              <span className="price-map-list-meta">
                {[
                  row.dong,
                  row.buildYear && `${row.buildYear}년`,
                  distanceText(row.distance) && `직선 ${distanceText(row.distance)}`,
                  `${row.rep.count}건`,
                ]
                  .filter(Boolean)
                  .join(' · ')}
              </span>
              <span className="price-map-list-price">
                <b>{filters.mode === 'pyeong' ? shortPrice(row.rep.pyeong) : shortPrice(row.rep.latest)}</b>
                <small>
                  {filters.mode === 'pyeong'
                    ? perLabel(filters.unit)
                    : `${areaText(row.rep.area, filters.unit)} · ${monthLabel(row.rep.month)} ${row.rep.monthCount}건 평균`}
                </small>
              </span>
            </button>
          </li>
        ))}
      </Box>
      {rows.length > limit && (
        <Button fullWidth onClick={() => setLimit(value => value + 20)}>
          더 보기 ({(rows.length - limit).toLocaleString('ko-KR')}곳 남음)
        </Button>
      )}
    </Box>
  );
}

/**
 * 분양 공고 정보(지도에서 아무 단지도 고르지 않았을 때의 '이 공고', 또는 지도에서 고른 다른 분양 공고).
 * 주변 시세는 상세 탭 '분양가 vs 주변 시세'와 같은 조회·같은 규칙(gapRows)을 쓴다: 최근 6개월, 같은 면적(전용 ±5㎡),
 * 같은 동(적으면 같은 시·군·구), 준공 10년 이내 거래가 3건 이상이면 신축 기준, 가운데 절반 범위.
 * siteComplex: 이 공고와 같은 필지의 실거래 단지(무순위·잔여세대처럼 이미 지어진 단지).
 */
export function SalePanel({
  detail,
  precise = null,
  unit: areaUnit = 'm2',
  sale = null,
  siteStatus = null,
  siteComplex = null,
  origin,
  onOpen,
  onClose,
  onSelectComplex,
  panelRef,
}) {
  const rawUnits = sale
    ? (sale.units || []).map(unit => ({
        ...unit,
        area: Number(unit.area),
        supplyArea: unit.supplyArea == null ? null : Number(unit.supplyArea),
      }))
    : detail.unitPrices || [];
  // 이름 앞에 '이 공고' 꼬리표가 따로 붙으므로, 이름이 없을 때 같은 말을 한 번 더 쓰지 않는다.
  const name = sale ? sale.houseNm || '분양 단지' : detail.houseNm || '분양 단지';
  const target = sale ? (sale.bcode ? { bcode: sale.bcode, dong: sale.dong } : null) : precise;
  // 주변 시세 비교는 features/match/usePriceGap의 조회를 그대로 쓴다(상세 탭과 같은 숫자가 나오게).
  // target이 null(지번 없음)이면 비교하지 않는다.
  const gap = usePriceGapFor(rawUnits, target, name);
  const units = gap.units;
  const rows = gap.ready ? gapRows(units, gap.data.areas, 'auto') : [];
  const groups = groupSaleUnits(units);
  // 비교 칸을 아예 두지 않는 경우: 토지임대부, 지번 없음(지구·블록 주소)·위치 없음.
  const noCompare = gap.landLease
    ? LAND_LEASE_TEXT
    : !target
      ? '공고 주소로 정확한 위치를 확인하지 못해(지구·블록 주소 등) 주변 시세와 비교하지 않아요. 지도는 주소 일대를 참고로만 보여 줘요.'
      : '';
  const status = sale ? sale.status : siteStatus;
  const period =
    sale && sale.start
      ? [
          `접수 ${sale.start.replaceAll('-', '.')}${sale.end && sale.end !== sale.start ? ` ~ ${sale.end.slice(5).replaceAll('-', '.')}` : ''}`,
          moveInText(sale.moveIn),
        ]
          .filter(Boolean)
          .join(' · ')
      : '';
  const distance = sale ? distanceText(distanceMetersSafe(origin, sale)) : '';
  const siteAreas = siteComplex ? [...(siteComplex.areas || [])].sort((a, b) => b.count - a.count).slice(0, 3) : [];
  return (
    <Paper
      variant="outlined"
      ref={panelRef}
      className={`price-map-panel is-sale${sale ? ' is-other' : ''}`}
      aria-label={`${name} 분양가`}
    >
      <Box sx={{ display: 'flex', justifyContent: 'space-between', alignItems: 'flex-start', gap: 1 }}>
        <Typography component="h4" sx={{ m: 0, fontSize: 17, fontWeight: 800, overflowWrap: 'anywhere' }}>
          {!sale && <span className="pm-sale-tag">이 공고</span>}
          {status && (
            <span className={`pm-sale-tag${status === 'DONE' ? ' is-done' : ''}${sale ? '' : ' is-status'}`}>
              {saleStatusLabel(status)}
            </span>
          )}
          {name}
        </Typography>
        {sale && (
          <IconButton size="small" aria-label="청약 단지 정보 닫기" onClick={onClose}>
            <CloseRounded fontSize="small" />
          </IconButton>
        )}
      </Box>
      <Typography variant="caption" color="text.secondary">
        {sale
          ? [period, distance && `이 공고 위치에서 직선 ${distance}`].filter(Boolean).join(' · ')
          : '지도에서 다른 단지를 누르면 그 단지의 실거래를 보여 드려요.'}
      </Typography>
      {sale && (
        <Button
          size="small"
          variant="contained"
          disableElevation
          onClick={() => onOpen(sale)}
          sx={{ display: 'flex', mt: 1 }}
        >
          이 단지 공고 자세히 보기
        </Button>
      )}
      {siteAreas.length > 0 && (
        <Box className="price-map-site-trades">
          <Typography variant="caption" component="p" sx={{ m: 0, fontWeight: 800 }}>
            이 단지 최근 실거래(같은 지번)
          </Typography>
          {siteAreas.map(item => (
            <span key={item.area}>
              {areaText(item.area, areaUnit)} <b>{shortPrice(monthPrice(item))}</b>{' '}
              <small>
                {monthLabel(item.month || String(item.latestDate || '').slice(0, 7))} {item.monthCount || 1}건 평균
              </small>
            </span>
          ))}
          {onSelectComplex && (
            <Button size="small" onClick={() => onSelectComplex(siteComplex)}>
              거래 자세히
            </Button>
          )}
        </Box>
      )}
      {noCompare && units.length > 0 && (
        <Typography className="price-map-sale-note" variant="caption" component="p">
          {noCompare}
        </Typography>
      )}
      {units.length ? (
        <>
          <Box
            className={`price-map-areas is-sale${noCompare ? ' is-plain' : ''}`}
            role="table"
            aria-label="주택형별 분양가와 주변 시세"
          >
            <div role="row" className="price-map-areas-head">
              <span role="columnheader">주택형</span>
              <span role="columnheader">분양가(최고)</span>
              {!noCompare && <span role="columnheader">주변 시세</span>}
            </div>
            {groups.map(group => {
              const text = saleGroupText(group, areaUnit);
              const row = rows.find(item => item.area === group.area);
              return (
                <div role="row" key={group.area}>
                  <span role="cell">
                    {text.main}
                    {text.sub && <small>{text.sub}</small>}
                  </span>
                  <span role="cell">
                    <b>{text.price}</b>
                    <small>{text.per}</small>
                  </span>
                  {!noCompare && (
                    <span role="cell">
                      <small className="pm-cell-label" aria-hidden="true">
                        주변 시세
                      </small>
                      {gap.loading ? (
                        <small>불러오는 중…</small>
                      ) : gap.failed ? (
                        <small>불러오지 못했어요</small>
                      ) : row ? (
                        <>
                          {shortPrice(row.q1)}
                          {row.q1 !== row.q3 ? `~${shortPrice(row.q3)}` : ''}
                          <small>
                            {row.basis === 'new' ? '신축' : '전체 연식'} {row.basisCount}건 ·{' '}
                            {row.scope === 'DONG' ? gap.precise?.dong || '같은 동' : '같은 시·군·구'}
                          </small>
                          <small className={`pm-gap is-${gapTone(row)}`}>{gapText(row)}</small>
                        </>
                      ) : (
                        <small>비교할 거래 부족</small>
                      )}
                    </span>
                  )}
                </div>
              );
            })}
          </Box>
          {gap.failed && (
            <Button size="small" onClick={() => gap.retry()} sx={{ mt: 0.5 }}>
              주변 시세 다시 불러오기
            </Button>
          )}
          <Typography variant="caption" color="text.secondary" component="p" sx={{ mt: 1, mb: 0 }}>
            분양가는 주택형별 최고 공급금액이에요(발코니 확장·옵션 제외). 3.3㎡당 금액은 공급면적 기준이에요(공급면적이
            없으면 전용).
            {!noCompare && (
              <>
                {' '}
                주변 시세는 상세 탭 ‘분양가 vs 주변 시세’와 같은 기준이에요:{' '}
                {gap.data
                  ? `${String(gap.data.fromMonth || '').replace('-', '.')}~${String(gap.data.toMonth || '').replace('-', '.')} `
                  : ''}
                같은 면적(전용 ±5㎡) 매매, 같은 동(거래가 적으면 같은 시·군·구), 준공 10년 이내 거래가 3건 이상이면 신축
                기준, 가운데 절반 범위.
              </>
            )}
          </Typography>
        </>
      ) : (
        <Typography variant="body2" color="text.secondary" sx={{ mt: 1 }}>
          이 공고는 주택형별 분양가 자료가 없어요.
        </Typography>
      )}
    </Paper>
  );
}

/** 지도 말풍선에 찍을 값: 거래가(최근 거래 금액) 또는 평당가(3.3㎡당). 필터가 아니라 표시 방식이라 지도 위에 둔다. */
export function PriceModeToggle({ filters, setFilters }) {
  return (
    <Box className="pm-mode-toggle" role="radiogroup" aria-label="지도에 표시할 가격">
      {PRICE_MODES.map(option => (
        <button
          key={option.value}
          type="button"
          role="radio"
          aria-checked={filters.mode === option.value}
          className={filters.mode === option.value ? 'is-on' : ''}
          onClick={() => setFilters({ mode: option.value })}
        >
          {option.label}
        </button>
      ))}
    </Box>
  );
}

/**
 * 공고 위치에서 가장 가까운 지하철역·초등학교·대형마트(반경 3km, 직선거리). 누르면 지도를 그곳으로 옮긴다.
 * 학군 배정·실제 걷는 길은 반영하지 않는다는 점을 함께 적는다.
 */
export function NearbySummary({ query, onFocus }) {
  if (query.isLoading)
    return (
      <Box className="pm-nearby" aria-busy="true">
        <Typography variant="caption" color="text.secondary">
          가까운 역·학교·마트를 찾는 중이에요…
        </Typography>
      </Box>
    );
  const data = query.data;
  if (!data || data.status !== 'READY') return null;
  const found = Object.keys(NEARBY_KIND).map(kind => {
    const place = data.places.find(item => item.kind === kind);
    return { kind, place, text: place ? nearbyText(place) : null };
  });
  return (
    <>
      <Box className="pm-nearby" role="group" aria-label="가까운 시설">
        {found.map(({ kind, place, text }) => (
          <button key={kind} type="button" disabled={!place} onClick={() => place && onFocus(place)}>
            <i className={`pm-nearby-icon is-${kind.toLowerCase()}`} aria-hidden="true">
              {NEARBY_KIND[kind].short}
            </i>
            <span>
              <small>가까운 {NEARBY_KIND[kind].label}</small>
              <b>{text ? text.name : `반경 ${measureText(data.radius)} 안에 없어요`}</b>
              {text && <small>{text.distance}</small>}
            </span>
          </button>
        ))}
      </Box>
      {/* 칩 줄 밖에 둬서 모바일(가로로 밀어 보는 칩 줄)에서도 학군 배정 안내가 보이게 한다. */}
      <Typography className="pm-nearby-note" variant="caption" component="p">
        카카오 지도 기준 직선거리예요. 실제 걷는 길·학교 배정(학군)은 다를 수 있어요.
      </Typography>
    </>
  );
}
