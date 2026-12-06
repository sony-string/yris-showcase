import { describe, expect, it } from 'vitest'
import { i18n } from '@/lib/i18n'
import {
  formatEpisodeRange,
  formatHostLine,
  formatNowEpisode,
  formatStarted,
  formatStartedAgo,
} from '@/lib/cowatch-room-labels'
import type { EpisodeRef } from '@/schemas/cowatch'

const t = i18n.getFixedT('ko')

function ref(season: number | null, episode: number | null): EpisodeRef {
  return { cowatchEpisodeId: 1, season, episode }
}

describe('formatNowEpisode', () => {
  it('한 시즌 방은 화만 붙인다', () => {
    expect(
      formatNowEpisode(
        {
          episodeRange: { start: ref(1, 1), end: ref(1, 4) },
          nowEpisode: ref(1, 3),
        },
        t,
      ),
    ).toBe('지금 3화')
  })

  it('시즌을 걸치는 방은 시즌을 붙인다', () => {
    expect(
      formatNowEpisode(
        {
          episodeRange: { start: ref(1, 5), end: ref(2, 4) },
          nowEpisode: ref(2, 3),
        },
        t,
      ),
    ).toBe('지금 시즌 2 · 3화')
  })

  it('번호가 null인 회차가 있으면 칩을 숨긴다', () => {
    expect(
      formatNowEpisode(
        {
          episodeRange: { start: ref(null, null), end: ref(1, 4) },
          nowEpisode: ref(1, 3),
        },
        t,
      ),
    ).toBeNull()
  })

  it('아직 현재 회차가 없으면 칩을 숨긴다', () => {
    expect(
      formatNowEpisode(
        {
          episodeRange: { start: ref(1, 1), end: ref(1, 4) },
          nowEpisode: null,
        },
        t,
      ),
    ).toBeNull()
  })
})

describe('formatEpisodeRange', () => {
  it('한 시즌이면 「시즌 1 · 1~4화」다', () => {
    expect(formatEpisodeRange({ start: ref(1, 1), end: ref(1, 4) }, t)).toBe(
      '시즌 1 · 1~4화',
    )
  })

  it('걸치면 「시즌 1 5화 → 시즌 2 4화」다', () => {
    expect(formatEpisodeRange({ start: ref(1, 5), end: ref(2, 4) }, t)).toBe(
      '시즌 1 5화 → 시즌 2 4화',
    )
  })

  it('번호를 모르면 「회차 정보 없음」이다', () => {
    expect(
      formatEpisodeRange({ start: ref(1, 1), end: ref(null, null) }, t),
    ).toBe('회차 정보 없음')
  })
})

describe('formatStartedAgo', () => {
  const now = Date.parse('2026-09-30T12:00:00Z')

  it('1시간 안이면 분 단위다', () => {
    expect(formatStartedAgo('2026-09-30T11:55:00Z', 'ko', now)).toBe('5분 전')
  })

  it('하루 안이면 시간 단위다', () => {
    expect(formatStartedAgo('2026-09-30T09:00:00Z', 'en', now)).toBe(
      '3 hours ago',
    )
  })

  it('하루가 넘으면 일 단위다', () => {
    expect(formatStartedAgo('2026-09-27T12:00:00Z', 'ko', now)).toBe('3일 전')
  })
})

describe('formatStarted', () => {
  const now = Date.parse('2026-09-30T12:00:00Z')

  it.each([
    { label: '30초 전', agoMs: 30_000, expected: '방금 시작' },
    { label: '12분 전', agoMs: 12 * 60_000, expected: '12분 전 시작' },
  ])('$label에 생긴 방은 「$expected」', ({ agoMs, expected }) => {
    expect(
      formatStarted(new Date(now - agoMs).toISOString(), 'ko', t, now),
    ).toBe(expected)
  })
})

describe('formatHostLine', () => {
  const now = Date.parse('2026-09-30T12:00:00Z')
  const createdAt = new Date(now - 12 * 60_000).toISOString()

  it('닉네임이 있으면 「방장 닉네임 · 시작 시각」이다', () => {
    expect(
      formatHostLine(
        {
          host: { userId: 'u', nickname: '유하', nicknameCode: '000001' },
          createdAt,
        },
        'ko',
        t,
        now,
      ),
    ).toBe('방장 유하 · 12분 전 시작')
  })

  it('닉네임이 없으면 시작 시각만이고 코드도 없다', () => {
    expect(
      formatHostLine(
        {
          host: { userId: 'u', nickname: null, nicknameCode: '000001' },
          createdAt,
        },
        'ko',
        t,
        now,
      ),
    ).toBe('12분 전 시작')
  })
})
