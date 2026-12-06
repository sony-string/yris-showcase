import { describe, expect, it } from 'vitest'
import {
  AT_14_52,
  PAUSE,
  V,
  alignedEngine,
  causes,
  report,
  seek,
  tabCmds,
  state,
  videoOf,
} from '@/sync/engine/test-fixtures'

// SPEC-FDH-233-sync-engine §2 「차이와 「동기화」」·「앞섬 되돌림」 · §5 안정 구간.
// 「기준 724,000」은 t=0에 받은 PLAYING 724,000이거나 t=1,000에 기준이 724,000인 상태다.

describe('createSyncEngine', () => {
  it('기준 724,000에 보고 720,000이면 syncNeeded 참, diffMs −4,000 — #34', () => {
    const { engine } = alignedEngine(state({ positionMs: 723_000 }))

    engine.onPlayer(report(720_000), 1_000)

    expect(engine.view(1_000).me.syncNeeded).toBe(true)
    expect(engine.view(1_000).me.diffMs).toBe(-4_000)
  })

  it('기준 724,000에 보고 722,000이면 syncNeeded 거짓 — #35', () => {
    const { engine } = alignedEngine(state({ positionMs: 723_000 }))

    engine.onPlayer(report(722_000), 1_000)

    expect(engine.view(1_000).me.syncNeeded).toBe(false)
  })

  it('차이 −3,000 → −3,001 → −2,999이면 거짓 → 참 → 거짓 — #36', () => {
    const { engine } = alignedEngine(state())

    engine.onPlayer(report(722_000), 1_000)
    const at3000 = engine.view(1_000).me.syncNeeded
    engine.onPlayer(report(722_249), 1_250)
    const at3001 = engine.view(1_250).me.syncNeeded
    engine.onPlayer(report(722_501), 1_500)
    const at2999 = engine.view(1_500).me.syncNeeded

    expect([at3000, at3001, at2999]).toStrictEqual([false, true, false])
  })

  it('재생 중 버퍼링으로 724,000에 멈춘 보고도 위치로 판정한다 — 3,000ms 거짓, 3,250ms 참 — #37', () => {
    const { engine } = alignedEngine(state())
    const stuck = report(724_000, { buffering: true })

    engine.onPlayer(stuck, 3_000)
    const at3000 = engine.view(3_000).me.syncNeeded
    engine.onPlayer(stuck, 3_250)
    const at3250 = engine.view(3_250).me.syncNeeded

    expect(at3000).toBe(false)
    expect(at3250).toBe(true)
    expect(engine.view(3_250).me.diffMs).toBe(-3_250)
  })

  it('10초 되감은 보고 714,000이 바로 오면 그 보고에서 syncNeeded 참 — #38', () => {
    const { engine } = alignedEngine(state())

    engine.onPlayer(report(714_000), 500)

    expect(engine.view(500).me.syncNeeded).toBe(true)
  })

  it('4초 뒤에서 「동기화」하면 기준으로 seek하고 syncing 참, 다음 보고 diff −400에 syncing·syncNeeded 거짓 — #39', () => {
    const { engine } = alignedEngine(state({ positionMs: 723_000 }))
    engine.onPlayer(report(720_000), 1_000)

    const cmds = engine.act({ a: 'resync' }, 1_000)
    const syncingAfterPress = engine.view(1_000).me.syncing
    engine.onPlayer(report(723_850), 1_250)

    expect(cmds).toStrictEqual([seek(724_000)])
    expect(syncingAfterPress).toBe(true)
    expect(engine.view(1_000).me.alignedAtMs).toBe(0)
    expect(engine.view(1_250).me.diffMs).toBe(-400)
    expect(engine.view(1_250).me.syncing).toBe(false)
    expect(engine.view(1_250).me.syncNeeded).toBe(false)
  })

  it('방 PAUSED 892,000에 나 832,000 멈춤에서 「동기화」하면 seek 892,000만 하고 멈춤을 둔다 — #40', () => {
    const { engine } = alignedEngine(
      state({ status: 'PAUSED', positionMs: AT_14_52 }),
    )
    engine.onPlayer(report(832_000, { paused: true }), 1_000)

    const cmds = engine.act({ a: 'resync' }, 1_100)

    expect(cmds).toStrictEqual([seek(AT_14_52)])
  })

  it('「동기화」 뒤 5,000ms 동안 diff −3,500이면 5,000ms에 syncing 거짓, syncNeeded 참 — #41', () => {
    const { engine } = alignedEngine(state())
    engine.onPlayer(report(721_000), 1_000)
    engine.act({ a: 'resync' }, 1_000)

    for (let t = 1_250; t <= 5_750; t += 250) {
      engine.onPlayer(report(724_000 + t - 3_500), t)
    }
    const before = engine.view(5_999).me.syncing
    engine.tick(6_000)

    expect(before).toBe(true)
    expect(engine.view(6_000).me.syncing).toBe(false)
    expect(engine.view(6_000).me.syncNeeded).toBe(true)
  })

  it('보고 중 방장은 탭 보고가 기준보다 4,000 뒤·6,000 앞이어도, resync()를 불러도 diffMs null·syncNeeded 거짓·탭 명령 0 — #42', () => {
    const { engine } = alignedEngine(state({ positionMs: 723_000 }), {
      host: true,
    })

    const cmds = [
      ...engine.onPlayer(report(720_000), 1_000),
      ...engine.onPlayer(report(730_250), 1_250),
      ...engine.act({ a: 'resync' }, 1_300),
    ]
    const view = engine.view(1_300)

    expect(tabCmds(cmds)).toStrictEqual([])
    expect(view.me.diffMs).toBeNull()
    expect(view.me.syncNeeded).toBe(false)
    expect(view.me.syncing).toBe(false)
  })

  it('엔진이 seek 870,000한 뒤 옛 위치 720,000 보고는 판정하지 않고 870,100 보고부터 판정한다 — #43', () => {
    const { engine } = alignedEngine(state())
    engine.applyState(
      state({ syncVersion: V + 1, positionMs: 870_000, cause: 'seek' }),
      'broadcast',
      0,
    )

    engine.onPlayer(report(720_000), 250)
    const oldReport = engine.view(250).me
    engine.onPlayer(report(870_100), 500)

    expect(oldReport.syncNeeded).toBe(false)
    expect(oldReport.diffMs).toBeNull()
    expect(engine.view(500).me.diffMs).toBe(-400)
  })

  it('엔진이 seek 870,000한 뒤 보고가 계속 720,000이면 2,000ms까지 판정하지 않고 그 뒤 보고에서 syncNeeded 참 — #44', () => {
    const { engine } = alignedEngine(state())
    engine.applyState(
      state({ syncVersion: V + 1, positionMs: 870_000, cause: 'seek' }),
      'broadcast',
      0,
    )

    for (const t of [250, 1_000, 1_750]) engine.onPlayer(report(720_000), t)
    const resting = engine.view(1_750).me.syncNeeded
    engine.onPlayer(report(720_000), 2_000)

    expect(resting).toBe(false)
    expect(engine.view(2_000).me.syncNeeded).toBe(true)
  })

  it('기준 724,000에 보고 730,000 재생 중이면 기준으로 seek하고 재생은 두며 aheadCorrectedAtMs를 남긴다 — #45', () => {
    const { engine } = alignedEngine(state({ positionMs: 723_000 }))

    const cmds = engine.onPlayer(report(730_000), 1_000)

    expect(cmds).toStrictEqual([seek(724_000)])
    expect(engine.view(1_000).me.aheadCorrectedAtMs).toBe(1_000)
  })

  it('기준 724,000에 보고 728,000이면 명령 0 — #46', () => {
    const { engine } = alignedEngine(state({ positionMs: 723_000 }))

    const cmds = engine.onPlayer(report(728_000), 1_000)

    expect(cmds).toStrictEqual([])
    expect(engine.view(1_000).me.aheadCorrectedAtMs).toBeNull()
  })

  it('앞섬 5,000은 명령 0, 5,001은 player/seek — #47', () => {
    const { engine } = alignedEngine(state({ positionMs: 723_000 }))

    const at5000 = engine.onPlayer(report(729_000), 1_000)
    const at5001 = engine.onPlayer(report(729_251), 1_250)

    expect(at5000).toStrictEqual([])
    expect(at5001).toStrictEqual([seek(724_250)])
  })

  it('방 12:04 PLAYING에 넷플릭스에서 15:00으로 가면 기준 약 724,000으로 되돌린다 — #48', () => {
    const { engine } = alignedEngine(state({ positionMs: 723_000 }))

    const cmds = engine.onPlayer(report(900_000), 1_000)

    expect(cmds).toStrictEqual([seek(724_000)])
  })

  it('보고 중 방장이 넷플릭스에서 +10,000 가면(탭 보고 734,000) 탭 명령 0, SEND report seek 1회 — #49', () => {
    const { engine } = alignedEngine(state({ positionMs: 723_000 }), {
      host: true,
    })

    const cmds = engine.onPlayer(report(734_000), 1_000)

    expect(tabCmds(cmds)).toStrictEqual([])
    expect(causes(cmds)).toStrictEqual(['seek'])
  })

  it('방 PAUSED 892,000에서 넷플릭스로 재생해 892,250 재생 중이면 pause·seek 892,000 — #50', () => {
    const { engine } = alignedEngine(
      state({ status: 'PAUSED', positionMs: AT_14_52 }),
    )

    const cmds = engine.onPlayer(report(892_250), 250)

    expect(cmds).toStrictEqual([PAUSE, seek(AT_14_52)])
  })

  it('방 PAUSED 892,000에서 멈춘 채 900,000으로 가면 seek 892,000만 하고 멈춤을 둔다 — #51', () => {
    const { engine } = alignedEngine(
      state({ status: 'PAUSED', positionMs: AT_14_52 }),
    )

    const cmds = engine.onPlayer(report(900_000, { paused: true }), 250)

    expect(cmds).toStrictEqual([seek(AT_14_52)])
  })

  it('방 PAUSED 892,000에서 멈춘 채 895,000이면 명령 0 — #51', () => {
    const { engine } = alignedEngine(
      state({ status: 'PAUSED', positionMs: AT_14_52 }),
    )

    const cmds = engine.onPlayer(report(895_000, { paused: true }), 250)

    expect(cmds).toStrictEqual([])
  })

  it('준비중 0인데 넷플릭스가 이어보기로 600,000부터 재생하면 pause·seek 0 — #52', () => {
    const { engine } = alignedEngine(
      state({ status: 'PREPARING', positionMs: 0 }),
    )

    const cmds = engine.onPlayer(report(600_000), 1_000)

    expect(cmds).toStrictEqual([PAUSE, seek(0)])
  })

  it('다른 회차를 보면 900,000이어도 되돌리지 않는다 — #53', () => {
    const { engine } = alignedEngine(state())

    const cmds = engine.onPlayer(
      report(900_000, { videoId: videoOf(4) }),
      1_000,
    )

    expect(cmds).toStrictEqual([])
    expect(engine.view(1_000).me.video).toBe('other-episode')
  })
})
