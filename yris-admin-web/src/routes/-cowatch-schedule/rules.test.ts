import { describe, expect, it } from 'vitest'
import {
  SCHEDULE_MAX_RUNTIME_SEC,
  canDeleteSlot,
  checkEpisodeRange,
  episodeRuntimeSec,
  isStartAllowed,
  overlappingSlot,
} from './rules'

/**
 * 편성 규칙(10-29 결정) — 화면이 미리 거르는 경계값. 시각은 늘 KST 오프셋을 붙여 적어 기기 시간대와 무관하다.
 */

const at = (kst: string) => Date.parse(`${kst}+09:00`)

/** 2026-10-26(월) 00:00 ~ 11-02(월) 00:00 KST. */
const WEEK = {
  weekStart: at('2026-10-26T00:00:00'),
  weekEnd: at('2026-11-02T00:00:00'),
}
const NOW = at('2026-10-28T20:10:00')

describe('시작 시각', () => {
  it('지금부터 5분 넘게 남은 :00·:30 칸은 된다', () => {
    expect(isStartAllowed(at('2026-10-28T20:30:00'), NOW, WEEK)).toBe(true)
    expect(isStartAllowed(at('2026-10-28T21:00:00'), NOW, WEEK)).toBe(true)
  })

  it('정확히 5분 남으면 안 되고, 1밀리초라도 더 남으면 된다', () => {
    const start = at('2026-10-28T20:30:00')
    expect(isStartAllowed(start, at('2026-10-28T20:25:00'), WEEK)).toBe(false)
    expect(isStartAllowed(start, at('2026-10-28T20:25:00') - 1, WEEK)).toBe(
      true,
    )
  })

  it(':00·:30이 아니면 안 된다', () => {
    expect(isStartAllowed(at('2026-10-28T21:15:00'), NOW, WEEK)).toBe(false)
    expect(isStartAllowed(at('2026-10-28T21:00:30'), NOW, WEEK)).toBe(false)
  })

  it('지난 시각·이번 주 밖은 안 되고, 일요일 23:30은 끝이 다음 주로 넘어가도 된다', () => {
    expect(isStartAllowed(at('2026-10-28T20:00:00'), NOW, WEEK)).toBe(false)
    expect(isStartAllowed(WEEK.weekEnd, NOW, WEEK)).toBe(false)
    expect(isStartAllowed(at('2026-11-01T23:30:00'), NOW, WEEK)).toBe(true)
  })
})

const episode = (
  cowatchEpisodeId: number,
  runtimeSec: number | null,
  tmdbRuntimeMin: number | null = null,
  netflixId: number | null = 81700000 + cowatchEpisodeId,
) => ({
  cowatchEpisodeId,
  runtimeSec,
  tmdbRuntimeMin,
  links:
    netflixId === null
      ? []
      : [
          {
            provider: 'NETFLIX',
            videoId: String(netflixId),
            titleId: '81700000',
            linkSource: 'AUTO',
            goneVideoId: null,
            runtimeSec: null,
          },
        ],
})

describe('러닝타임', () => {
  it('runtimeSec가 먼저고, 없으면 TMDB 분 × 60, 둘 다 없으면 모름', () => {
    expect(episodeRuntimeSec(episode(1, 1700, 24), 'NETFLIX')).toBe(1700)
    expect(episodeRuntimeSec(episode(1, null, 24), 'NETFLIX')).toBe(1440)
    expect(episodeRuntimeSec(episode(1, null, null), 'NETFLIX')).toBeNull()
  })
})

describe('회차 범위', () => {
  const episodes = [
    episode(501, 1680),
    episode(502, null, 24),
    episode(503, 1680),
    episode(504, null, null),
    episode(505, 1680, null, null),
  ]

  it('시작~끝 러닝타임을 더한다 — 같은 회차면 한 화', () => {
    expect(checkEpisodeRange(episodes, 501, 503, 'NETFLIX')).toEqual({
      ok: true,
      runtimeSec: 1680 + 1440 + 1680,
    })
    expect(checkEpisodeRange(episodes, 502, 502, 'NETFLIX')).toEqual({
      ok: true,
      runtimeSec: 1440,
    })
  })

  it('끝이 시작보다 앞이면 순서 오류, 없는 회차면 고르기 오류', () => {
    expect(checkEpisodeRange(episodes, 503, 501, 'NETFLIX')).toEqual({
      ok: false,
      problem: 'order',
    })
    expect(checkEpisodeRange(episodes, 501, 999, 'NETFLIX')).toEqual({
      ok: false,
      problem: 'missing',
    })
  })

  it('범위 안에 러닝타임을 모르는 회차·링크 없는 회차가 있으면 안 된다', () => {
    expect(checkEpisodeRange(episodes, 503, 504, 'NETFLIX')).toEqual({
      ok: false,
      problem: 'runtime-unknown',
    })
    expect(checkEpisodeRange(episodes, 505, 505, 'NETFLIX')).toEqual({
      ok: false,
      problem: 'unlinked',
    })
  })

  it('합이 정확히 3시간이면 되고, 1초라도 넘으면 안 된다', () => {
    const half = SCHEDULE_MAX_RUNTIME_SEC / 2
    expect(
      checkEpisodeRange([episode(1, half), episode(2, half)], 1, 2, 'NETFLIX'),
    ).toEqual({ ok: true, runtimeSec: SCHEDULE_MAX_RUNTIME_SEC })
    expect(
      checkEpisodeRange(
        [episode(1, half), episode(2, half + 1)],
        1,
        2,
        'NETFLIX',
      ),
    ).toEqual({ ok: false, problem: 'too-long' })
  })
})

