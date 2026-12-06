import type { LaneEntry } from './tier-board-state'
import { isTierQuery, matchesTierQuery } from './tier-search'

/**
 * 미선정 칸에 지금 보일 작품 고르기(#199) — 작품 풀이 1,800개라 끌 수 있는 카드를 전부 그리면 드래그가 끊긴다.
 * PC는 어느 보기든 한 번에 그리는 카드가 150장 안쪽이다: 인기 100, 쪽 60, 연도 하나는 실제 데이터에서 많아야 144.
 * 휴대폰은 쪽을 나누지 않는다 — 접힌 칸은 가로 스크롤 근처만 그리고(`trayWindow`), 펼친 칸은 끌기가 없는 카드로 전부
 * 그린다.
 */

export const TRAY_ERAS = [
  'popular',
  '2020s',
  '2010s',
  '2000s',
  'older',
] as const
export type TrayEra = (typeof TRAY_ERAS)[number]

export const TRAY_PAGE_SIZE = 60
const POPULAR_SIZE = 100

/** 휴대폰 접힌 칸의 카드 한 칸(px) — 카드 96 + 간격 8. 바꾸면 카드 크기(TierItemCard)와 간격(TierLanes)도 같이 본다. */
export const TRAY_CARD_STEP = 104
/** 접힌 칸 카드 사이 간격(px). */
export const TRAY_CARD_GAP = 8
/** 몇 장 단위로 다시 그릴지 — 손가락이 움직일 때마다 그리지 않는다. */
const TRAY_ANCHOR_SNAP = 4
/** 화면 앞뒤로 미리 그려 둘 장수 — 빠르게 밀어도 빈 자리가 잘 보이지 않는다. */
const TRAY_OVERSCAN = 8

export interface TraySelection {
  era: TrayEra
  /** null이면 연대 전체다. */
  year: number | null
  page: number
}

export interface TraySection {
  /** 연도를 골랐을 때의 분기 묶음(모르면 null). 다른 보기는 묶음 하나이고 null이다. */
  quarter: number | null
  entries: LaneEntry[]
}

export interface TrayYear {
  year: number
  count: number
}

export interface TrayPager {
  index: number
  /** 지금 쪽 첫 작품의 순번(1부터). */
  start: number
  end: number
  total: number
  hasPrev: boolean
  hasNext: boolean
}

export interface TrayView {
  kind: 'search' | 'popular' | 'era' | 'year' | 'older'
  /** 실제로 보이는 연도 — 고른 해의 작품이 다 빠지면 null이다. */
  year: number | null
  /** 연도 칩 — 최신순. 칩 줄이 없는 보기는 비어 있다. */
  years: TrayYear[]
  /** 쪽을 나누기 전 작품 수. */
  total: number
  sections: TraySection[]
  pager: TrayPager | null
}

function eraOf(year: number | null): TrayEra {
  if (year === null || year < 2000) return 'older'
  if (year < 2010) return '2000s'
  if (year < 2020) return '2010s'
  // 위 끝을 막지 않는다 — 다음 연대 탭이 생기기 전 작품도 찾아갈 탭이 있어야 한다.
  return '2020s'
}

/** 인기순 — 값이 없으면 맨 뒤, 같으면 풀 순서다(정렬이 안정적이고 `entries`가 풀 순서다). */
function byPopularity(entries: readonly LaneEntry[]): LaneEntry[] {
  const rank = (entry: LaneEntry) =>
    entry.item.popularity ?? Number.MIN_SAFE_INTEGER
  return [...entries].sort((a, b) => rank(b) - rank(a))
}

/** 가로로 민 거리를 다시 그릴 기준 작품 번호로 — 네 장을 지나야 값이 바뀐다. */
export function trayAnchor(scrollLeft: number): number {
  return (
    Math.floor(scrollLeft / TRAY_CARD_STEP / TRAY_ANCHOR_SNAP) *
    TRAY_ANCHOR_SNAP
  )
}

/** 접힌 칸에서 실제로 그릴 범위(`end` 미포함). */
export function trayWindow(
  anchor: number,
  count: number,
  viewportWidth: number,
): { first: number; end: number } {
  const visible = Math.ceil(viewportWidth / TRAY_CARD_STEP)
  return {
    first: Math.min(count, Math.max(0, anchor - TRAY_OVERSCAN)),
    end: Math.min(count, anchor + visible + TRAY_ANCHOR_SNAP + TRAY_OVERSCAN),
  }
}

