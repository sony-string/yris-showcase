import { describe, expect, it } from 'vitest'
import type { TierItem } from '@/schemas/tier-list'
import type { LaneEntry } from './tier-board-state'
import {
  selectTrayView,
  TRAY_ERAS,
  TRAY_PAGE_SIZE,
  type TraySelection,
  TRAY_CARD_STEP,
  trayAnchor,
  trayWindow,
} from './tier-tray-groups'

let nextId = 1

function entry(fields: Partial<TierItem> = {}): LaneEntry {
  const id = nextId
  nextId += 1
  return {
    key: null,
    item: {
      id,
      title: `작품 ${id}`,
      posterUrl: null,
      archived: false,
      firstAiredYear: null,
      firstAiredQuarter: null,
      popularity: null,
      ...fields,
    },
  }
}

function aired(year: number | null, count: number, popularity = 0) {
  return Array.from({ length: count }, (_, index) =>
    entry({ firstAiredYear: year, popularity: popularity + index }),
  )
}

function select(fields: Partial<TraySelection>): TraySelection {
  return { era: 'popular', year: null, page: 0, ...fields }
}

function cards(view: ReturnType<typeof selectTrayView>): number[] {
  return view.sections.flatMap((section) =>
    section.entries.map((e) => e.item.id),
  )
}

function ids(entries: LaneEntry[]): number[] {
  return entries.map((e) => e.item.id)
}

describe('미선정 칸 탭', () => {
  it('탭은 인기 · 2020년대 · 2010년대 · 2000년대 · 그 이전 순서다', () => {
    expect(TRAY_ERAS).toEqual(['popular', '2020s', '2010s', '2000s', 'older'])
  })

  it('한 쪽은 60장이다', () => {
    expect(TRAY_PAGE_SIZE).toBe(60)
  })

  it('인기는 미선정 작품을 인기순으로 100개까지 보이고 연도 칩과 쪽 넘김이 없다', () => {
    const entries = aired(2015, 130)

    const view = selectTrayView(entries, select({}), '')

    expect(view.kind).toBe('popular')
    expect(view.total).toBe(100)
    expect(cards(view)).toEqual(ids(entries).reverse().slice(0, 100))
    expect(view.years).toEqual([])
    expect(view.pager).toBeNull()
  })

  it('인기순에서 인기값이 없는 작품은 맨 뒤이고, 같은 값은 풀 순서다', () => {
    const none = entry({ popularity: null })
    const first = entry({ popularity: 5 })
    const second = entry({ popularity: 5 })
    const top = entry({ popularity: 9 })

    const view = selectTrayView([none, first, second, top], select({}), '')

    expect(cards(view)).toEqual(ids([top, first, second, none]))
  })

  it('연대 탭은 그 연대 작품을 전부 인기순으로 60장씩 끊고, 쪽을 넘기면 카드가 갈린다', () => {
    const entries = [
      ...aired(2019, 70, 100),
      ...aired(2010, 80),
      ...aired(2020, 5),
    ]

    const first = selectTrayView(entries, select({ era: '2010s' }), '')
    const second = selectTrayView(
      entries,
      select({ era: '2010s', page: 1 }),
      '',
    )

    expect(first.kind).toBe('era')
    expect(first.total).toBe(150)
    expect(cards(first)).toHaveLength(60)
    expect(first.pager).toEqual({
      index: 0,
      start: 1,
      end: 60,
      total: 150,
      hasPrev: false,
      hasNext: true,
    })
    expect(cards(second)).toHaveLength(60)
    expect(second.pager).toMatchObject({ start: 61, end: 120, hasPrev: true })
    expect(cards(first).filter((id) => cards(second).includes(id))).toEqual([])
  })

  it('연대 탭의 연도 칩은 미선정 작품이 있는 해만 최신순이다', () => {
    const entries = [...aired(2011, 1), ...aired(2016, 2), ...aired(2030, 1)]

    const view = selectTrayView(entries, select({ era: '2010s' }), '')

    expect(view.years).toEqual([
      { year: 2016, count: 2 },
      { year: 2011, count: 1 },
    ])
  })

  it('연도를 고르면 그 해 작품만 풀 순서로 최신 분기부터 묶고, 분기를 모르면 맨 뒤이며 쪽 넘김이 없다', () => {
    const q1 = entry({
      firstAiredYear: 2016,
      firstAiredQuarter: 1,
      popularity: 9,
    })
    const unknown = entry({ firstAiredYear: 2016 })
    const q4a = entry({ firstAiredYear: 2016, firstAiredQuarter: 4 })
    const other = entry({ firstAiredYear: 2017, firstAiredQuarter: 4 })
    const q4b = entry({
      firstAiredYear: 2016,
      firstAiredQuarter: 4,
      popularity: 9,
    })

    const view = selectTrayView(
      [q1, unknown, q4a, other, q4b],
      select({ era: '2010s', year: 2016 }),
      '',
    )

    expect(view.kind).toBe('year')
    expect(view.year).toBe(2016)
    expect(view.total).toBe(4)
    expect(view.pager).toBeNull()
    expect(view.sections.map((s) => [s.quarter, ids(s.entries)])).toEqual([
      [4, ids([q4a, q4b])],
      [1, ids([q1])],
      [null, ids([unknown])],
    ])
  })

  it('그 이전은 2000년 전과 연도를 모르는 작품을 모두 담고, 연도 칩이 없으며 60개를 넘으면 쪽을 나눈다', () => {
    const old = aired(1999, 40, 100)
    const unknown = aired(null, 30)

    const view = selectTrayView(
      [...old, ...unknown],
      select({ era: 'older' }),
      '',
    )

    expect(view.kind).toBe('older')
    expect(view.total).toBe(70)
    expect(view.years).toEqual([])
    expect(cards(view)).toHaveLength(60)
    expect(view.pager).toMatchObject({ total: 70, end: 60 })
  })

  it('한 쪽에 다 들어가면 쪽 넘김이 없다', () => {
    const view = selectTrayView(aired(1990, 60), select({ era: 'older' }), '')

    expect(view.pager).toBeNull()
    expect(cards(view)).toHaveLength(60)
  })

  it('탭에 들지 못하는 작품이 없다 — 어떤 연도든 어느 탭 하나에 있다', () => {
    const entries = [
      1950,
      1999,
      2000,
      2009,
      2010,
      2019,
      2020,
      2029,
      2031,
      null,
    ].flatMap((year) => aired(year, 1))

    const shown = TRAY_ERAS.filter((era) => era !== 'popular').flatMap((era) =>
      cards(selectTrayView(entries, select({ era }), '')),
    )

    expect(shown.toSorted((a, b) => a - b)).toEqual(ids(entries))
  })

  it('고른 해의 작품이 다 빠지면 연대 전체로 돌아간다', () => {
    const entries = aired(2011, 3)

    const view = selectTrayView(
      entries,
      select({ era: '2010s', year: 2016 }),
      '',
    )

    expect(view.kind).toBe('era')
    expect(view.year).toBeNull()
    expect(cards(view)).toHaveLength(3)
  })

  it('작품이 빠져 쪽이 사라지면 마지막 쪽을 보인다', () => {
    const view = selectTrayView(
      aired(2011, 61).slice(0, 60),
      select({ era: '2010s', page: 1 }),
      '',
    )

    expect(cards(view)).toHaveLength(60)
    expect(view.pager).toBeNull()
  })

  it('작품이 없는 연대도 빈 보기를 돌려준다', () => {
    const view = selectTrayView([], select({ era: '2000s' }), '')

    expect(view.total).toBe(0)
    expect(cards(view)).toEqual([])
    expect(view.pager).toBeNull()
  })
})

