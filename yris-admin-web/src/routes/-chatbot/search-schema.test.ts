import { describe, expect, it } from 'vitest'
import { normalizePeriod } from './period'
import { chatbotSearchSchema, isFullUuid } from './search-schema'

describe('chatbotSearchSchema', () => {
  // SPEC 케이스 19 — 틀린 칸만 버리고, 덜 찬 직접 지정은 7일로 바뀐다.
  it('손상된 주소는 틀린 칸만 버리고 기간은 7일로 고친다', () => {
    const search = chatbotSearchSchema.parse({
      tab: 'x',
      animeId: -3,
      result: 'foo',
      range: 'custom',
      from: 'bad',
    })

    expect(search).toEqual({ range: 'custom' })
    expect(
      normalizePeriod(search, Date.parse('2026-10-26T22:00:37+09:00')),
    ).toStrictEqual({
      range: '7d',
      from: '2026-10-19T22:01+09:00',
      to: '2026-10-26T22:01+09:00',
    })
  })

  it('UUID 꼴이 아닌 사용자 값도 앞뒤 공백만 빼고 남긴다', () => {
    expect(chatbotSearchSchema.parse({ ownerId: ' 7c1e2a90 ' }).ownerId).toBe(
      '7c1e2a90',
    )
    expect(isFullUuid('7c1e2a90')).toBe(false)
    expect(isFullUuid('7c1e2a90-5b3d-4c1e-9f2a-6d8e0b1c4a77')).toBe(true)
  })

  it('+09:00이 아닌 시각은 버린다', () => {
    expect(chatbotSearchSchema.parse({ from: '2026-10-26T21:00Z' }).from).toBe(
      undefined,
    )
    expect(
      chatbotSearchSchema.parse({ from: '2026-10-26T21:00+09:00' }).from,
    ).toBe('2026-10-26T21:00+09:00')
  })
})
