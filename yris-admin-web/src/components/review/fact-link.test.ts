import { describe, expect, it } from 'vitest'
import { cardTargetSchema } from '@/schemas/review'
import { factSubjectsOf, viewSearchOfKey } from './fact-link'

function card(overrides: Record<string, unknown>) {
  return cardTargetSchema.parse({
    viewPath: 'clue.0',
    editableFields: [],
    ...overrides,
  })
}

const source = (foldKey: string) => ({
  foldKey,
  episodeOrdinal: 1,
  factPath: 'clue.0',
  fields: {},
})

describe('factSubjectsOf', () => {
  it('카드 출처의 접기 키를 중복 없이 모은다', () => {
    expect(
      factSubjectsOf(
        card({
          foldKey: 'a',
          sources: [source('a'), source('a-alt'), source('a')],
        }),
      ),
    ).toStrictEqual(['a', 'a-alt'])
  })

  it('출처가 없으면 카드 접기 키, 그것도 없으면 빈 목록이다', () => {
    expect(factSubjectsOf(card({ foldKey: 'a', sources: null }))).toStrictEqual(
      ['a'],
    )
    expect(factSubjectsOf(card({}))).toStrictEqual([])
  })

  it('대상은 50개까지만 싣는다', () => {
    const sources = Array.from({ length: 60 }, (_, index) =>
      source(`k${index}`),
    )

    expect(factSubjectsOf(card({ foldKey: 'k0', sources }))).toHaveLength(50)
  })
})

describe('viewSearchOfKey', () => {
  it('뷰 키를 경계·언어·블록으로 푼다', () => {
    expect(viewSearchOfKey('12:11:ko:clue-board')).toStrictEqual({
      boundary: 11,
      lang: 'ko',
      block: 'clue-board',
    })
  })

  it('경계가 양의 정수가 아니거나 칸이 모자라면 null이다', () => {
    expect(viewSearchOfKey('legacy-view#12')).toBe(null)
    expect(viewSearchOfKey('12:0:ko:clue-board')).toBe(null)
    expect(viewSearchOfKey('12:x:ko:clue-board')).toBe(null)
    expect(viewSearchOfKey('12:3::clue-board')).toBe(null)
  })
})