describe('미선정 칸 검색', () => {
  it('탭·연도와 상관없이 미선정 전체에서 찾고 풀 순서로 60장씩 끊는다', () => {
    const named = Array.from({ length: 70 }, (_, index) =>
      entry({ title: `진격 ${index}`, popularity: index }),
    )
    const other = entry({ title: '주술회전', firstAiredYear: 2020 })

    const view = selectTrayView(
      [other, ...named],
      select({ era: '2020s', year: 2020 }),
      '진격',
    )

    expect(view.kind).toBe('search')
    expect(view.total).toBe(70)
    expect(view.years).toEqual([])
    expect(cards(view)).toEqual(ids(named.slice(0, 60)))
    expect(view.pager).toMatchObject({ start: 1, end: 60, total: 70 })
  })

  it('다음 쪽 검색 결과도 60장을 넘지 않는다', () => {
    const named = Array.from({ length: 70 }, (_, index) =>
      entry({ title: `진격 ${index}` }),
    )

    const view = selectTrayView(named, select({ page: 1 }), '진격')

    expect(cards(view)).toEqual(ids(named.slice(60)))
  })

  it('글자·숫자가 없는 검색어는 거르지 않고 탭 보기를 그대로 둔다', () => {
    const view = selectTrayView(aired(2015, 2), select({}), ' !? ')

    expect(view.kind).toBe('popular')
  })

  it('맞는 작품이 없으면 빈 검색 보기다', () => {
    const view = selectTrayView(aired(2015, 2), select({}), '없는제목')

    expect(view.kind).toBe('search')
    expect(view.total).toBe(0)
    expect(cards(view)).toEqual([])
  })
})

describe('휴대폰 미선정 칸', () => {
  const entries = Array.from({ length: 200 }, (_, n) =>
    entry({ id: n + 1, title: `작품 ${n}`, firstAiredYear: 2015 }),
  )

  it('쪽을 나누지 않으면 그 보기의 작품 전부가 한 묶음이고 쪽 넘김이 없다', () => {
    const view = selectTrayView(entries, select({ era: '2010s' }), '', false)

    expect(view.total).toBe(200)
    expect(view.pager).toBeNull()
    expect(view.sections).toHaveLength(1)
    expect(view.sections[0]?.entries).toHaveLength(200)
  })

  it('밀린 거리는 네 장 단위로 묶어 작은 움직임에 다시 그리지 않는다', () => {
    expect(trayAnchor(0)).toBe(0)
    expect(trayAnchor(TRAY_CARD_STEP * 3.9)).toBe(0)
    expect(trayAnchor(TRAY_CARD_STEP * 4)).toBe(4)
    expect(trayAnchor(TRAY_CARD_STEP * 9)).toBe(8)
  })

  it('그리는 범위는 화면 앞뒤로 여유를 두고 작품 수를 넘지 않는다', () => {
    expect(trayWindow(0, 600, 390)).toEqual({ first: 0, end: 16 })
    expect(trayWindow(100, 600, 390)).toEqual({ first: 92, end: 116 })
    expect(trayWindow(596, 600, 390)).toEqual({ first: 588, end: 600 })
    expect(trayWindow(100, 10, 390)).toEqual({ first: 10, end: 10 })
  })
})
