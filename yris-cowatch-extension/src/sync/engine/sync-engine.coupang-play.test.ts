import { describe, expect, it } from 'vitest'
import {
  COUPANG_PLAY_SNAPSHOT_BODY,
  COUPANG_PLAY_TITLE_ID,
  COUPANG_PLAY_VIDEO,
  PAUSE,
  alignedCoupangPlayEngine,
  coupangPlayReport,
  coupangPlayState,
  coupangPlayUrlOf,
  feed,
  reports,
  snapshot,
  startEngine,
  state,
  tabCmds,
} from '@/sync/engine/test-fixtures'
import type { Cmd } from '@/sync/engine/types'

/**
 * 쿠팡플레이 방 패널 판정(cowatch-extension#66 계약 §8). 쿠팡플레이 방은 TVING 방과 같은 링크 방이다 — 방 링크
 * 길이, 링크용 작품 조회, 앱 안 회차 바뀜(「다음 화」로 받기·되돌림), 짧은 끝. 방 C는 `test-fixtures.ts`
 * 「쿠팡플레이 방 고정값」(링크 1,440초, 탭 1,436,034ms).
 */

const EP1 = COUPANG_PLAY_VIDEO[5127] ?? ''
const EP2 = COUPANG_PLAY_VIDEO[5128] ?? ''
const EP3 = COUPANG_PLAY_VIDEO[5129] ?? ''
const opens = (cmds: Cmd[]) => cmds.filter((cmd) => cmd.to === 'open-tab')
const titleAsks = (cmds: Cmd[]) =>
  cmds.filter((cmd) => cmd.to === 'rest' && cmd.op === 'get-title')
const OPEN_EP1: Cmd = { to: 'open-tab', url: coupangPlayUrlOf(5127) }

/** 방 C 방장 — 1화 PLAYING `at`에서 입장 맞춤·작품 조회까지 마치고 보고 중. */
function hostAt(positionMs: number) {
  return alignedCoupangPlayEngine(coupangPlayState({ positionMs }), {
    host: true,
  }).engine
}

describe('방 OTT·조회(§2.5)', () => {
  it('스냅샷 provider COUPANG_PLAY면 방 OTT 쿠팡플레이, 입장 때 작품 조회 1회', () => {
    const { engine } = startEngine()
    const cmds = engine.onSnapshot(
      snapshot(state(), 'watch', 0, COUPANG_PLAY_SNAPSHOT_BODY),
      0,
    )

    expect(engine.view(0).provider).toBe('COUPANG_PLAY')
    expect(titleAsks(cmds)).toEqual([
      { to: 'rest', op: 'get-title', cowatchTitleId: COUPANG_PLAY_TITLE_ID },
    ])
  })

  it('스냅샷 키 없이 싱크 상태 ott.provider COUPANG_PLAY여도 방 OTT 쿠팡플레이', () => {
    const { engine } = startEngine()
    engine.onSnapshot(
      snapshot(coupangPlayState(), 'watch', 0, {
        anime: { cowatchTitleId: COUPANG_PLAY_TITLE_ID },
      }),
      0,
    )

    expect(engine.view(0).provider).toBe('COUPANG_PLAY')
  })
})

describe('방장 보고(§2.6)', () => {
  it('방 C 방장 보고에는 provider COUPANG_PLAY·회차 UUID가 있고 netflixVideoId 키가 없다', () => {
    const { engine, created } = alignedCoupangPlayEngine(
      coupangPlayState({ positionMs: 720_000 }),
      { host: true },
    )
    const ticked = engine.onPlayer(coupangPlayReport(725_000), 5_000)
    const bodies = [...reports(created), ...reports(ticked)]

    expect(bodies.map((body) => body.cause)).toEqual(['newhost', 'tick'])
    for (const body of bodies) {
      expect(body).toMatchObject({ provider: 'COUPANG_PLAY', videoId: EP1 })
      expect(body).not.toHaveProperty('netflixVideoId')
    }
  })
})

describe('끝 대기·90%는 링크 길이(§2.7)', () => {
  it('방 C 참가자는 링크 길이 1,440초 − 1초(1,439,000)에서 멈춘다 — 탭 길이(1,436,034)가 아니다', () => {
    const { engine } = alignedCoupangPlayEngine(
      coupangPlayState({ positionMs: 1_438_000 }),
    )

    const before = engine.onPlayer(coupangPlayReport(1_438_999), 999)
    expect(tabCmds(before)).toEqual([])

    const atLine = engine.onPlayer(coupangPlayReport(1_439_000), 1_000)
    expect(tabCmds(atLine)).toEqual([PAUSE])
  })

  it('방 C 방장은 내 위치가 1,296,000(링크 길이 × 0.9)부터 canNext', () => {
    const { engine } = alignedCoupangPlayEngine(
      coupangPlayState({ positionMs: 1_295_000 }),
      { host: true },
    )

    expect(engine.view(999).host?.canNext).toBe(false)
    expect(engine.view(1_000).host?.canNext).toBe(true)
    expect(engine.view(1_000).host?.nextAtMs).toBe(1_296_000)
  })
})

