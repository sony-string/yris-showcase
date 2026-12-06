import { describe, expect, it } from 'vitest'
import {
  readingHistorySchema,
  readingHistorySyncSchema,
} from '@/schemas/reading-history'

/**
 * 읽음 이력 응답 스키마 — 실서버(`yris-core-api` develop) 응답으로 고정한 계약 경계.
 *
 * 착지 전용 최소 스키마를 전체 응답으로 넓히면서 생긴 위험을 여기서 막는다: 넓힌 필드 하나가
 * 실제보다 좁으면 **파싱이 통째로 터지고**, 그 여파가 조용하다(착지는 1화로 떨어지고 동기화는
 * 서버 성공에도 실패로 보인다). 그래서 "서버가 실제로 보내는 모양"을 케이스로 박아 둔다.
 */

function item(overrides: Record<string, unknown> = {}) {
  return {
    animeId: 1,
    title: { ko: '장송의 프리렌', en: "Frieren: Beyond Journey's End" },
    landing: { season: 1, episode: 3 },
    progress: null,
    recentView: { season: 1, episode: 3, updatedAt: '2026-08-12T12:00:00Z' },
    ...overrides,
  }
}

describe('readingHistorySchema', () => {
  it('실서버 응답 모양을 그대로 통과시킨다', () => {
    expect(() => readingHistorySchema.parse({ items: [item()] })).not.toThrow()
  })

  it('번역이 한쪽만 있는 작품을 거부하지 않는다', () => {
    // `translation.ko_text`·`en_text`는 DB에서 nullable이고 서버가 null을 그대로 내린다
    // (실서버 실측 2026-08-12). 한쪽만 번역된 작품은 정상 상태다.
    const partial = item({ title: { ko: '장송의 프리렌', en: null } })
    const parsed = readingHistorySchema.parse({ items: [partial] })

    expect(parsed.items[0]?.title.en).toBeNull()
  })

  it('두 축이 모두 null인 항목도 형식으로는 통과한다', () => {
    // 서버가 그런 항목을 만들지는 않지만(축 하나는 있어야 항목이 된다), 스키마가 그걸
    // 강제할 자리는 아니다 — 조이면 서버 규칙이 바뀔 때 FE가 먼저 터진다.
    expect(() =>
      readingHistorySchema.parse({
        items: [item({ progress: null, recentView: null })],
      }),
    ).not.toThrow()
  })

  it('landing이 없으면 거부한다 — 서버가 항상 조립하는 값이다', () => {
    expect(() =>
      readingHistorySchema.parse({ items: [item({ landing: null })] }),
    ).toThrow()
  })
})

describe('readingHistorySyncSchema', () => {
  it('skipped 항목의 축·사유 코드값을 고정한다', () => {
    const parsed = readingHistorySyncSchema.parse({
      items: [],
      skipped: [
        {
          axis: 'recentView',
          animeId: 99,
          season: 1,
          episode: 3,
          reason: 'anime-not-found',
        },
      ],
    })

    expect(parsed.skipped[0]?.reason).toBe('anime-not-found')
  })

  it('모르는 축·사유 코드는 거부한다', () => {
    const withUnknownAxis = {
      items: [],
      skipped: [
        {
          axis: 'watchLater',
          animeId: 1,
          season: 1,
          episode: 1,
          reason: 'anime-not-found',
        },
      ],
    }

    expect(() => readingHistorySyncSchema.parse(withUnknownAxis)).toThrow()
  })

  it('skipped 키가 없으면 거부한다 — 빈 배열과 부재는 다르다', () => {
    expect(() => readingHistorySyncSchema.parse({ items: [] })).toThrow()
  })
})
