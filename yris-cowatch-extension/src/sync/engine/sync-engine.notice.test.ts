import { describe, expect, it } from 'vitest'
import {
  PAUSE,
  PLAY,
  V,
  alignedEngine,
  report,
  seek,
  startEngine,
  state,
  tabCmds,
} from '@/sync/engine/test-fixtures'

// SPEC-FDH-233-sync-engine §2 「방송 적용」(버퍼링·광고)·「참가자 안내」 · §5 안내 표시.

describe('createSyncEngine — 방장 버퍼링·광고 방송', () => {
  it('나 728,000 재생 중 buffer 방송 v+1 BUFFERING 725,000이 오면 받을 때 pause·seek 725,000, 기준 725,000 고정, notice host-buffering — #139', () => {
    const { engine } = alignedEngine(state())
    engine.onPlayer(report(728_000), 1_000)

    const cmds = engine.applyState(
      state({
        syncVersion: V + 1,
        status: 'BUFFERING',
        positionMs: 725_000,
        cause: 'buffer',
      }),
      'broadcast',
      1_000,
    )

    expect(cmds).toStrictEqual([PAUSE, seek(725_000)])
    expect(engine.view(5_000).room?.referenceMs).toBe(725_000)
    expect(engine.view(5_000).notice).toStrictEqual({ kind: 'host-buffering' })
  })

  it('139 뒤 play 방송 v+2 PLAYING 725,000이면 player/play만·notice null, 720,000에 멈춰 있던 사람도 자기 위치에서 play만 — #140', () => {
    for (const mine of [725_000, 720_000]) {
      const { engine } = alignedEngine(state())
      engine.onPlayer(report(728_000), 1_000)
      engine.applyState(
        state({
          syncVersion: V + 1,
          status: 'BUFFERING',
          positionMs: 725_000,
          cause: 'buffer',
        }),
        'broadcast',
        1_000,
      )
      engine.onPlayer(report(mine, { paused: true }), 2_000)

      const cmds = engine.applyState(
        state({ syncVersion: V + 2, positionMs: 725_000, cause: 'play' }),
        'broadcast',
        3_000,
      )

      expect(cmds).toStrictEqual([PLAY])
      expect(engine.view(3_000).notice).toBeNull()
    }
  })

  it('나 720,000 재생 → ad 방송 v+1 AD 724,000에 명령 0·host-ad → 보고 724,100에 pause·seek 724,000 → ad 방송 v+2 PLAYING에 play·notice null — #141', () => {
    const { engine } = alignedEngine(state({ positionMs: 719_000 }))
    engine.onPlayer(report(720_000), 1_000)

    const onAd = engine.applyState(
      state({
        syncVersion: V + 1,
        status: 'AD',
        positionMs: 724_000,
        cause: 'ad',
      }),
      'broadcast',
      1_000,
    )
    const adNotice = engine.view(1_000).notice
    const reached = engine.onPlayer(report(724_100), 5_100)
    engine.onPlayer(report(724_000, { paused: true }), 5_350)
    const onAdEnd = engine.applyState(
      state({ syncVersion: V + 2, positionMs: 724_000, cause: 'ad' }),
      'broadcast',
      6_000,
    )

    expect(onAd).toStrictEqual([])
    expect(adNotice).toStrictEqual({ kind: 'host-ad' })
    expect(reached).toStrictEqual([PAUSE, seek(724_000)])
    expect(onAdEnd).toStrictEqual([PLAY])
    expect(engine.view(6_000).notice).toBeNull()
  })
})