describe('광고·짧은 끝', () => {
  it('프리롤 광고(29초)가 끝난 광고 중 보고는 짧은 끝이 아니다 — 영상 없음이 되지 않는다', () => {
    const { engine } = alignedCoupangPlayEngine(
      coupangPlayState({ positionMs: 720_000 }),
    )

    engine.onPlayer(
      coupangPlayReport(29_017, {
        durationMs: 29_017,
        ended: true,
        paused: true,
        adPlaying: true,
      }),
      1_000,
    )

    expect(engine.view(1_000).me.video).not.toBe('none')
  })

  it('광고가 아닌데 링크 길이보다 한참 짧게 끝난 보고는 짧은 끝 — 영상 없음', () => {
    const { engine } = alignedCoupangPlayEngine(
      coupangPlayState({ positionMs: 170_000 }),
    )

    engine.onPlayer(
      coupangPlayReport(180_000, {
        durationMs: 180_000,
        ended: true,
        paused: true,
      }),
      10_000,
    )

    expect(engine.view(10_000).me.video).toBe('none')
  })

  it('방 만든 방장의 첫 보고가 프리롤 광고면 pause만 → 광고 동안 명령 0 → 광고 끝 보고에 기다리지 않고 pause → 멈춤 보고에 newhost PAUSED(provider COUPANG_PLAY) 1회', () => {
    const { engine } = startEngine({ host: true })
    const room = coupangPlayState({ status: 'PREPARING', positionMs: 0 })
    engine.onSnapshot(snapshot(room, 'watch', 0, COUPANG_PLAY_SNAPSHOT_BODY), 0)
    engine.applyState(room, 'rest', 0)
    const ad = { durationMs: 29_017, adPlaying: true }

    const first = engine.onPlayer(coupangPlayReport(0, ad), 100)
    const during = feed(engine, 350, 29_100, () => ({
      positionMs: 1_000,
      videoId: EP1,
      ...ad,
    }))
    const adEnded = engine.onPlayer(coupangPlayReport(500), 29_350)
    const arrived = engine.onPlayer(
      coupangPlayReport(520, { paused: true }),
      29_600,
    )

    expect(first).toStrictEqual([PAUSE])
    expect(during).toStrictEqual([])
    expect(adEnded).toStrictEqual([PAUSE])
    expect(
      reports([...first, ...during, ...adEnded, ...arrived]),
    ).toMatchObject([
      {
        seq: 1,
        cause: 'newhost',
        status: 'PAUSED',
        provider: 'COUPANG_PLAY',
        videoId: EP1,
      },
    ])
  })
})

describe('앱 안 회차 바뀜(§2.8)', () => {
  it('방장이 1,420,000에서 앱 안 다음 화(2화 0)로 가면 open-tab 0, episode 보고에 2화 UUID·provider COUPANG_PLAY', () => {
    const engine = hostAt(1_420_000)

    const cmds = [
      ...engine.onPlayer(coupangPlayReport(0, { videoId: EP2 }), 250),
      ...engine.tick(500),
    ]

    expect(opens(cmds)).toEqual([])
    expect(reports(cmds)).toEqual([
      expect.objectContaining({
        cause: 'episode',
        cowatchEpisodeId: 5127,
        provider: 'COUPANG_PLAY',
        videoId: EP2,
      }),
    ])
  })

  it('90% 지점 전(600,000)에 2화로 가면 1화 주소(/play/<UUID>/episode)로 open-tab 1회', () => {
    const engine = hostAt(600_000)

    const cmds = [
      ...engine.onPlayer(coupangPlayReport(0, { videoId: EP2 }), 250),
      ...feed(engine, 500, 5_000, () => ({ positionMs: 0, videoId: EP2 })),
    ]

    expect(opens(cmds)).toEqual([OPEN_EP1])
    expect(OPEN_EP1).toEqual({
      to: 'open-tab',
      url: `https://www.coupangplay.com/play/${EP1}/episode`,
    })
    expect(reports(cmds).map((body) => body.cause)).not.toContain('episode')
  })

  it('다음 화가 아닌 3화로 가면 1화로 open-tab 1회', () => {
    const engine = hostAt(1_420_000)

    const cmds = [
      ...engine.onPlayer(coupangPlayReport(0, { videoId: EP3 }), 250),
      ...feed(engine, 500, 5_000, () => ({ positionMs: 0, videoId: EP3 })),
    ]

    expect(opens(cmds)).toEqual([OPEN_EP1])
  })

  it('참가자 탭이 다른 회차를 보고하면 방 회차로 open-tab 1회', () => {
    const { engine } = alignedCoupangPlayEngine(
      coupangPlayState({ positionMs: 720_000 }),
    )

    const cmds = [
      ...engine.onPlayer(coupangPlayReport(0, { videoId: EP3 }), 250),
      ...feed(engine, 500, 5_000, () => ({ positionMs: 0, videoId: EP3 })),
    ]

    expect(opens(cmds)).toEqual([OPEN_EP1])
  })
})