describe('W17 — TVING 편성 (SPEC-FDH-409-admin §3.6)', () => {
  /** 시험 장면 주술회전 꼴 — 회차 러닝타임 1,560초, TVING 링크 초는 `tvingSec`. */
  const tving = (
    cowatchEpisodeId: number,
    tvingSec: number | null,
    runtimeSec: number | null = 1560,
    tmdbRuntimeMin: number | null = 24,
    videoId: string | null = `E00${cowatchEpisodeId}`,
  ) => ({
    ...episode(cowatchEpisodeId, runtimeSec, tmdbRuntimeMin),
    links: [
      ...episode(cowatchEpisodeId, runtimeSec).links,
      {
        provider: 'TVING',
        videoId,
        titleId: 'P001336142',
        linkSource: videoId === null ? null : 'AUTO',
        goneVideoId: videoId === null ? 'E000000000' : null,
        runtimeSec: tvingSec,
      },
    ],
  })

  it('길이는 TVING 링크 초 → 회차 러닝타임 → TMDB 분 × 60, 넷플릭스는 지금 그대로', () => {
    expect(episodeRuntimeSec(tving(4127, 1446), 'TVING')).toBe(1446)
    expect(episodeRuntimeSec(tving(4127, 1446), 'NETFLIX')).toBe(1560)
    expect(episodeRuntimeSec(tving(4127, null), 'TVING')).toBe(1560)
    expect(episodeRuntimeSec(tving(4127, null, null), 'TVING')).toBe(1440)
    expect(episodeRuntimeSec(tving(4127, null, null, null), 'TVING')).toBeNull()
  })

  it('1기 1~2화 TVING 범위는 1,446 + 1,440초(케이스 A45와 같은 합)', () => {
    const episodes = [tving(4127, 1446), tving(4128, 1440)]
    expect(checkEpisodeRange(episodes, 4127, 4128, 'TVING')).toEqual({
      ok: true,
      runtimeSec: 1446 + 1440,
    })
    expect(checkEpisodeRange(episodes, 4127, 4128, 'NETFLIX')).toEqual({
      ok: true,
      runtimeSec: 1560 + 1560,
    })
  })

  it('범위 안에 TVING 링크가 없거나 사라진 회차가 있으면 TVING에서만 안 된다', () => {
    const episodes = [
      tving(4127, 1446),
      tving(4128, 1440, 1560, 24, null),
      episode(4129, 1560),
    ]
    expect(checkEpisodeRange(episodes, 4127, 4128, 'TVING')).toEqual({
      ok: false,
      problem: 'unlinked',
    })
    expect(checkEpisodeRange(episodes, 4129, 4129, 'TVING')).toEqual({
      ok: false,
      problem: 'unlinked',
    })
    expect(checkEpisodeRange(episodes, 4127, 4129, 'NETFLIX')).toMatchObject({
      ok: true,
    })
  })
})

describe('겹침', () => {
  const slot = {
    startsAt: '2026-10-28T13:00:00Z', // 22:00 KST
    endsAt: '2026-10-28T13:52:00Z', // 22:52 KST
  }

  it('끝이 다음 편성의 시작과 같으면 안 겹치고, 1초라도 넘으면 겹친다', () => {
    const start = at('2026-10-28T21:00:00')
    expect(
      overlappingSlot(start, at('2026-10-28T22:00:00'), [slot]),
    ).toBeUndefined()
    expect(overlappingSlot(start, at('2026-10-28T22:00:01'), [slot])).toBe(slot)
  })

  it('시작이 편성 끝과 같으면 안 겹친다', () => {
    const start = at('2026-10-28T22:52:00')
    expect(overlappingSlot(start, start + 3_600_000, [slot])).toBeUndefined()
  })

  it('끝을 모르면(러닝타임 모름) 시작이 편성 안에 드는지만 본다', () => {
    expect(overlappingSlot(at('2026-10-28T22:30:00'), null, [slot])).toBe(slot)
    expect(
      overlappingSlot(at('2026-10-28T21:30:00'), null, [slot]),
    ).toBeUndefined()
  })
})

describe('지우기', () => {
  const opensAt = '2026-10-28T12:00:00Z'
  const operator = { scheduledBy: null, deletable: true, opensAt }

  it('방 여는 시각 1밀리초 전까지는 보이고, 정확히 그 시각부터는 안 보인다', () => {
    expect(canDeleteSlot(operator, Date.parse(opensAt) - 1)).toBe(true)
    expect(canDeleteSlot(operator, Date.parse(opensAt))).toBe(false)
  })

  it('서버가 deletable false를 주면 시각과 관계없이 안 보인다', () => {
    expect(
      canDeleteSlot({ ...operator, deletable: false }, Date.parse(opensAt) - 1),
    ).toBe(false)
  })

  it('회원 편성은 늘 보기만 한다', () => {
    const member = {
      ...operator,
      scheduledBy: { userId: 'u', nickname: '이리스', nicknameCode: '1234' },
    }
    expect(canDeleteSlot(member, Date.parse(opensAt) - 1)).toBe(false)
  })
})