describe('createSyncEngine — 참가자 안내', () => {
  it('방 상태 hostOnline 거짓·hostAwaySince 10,000이면 t=11,000 host-away 59,000, t=70,000 숫자 없음, hostOnline 참이면 null — #164', () => {
    const { engine, roomFacts } = alignedEngine(state())
    engine.onRoom(
      { ...roomFacts, hostOnline: false, hostAwaySince: 10_000 },
      10_000,
    )

    const at11 = engine.view(11_000).notice
    const at70 = engine.view(70_000).notice
    engine.onRoom(roomFacts, 71_000)

    expect(at11).toStrictEqual({ kind: 'host-away', remainingMs: 59_000 })
    expect(at70).toStrictEqual({ kind: 'host-away', remainingMs: null })
    expect(engine.view(71_000).notice).toBeNull()
  })

  it('유예 중 입장 — hostAwaySince null이거나 room이 아직 null(hostGraceMs 모름)이면 숫자 없이 host-away — #165', () => {
    const known = alignedEngine(state())
    known.engine.onRoom(
      { ...known.roomFacts, hostOnline: false, hostAwaySince: null },
      1_000,
    )
    const entering = startEngine()
    entering.engine.onRoom(
      { ...entering.roomFacts, hostOnline: false, hostAwaySince: 500 },
      1_000,
    )

    expect(known.engine.view(1_000).notice).toStrictEqual({
      kind: 'host-away',
      remainingMs: null,
    })
    expect(entering.engine.view(1_000).room).toBeNull()
    expect(entering.engine.view(1_000).notice).toStrictEqual({
      kind: 'host-away',
      remainingMs: null,
    })
  })

  it('PLAYING → host-changed 방송 v+1(hostReporting 거짓)에 new-host·기준 흐름·명령 0 → silence v+2에도 new-host → newhost v+3(참)에 null·전체 맞춤 — #166', () => {
    const { engine } = alignedEngine(state())
    engine.onPlayer(report(725_000), 1_000)

    const changed = engine.applyState(
      state({
        syncVersion: V + 1,
        positionMs: 725_000,
        cause: 'host-changed',
        hostReporting: false,
        reportSeq: null,
      }),
      'broadcast',
      1_000,
    )
    const atChanged = engine.view(3_000)
    const silence = engine.applyState(
      state({
        syncVersion: V + 2,
        positionMs: 740_000,
        cause: 'silence',
        hostReporting: false,
        reportSeq: null,
      }),
      'broadcast',
      16_000,
    )
    const atSilence = engine.view(16_000).notice
    engine.onPlayer(report(741_000), 17_000)
    const newhost = engine.applyState(
      state({ syncVersion: V + 3, positionMs: 700_000, cause: 'newhost' }),
      'broadcast',
      17_000,
    )

    expect(changed).toStrictEqual([])
    expect(atChanged.notice).toStrictEqual({ kind: 'new-host' })
    expect(atChanged.room?.referenceMs).toBe(727_000)
    expect(silence).toStrictEqual([])
    expect(atSilence).toStrictEqual({ kind: 'new-host' })
    expect(newhost).toStrictEqual([seek(700_000)])
    expect(engine.view(17_000).notice).toBeNull()
  })

  it('PLAYING → silence 방송 v+1(hostReporting 거짓)에 host-silent·기준 흐름·명령 0 → tick v+2(참)에 null·명령 0 — #167', () => {
    const { engine } = alignedEngine(state())

    const silence = engine.applyState(
      state({
        syncVersion: V + 1,
        positionMs: 739_000,
        cause: 'silence',
        hostReporting: false,
      }),
      'broadcast',
      15_000,
    )
    const silent = engine.view(16_000)
    const tick = engine.applyState(
      state({ syncVersion: V + 2, positionMs: 742_000, cause: 'tick' }),
      'broadcast',
      18_000,
    )

    expect(silence).toStrictEqual([])
    expect(silent.notice).toStrictEqual({ kind: 'host-silent' })
    expect(silent.room?.referenceMs).toBe(740_000)
    expect(tick).toStrictEqual([])
    expect(engine.view(18_000).notice).toBeNull()
  })

  it('첫 보고 전 새 방 — 입장 조회 응답 PREPARING hostReporting 거짓·reportSeq null·cause null이면 notice null — #168', () => {
    const { engine } = startEngine()

    engine.applyState(
      state({
        status: 'PREPARING',
        positionMs: 0,
        hostReporting: false,
        reportSeq: null,
        cause: null,
      }),
      'rest',
      0,
    )

    expect(engine.view(0).notice).toBeNull()
  })

  it('안내 우선순위 — 끊김+silence+AD는 host-away, host-changed+silence는 new-host, silence+AD는 host-silent, AD는 host-ad, BUFFERING은 host-buffering — #169', () => {
    const silencedAd = state({
      syncVersion: V + 1,
      status: 'AD',
      cause: 'silence',
      hostReporting: false,
    })
    const away = alignedEngine(state())
    away.engine.applyState(silencedAd, 'broadcast', 1_000)
    away.engine.onRoom(
      { ...away.roomFacts, hostOnline: false, hostAwaySince: 1_000 },
      1_000,
    )
    const newHost = alignedEngine(state()).engine
    newHost.applyState(
      state({
        syncVersion: V + 1,
        cause: 'host-changed',
        hostReporting: false,
        reportSeq: null,
      }),
      'broadcast',
      1_000,
    )
    newHost.applyState(
      state({
        syncVersion: V + 2,
        cause: 'silence',
        hostReporting: false,
        reportSeq: null,
      }),
      'broadcast',
      2_000,
    )
    const silent = alignedEngine(state()).engine
    silent.applyState(silencedAd, 'broadcast', 1_000)
    const ad = alignedEngine(state()).engine
    ad.applyState(
      state({ syncVersion: V + 1, status: 'AD', cause: 'ad' }),
      'broadcast',
      1_000,
    )
    const buffering = alignedEngine(state()).engine
    buffering.applyState(
      state({ syncVersion: V + 1, status: 'BUFFERING', cause: 'buffer' }),
      'broadcast',
      1_000,
    )

    expect(
      [away.engine, newHost, silent, ad, buffering].map(
        (engine) => engine.view(2_000).notice?.kind,
      ),
    ).toStrictEqual([
      'host-away',
      'new-host',
      'host-silent',
      'host-ad',
      'host-buffering',
    ])
  })

  it('보고 중 방장에게는 hostOnline 거짓·silence 방송·AD 방송에도 notice null — #170', () => {
    const { engine, roomFacts } = alignedEngine(state(), { host: true })

    engine.onRoom(
      { ...roomFacts, hostOnline: false, hostAwaySince: 1_000 },
      1_000,
    )
    const away = engine.view(1_000).notice
    engine.onRoom(roomFacts, 1_100)
    const cmds = [
      ...engine.applyState(
        state({ syncVersion: V + 1, cause: 'silence', hostReporting: false }),
        'broadcast',
        2_000,
      ),
      ...engine.applyState(
        state({ syncVersion: V + 2, status: 'AD', cause: 'ad' }),
        'broadcast',
        3_000,
      ),
    ]

    expect(away).toBeNull()
    expect(engine.view(2_000).notice).toBeNull()
    expect(engine.view(3_000).notice).toBeNull()
    expect(tabCmds(cmds)).toStrictEqual([])
  })

  it('늦게 들어온 사람 — 입장 조회 응답 hostReporting 거짓·reportSeq 10·cause play면 host-silent, reportSeq null·cause play면 new-host, 그 뒤 silence(reportSeq null)에도 new-host — #173', () => {
    const late = startEngine().engine
    late.applyState(
      state({ cause: 'play', hostReporting: false, reportSeq: 10 }),
      'rest',
      0,
    )
    const replaced = startEngine().engine
    replaced.applyState(
      state({ cause: 'play', hostReporting: false, reportSeq: null }),
      'rest',
      0,
    )
    const replacedAtEntry = replaced.view(0).notice

    replaced.applyState(
      state({
        syncVersion: V + 1,
        cause: 'silence',
        hostReporting: false,
        reportSeq: null,
      }),
      'broadcast',
      15_000,
    )

    expect(late.view(0).notice).toStrictEqual({ kind: 'host-silent' })
    expect(replacedAtEntry).toStrictEqual({ kind: 'new-host' })
    expect(replaced.view(15_000).notice).toStrictEqual({ kind: 'new-host' })
  })
})
