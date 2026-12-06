import { describe, expect, it } from 'vitest'
import {
  animeHeaderSchema,
  animeWorkspacePageSchema,
  animeWorkspaceRowSchema,
} from './anime'

describe('animeWorkspaceRowSchema', () => {
  it('실행 이력이 없는 행의 null 값을 그대로 통과시킨다', () => {
    const result = animeWorkspaceRowSchema.safeParse({
      animeId: 31,
      displayTitle: '강철의 연금술사',
      latestJobStatus: null,
      jobCount: 0,
      requestedRange: null,
      pendingReviewViewCount: 0,
      isWithdrawn: false,
      episodeSeasons: [],
      lastReview: null,
    })

    expect(result.success).toBe(true)
  })

  it('시즌별 회차 수와 마지막 검수를 통과시키고, 시즌 번호가 비어 있어도 받는다', () => {
    const result = animeWorkspaceRowSchema.safeParse({
      animeId: 12,
      displayTitle: '주술회전',
      latestJobStatus: 'succeeded',
      jobCount: 9,
      requestedRange: { start: 1, end: 24 },
      pendingReviewViewCount: 9,
      isWithdrawn: false,
      episodeSeasons: [
        {
          season: null,
          registeredCount: 24,
          generatedCount: 24,
          publishedCount: 23,
          hiddenCount: 1,
        },
      ],
      lastReview: { actorName: '김민우', occurredAt: '2026-10-22T12:40:00Z' },
    })

    expect(result.success).toBe(true)
  })

  it('회차 수 필드가 빠진 응답은 거부한다', () => {
    const result = animeWorkspaceRowSchema.safeParse({
      animeId: 31,
      displayTitle: '강철의 연금술사',
      latestJobStatus: null,
      jobCount: 0,
      requestedRange: null,
      pendingReviewViewCount: 0,
      isWithdrawn: false,
      lastReview: null,
    })

    expect(result.success).toBe(false)
  })

  it('계약에 없는 잡 상태를 거부한다', () => {
    const result = animeWorkspaceRowSchema.safeParse({
      animeId: 23,
      displayTitle: '스파이 패밀리',
      latestJobStatus: 'invalid',
      jobCount: 1,
      requestedRange: { start: 1, end: 12 },
      pendingReviewViewCount: 3,
      isWithdrawn: false,
    })

    expect(result.success).toBe(false)
  })
})

describe('animeWorkspacePageSchema', () => {
  it('평면 페이징 응답을 통과시킨다', () => {
    const result = animeWorkspacePageSchema.safeParse({
      items: [],
      page: 1,
      size: 10,
      totalCount: 0,
    })

    expect(result.success).toBe(true)
  })

  it('페이지 번호가 0이면 거부한다', () => {
    const result = animeWorkspacePageSchema.safeParse({
      items: [],
      page: 0,
      size: 10,
      totalCount: 0,
    })

    expect(result.success).toBe(false)
  })
})

describe('animeHeaderSchema', () => {
  /** 대표 행이 제목 4축을 다 가진 정상 응답. */
  const FULL = {
    animeId: 21,
    titleKo: '별빛 수집가',
    titleNative: '星の蒐集家',
    titleRomaji: 'Hoshi no Shuushuuka',
    titleEnglish: 'The Stargazers',
  }

  it('계약 5필드를 그대로 통과시킨다', () => {
    expect(animeHeaderSchema.safeParse(FULL).success).toBe(true)
  })

  it('한국어 제목이 없는 대표 행도 통과시킨다', () => {
    const result = animeHeaderSchema.safeParse({ ...FULL, titleKo: null })

    // 미확보는 오류가 아니라 정상 상태다 — 200 + `titleKo: null`이다(LD-7).
    expect(result.success).toBe(true)
  })

  it('계약에 없던 필드가 더 실려 와도 통과시킨다', () => {
    const result = animeHeaderSchema.safeParse({
      ...FULL,
      titleKoProvenance: 'manual',
    })

    // 가산 확장은 비파괴적이다 — 서버가 응답을 넓혀도 화면이 깨지지 않는다(ARCH §5 5항).
    expect(result.success).toBe(true)
  })

  it('작품 식별자가 문자열이면 거부한다', () => {
    expect(
      animeHeaderSchema.safeParse({ ...FULL, animeId: '21' }).success,
    ).toBe(false)
  })

  it('작품 식별자가 안전 정수를 넘으면 거부한다', () => {
    const result = animeHeaderSchema.safeParse({
      ...FULL,
      animeId: Number.MAX_SAFE_INTEGER + 1,
    })

    expect(result.success).toBe(false)
  })
})