/** 쪽 나누기 — 작품이 빠져 고른 쪽이 사라졌으면 마지막 쪽을 보인다. 한 쪽에 다 들어가면 쪽 넘김이 없다. */
function pageOf(
  entries: readonly LaneEntry[],
  page: number,
  isPaged: boolean,
): Pick<TrayView, 'total' | 'sections' | 'pager'> {
  const total = entries.length
  if (!isPaged) {
    return {
      total,
      sections: [{ quarter: null, entries: [...entries] }],
      pager: null,
    }
  }
  const index = Math.min(
    page,
    Math.max(0, Math.ceil(total / TRAY_PAGE_SIZE) - 1),
  )
  const first = index * TRAY_PAGE_SIZE
  const shown = entries.slice(first, first + TRAY_PAGE_SIZE)
  return {
    total,
    sections: [{ quarter: null, entries: shown }],
    pager:
      total > TRAY_PAGE_SIZE
        ? {
            index,
            start: first + 1,
            end: first + shown.length,
            total,
            hasPrev: index > 0,
            hasNext: first + shown.length < total,
          }
        : null,
  }
}

function yearsOf(entries: readonly LaneEntry[]): TrayYear[] {
  const counts = new Map<number, number>()
  for (const { item } of entries) {
    if (item.firstAiredYear === null) continue
    counts.set(item.firstAiredYear, (counts.get(item.firstAiredYear) ?? 0) + 1)
  }
  return [...counts]
    .map(([year, count]) => ({ year, count }))
    .sort((a, b) => b.year - a.year)
}

/** 최신 분기부터, 분기를 모르면 맨 뒤다. 분기 안은 풀 순서 그대로다. */
function quarterSections(entries: readonly LaneEntry[]): TraySection[] {
  const groups = new Map<number | null, LaneEntry[]>()
  for (const entry of entries) {
    const quarter = entry.item.firstAiredQuarter
    groups.set(quarter, [...(groups.get(quarter) ?? []), entry])
  }
  return [...groups]
    .map(([quarter, grouped]) => ({ quarter, entries: grouped }))
    .sort((a, b) => (b.quarter ?? 0) - (a.quarter ?? 0))
}

/**
 * 미선정 작품(풀 순서)과 고른 탭·연도·쪽·검색어로 보일 것을 정한다. 글자·숫자가 있는 검색어는 탭을 무시하고 미선정
 * 전체에서 찾는다. `isPaged`가 거짓이면(휴대폰) 쪽을 나누지 않는다.
 */
export function selectTrayView(
  entries: readonly LaneEntry[],
  selection: TraySelection,
  query: string,
  isPaged = true,
): TrayView {
  const { era, page } = selection
  if (isTierQuery(query)) {
    const matched = entries.filter((entry) =>
      matchesTierQuery(entry.item.title, query),
    )
    return {
      kind: 'search',
      year: null,
      years: [],
      ...pageOf(matched, page, isPaged),
    }
  }
  if (era === 'popular') {
    const shown = byPopularity(entries).slice(0, POPULAR_SIZE)
    return {
      kind: 'popular',
      year: null,
      years: [],
      total: shown.length,
      sections: [{ quarter: null, entries: shown }],
      pager: null,
    }
  }
  const inEra = entries.filter(
    (entry) => eraOf(entry.item.firstAiredYear) === era,
  )
  if (era === 'older') {
    return {
      kind: 'older',
      year: null,
      years: [],
      ...pageOf(byPopularity(inEra), page, isPaged),
    }
  }
  const years = yearsOf(inEra)
  const year = years.find((y) => y.year === selection.year)?.year ?? null
  if (year === null) {
    return {
      kind: 'era',
      year,
      years,
      ...pageOf(byPopularity(inEra), page, isPaged),
    }
  }
  const inYear = inEra.filter((entry) => entry.item.firstAiredYear === year)
  return {
    kind: 'year',
    year,
    years,
    total: inYear.length,
    sections: quarterSections(inYear),
    pager: null,
  }
}
