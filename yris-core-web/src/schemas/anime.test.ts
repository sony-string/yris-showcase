import { describe, expect, it } from 'vitest'
import { animeCardSchema } from '@/schemas/anime'

/** 목록 강조 키가 빠진 카드 한 장 — 키가 없는 구서버 응답 모양이다. */
function cardWithoutListBadge() {
  return {
    animeId: 1,
    title: '단다단',
    coverAssetUrl: 'https://cdn.yris.test/covers/1.jpg',
    genreCode: null,
    totalEpisodes: null,
    recentView: null,
    hasViewableGuide: true,
  }
}

describe('animeCardSchema', () => {
  it('목록 강조 키가 없는 구서버 응답도 받는다', () => {
    expect(
      animeCardSchema.parse(cardWithoutListBadge()).listBadge,
    ).toBeUndefined()
  })

  it('목록 강조 new · update · null을 그대로 받는다', () => {
    for (const listBadge of ['new', 'update', null] as const) {
      expect(
        animeCardSchema.parse({ ...cardWithoutListBadge(), listBadge })
          .listBadge,
      ).toBe(listBadge)
    }
  })

  it('목록 강조 어휘 밖의 값은 계약 위반으로 throw 한다', () => {
    expect(() =>
      animeCardSchema.parse({ ...cardWithoutListBadge(), listBadge: 'hot' }),
    ).toThrow()
  })
})
