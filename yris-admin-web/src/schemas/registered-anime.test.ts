import { describe, expect, it } from 'vitest'
import {
  registeredAnimeListSchema,
  registeredAnimeSchema,
} from './registered-anime'

const eligibleRow = {
  animeId: 23,
  displayTitle: '스파이 패밀리',
  isWithdrawn: false,
  incompleteReasons: [],
  hasActiveJob: false,
  progressedThrough: 7,
  requestedRange: { start: 1, end: 12 },
}

describe('registeredAnimeSchema', () => {
  it('실행 이력이 없는 행의 null 값을 그대로 통과시킨다', () => {
    const result = registeredAnimeSchema.safeParse({
      ...eligibleRow,
      progressedThrough: null,
      requestedRange: null,
    })

    expect(result.success).toBe(true)
  })

  it('계약에 없는 결손 사유도 통과시킨다', () => {
    const result = registeredAnimeSchema.safeParse({
      ...eligibleRow,
      incompleteReasons: ['music_source_missing'],
    })

    expect(result.success).toBe(true)
  })

  it('활성 잡 여부가 빠진 행은 거부한다', () => {
    const result = registeredAnimeSchema.safeParse({
      animeId: 23,
      displayTitle: '스파이 패밀리',
      isWithdrawn: false,
      incompleteReasons: [],
      progressedThrough: 7,
      requestedRange: { start: 1, end: 12 },
    })

    expect(result.success).toBe(false)
  })
})

describe('registeredAnimeListSchema', () => {
  it('등록 0건을 빈 목록으로 통과시킨다', () => {
    expect(registeredAnimeListSchema.safeParse({ items: [] }).success).toBe(
      true,
    )
  })

  it('봉투 없이 배열만 오는 응답은 거부한다', () => {
    expect(registeredAnimeListSchema.safeParse([eligibleRow]).success).toBe(
      false,
    )
  })
})
