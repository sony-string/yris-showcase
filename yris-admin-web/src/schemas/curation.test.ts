import { describe, expect, it } from 'vitest'
import { curationReleaseEventSchema, curationSectionSchema } from './curation'

const ITEM = {
  animeId: 23,
  displayTitle: '스파이 패밀리',
  coverUrl: null,
  genreCode: null,
  totalEpisodes: null,
  isOpened: false,
  displayOrder: 1,
  recommendationReason: { ko: null, en: null },
}

const SECTION = {
  sectionId: 41,
  slug: 'weekly-picks',
  title: { ko: '이번 주 신작 픽', en: null },
  subtitle: { ko: null, en: null },
  publishedOrder: null,
  updatedAt: '2026-08-12T19:58:00+09:00',
  items: [ITEM],
}

describe('curationSectionSchema', () => {
  it('보관 섹션의 null 값과 재료 없는 항목을 그대로 통과시킨다', () => {
    const result = curationSectionSchema.safeParse(SECTION)

    expect(result.success).toBe(true)
  })

  it('제목 한국어가 비면 거부한다', () => {
    const result = curationSectionSchema.safeParse({
      ...SECTION,
      title: { ko: '', en: null },
    })

    expect(result.success).toBe(false)
  })

  it('게시 순서가 0이면 거부한다 — 보관은 null로만 표현된다', () => {
    const result = curationSectionSchema.safeParse({
      ...SECTION,
      publishedOrder: 0,
    })

    expect(result.success).toBe(false)
  })
})

describe('curationReleaseEventSchema', () => {
  it('구성 스냅샷의 그때 이름과 순서를 통과시킨다', () => {
    const result = curationReleaseEventSchema.safeParse({
      eventId: 55,
      appliedAt: '2026-08-12T20:15:00+09:00',
      actorName: '김민우',
      composition: [
        { sectionId: 41, titleKo: '이번 주 신작 픽', displayOrder: 1 },
      ],
    })

    expect(result.success).toBe(true)
  })

  it('행위자 이름이 비면 거부한다', () => {
    const result = curationReleaseEventSchema.safeParse({
      eventId: 55,
      appliedAt: '2026-08-12T20:15:00+09:00',
      actorName: '',
      composition: [],
    })

    expect(result.success).toBe(false)
  })
})
