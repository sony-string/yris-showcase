import { describe, expect, it } from 'vitest'
import type { GlossaryEntry } from '@/schemas/glossary'
import { clampPage, countPending, narrowEntries, pageSlice } from './filters'

/**
 * 판정 규칙 한 벌 (SPEC-FDH-140-web §3 판정 표 · 케이스 5~11).
 *
 * 계수와 좁히기가 **같은 함수**를 쓰는지가 이 파일의 주제다. 두 벌이면 칩에 적힌 숫자와 그 칩을
 * 눌렀을 때 나오는 행 수가 어긋난다.
 */

function entry(
  entityId: string,
  overrides: Partial<GlossaryEntry> = {},
): GlossaryEntry {
  return {
    entityId,
    animeId: 21,
    surfaceEn: entityId,
    displayKo: '표기',
    isPerson: true,
    provenance: 'exact-match',
    matchStage: 'exact-key',
    exposureCount: 1,
    firstAppearanceOrdinal: 1,
    canonConflict: null,
    needsReview: false,
    isWithdrawn: false,
    withdrawnAt: null,
    withdrawnBy: null,
    withdrawReason: null,
    supersededDisplayKo: [],
    correctionPending: false,
    pendingDisplayKo: null,
    ...overrides,
  }
}

const ALL_FILTER = { status: 'all', person: 'all', q: '' } as const

describe('countPending', () => {
  it('검수 필요·표기 미확보·소화 대기를 각각 센다', () => {
    const entries = [
      entry('a', { needsReview: true }),
      entry('b', { displayKo: null }),
      entry('c', { correctionPending: true, pendingDisplayKo: '해군' }),
    ]

    expect(countPending(entries)).toStrictEqual({
      review: 1,
      missing: 1,
      pending: 1,
    })
  })

  it('검수 필요와 표기 미확보에서 철회분을 뺀다', () => {
    const entries = [
      entry('a', { needsReview: true }),
      entry('b', { needsReview: true, displayKo: null, isWithdrawn: true }),
    ]

    expect(countPending(entries).review).toBe(1)
    expect(countPending(entries).missing).toBe(0)
  })

  it('소화 대기는 철회 여부를 보지 않는다', () => {
    const entries = [
      entry('a', {
        isWithdrawn: true,
        correctionPending: true,
        pendingDisplayKo: '되살릴 표기',
      }),
    ]

    expect(countPending(entries).pending).toBe(1)
  })

  it('공백뿐인 표기도 미확보로 센다', () => {
    expect(countPending([entry('a', { displayKo: '   ' })]).missing).toBe(1)
  })
})

describe('narrowEntries', () => {
  it('칩이 거는 필터의 모수가 그 칩의 계수와 같다', () => {
    const entries = [
      entry('a', { needsReview: true }),
      entry('b', { needsReview: true, isWithdrawn: true }),
      entry('c'),
    ]

    const rows = narrowEntries(entries, { ...ALL_FILTER, status: 'review' })

    expect(rows).toHaveLength(countPending(entries).review)
    expect(rows.map((row) => row.entityId)).toStrictEqual(['a'])
  })

  it('세 축이 함께 걸린다', () => {
    const entries = [
      entry('a', { needsReview: true, isPerson: false, surfaceEn: 'Marines' }),
      entry('b', { needsReview: true, isPerson: true, surfaceEn: 'Marines' }),
      entry('c', { needsReview: true, isPerson: false, surfaceEn: 'Zoro' }),
    ]

    const rows = narrowEntries(entries, {
      status: 'review',
      person: 'term',
      q: 'marin',
    })

    expect(rows.map((row) => row.entityId)).toStrictEqual(['a'])
  })

  it('검색은 영어·한국어 양쪽에서 대소문자를 무시하고 부분 일치한다', () => {
    const entries = [
      entry('a', { surfaceEn: 'Grand Line', displayKo: '위대한 항로' }),
      entry('b', { surfaceEn: 'Devil Fruit', displayKo: '악마의 열매' }),
    ]

    expect(
      narrowEntries(entries, { ...ALL_FILTER, q: 'GRAND' }).map(
        (row) => row.entityId,
      ),
    ).toStrictEqual(['a'])
    expect(
      narrowEntries(entries, { ...ALL_FILTER, q: '열매' }).map(
        (row) => row.entityId,
      ),
    ).toStrictEqual(['b'])
  })

  it('서버가 준 순서를 다시 정렬하지 않는다', () => {
    const entries = [entry('c'), entry('a'), entry('b')]

    expect(
      narrowEntries(entries, ALL_FILTER).map((row) => row.entityId),
    ).toStrictEqual(['c', 'a', 'b'])
  })
})

describe('pageSlice', () => {
  const entries = Array.from({ length: 132 }, (_, index) =>
    entry(`e${String(index).padStart(3, '0')}`),
  )

  it('한 쪽에 50행까지 그린다', () => {
    expect(pageSlice(entries, 1)).toHaveLength(50)
    expect(pageSlice(entries, 3)).toHaveLength(32)
  })

  it('범위를 벗어난 쪽은 마지막 쪽으로 접힌다', () => {
    expect(clampPage(9, entries.length)).toBe(3)
    expect(clampPage(0, entries.length)).toBe(1)
  })

  it('행이 하나도 없어도 첫 쪽이다', () => {
    expect(clampPage(2, 0)).toBe(1)
    expect(pageSlice([], 1)).toStrictEqual([])
  })
})
