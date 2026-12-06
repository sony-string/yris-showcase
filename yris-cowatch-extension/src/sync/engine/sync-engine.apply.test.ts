import { describe, expect, it } from 'vitest'
import { receiveSyncResponse } from '@/sync/engine/receive'
import {
  GET_SYNC,
  LOST,
  PAUSE,
  PLAY,
  V,
  alignedEngine,
  causes,
  onEpisode,
  openTab,
  report,
  reports,
  seek,
  snapshot,
  startEngine,
  state,
  tabCmds,
  videoOf,
} from '@/sync/engine/test-fixtures'

// SPEC-FDH-233-sync-engine §2 「입장·재연결 맞춤」·「방송 적용」 · §5 전체 맞춤·적용 표.

describe('createSyncEngine', () => {
  it('t=0 입장 스냅샷 playing 참 724,000에 GET 1회, 조회 응답 없이 t=3,000 첫 보고 0 멈춤이면 seek 727,000 → play, alignedAtMs 3,000 — #14', () => {
    const { engine } = startEngine()
    const onSnapshot = engine.onSnapshot(snapshot(state(), 'watch', 0), 0)

    const cmds = engine.onPlayer(report(0, { paused: true }), 3_000)

    expect(onSnapshot).toStrictEqual([GET_SYNC])
    expect(cmds).toStrictEqual([seek(727_000), PLAY])
    expect(engine.view(3_000).me.alignedAtMs).toBe(3_000)
  })

  it('같은 입장 스냅샷이 받은 시각 0으로 t=2,000에 도착해도 GET 1회, t=3,000 첫 보고에 seek 727,000 → play — #14', () => {
    const { engine } = startEngine()
    const onSnapshot = engine.onSnapshot(snapshot(state(), 'watch', 0), 2_000)

    const cmds = engine.onPlayer(report(0, { paused: true }), 3_000)

    expect(onSnapshot).toStrictEqual([GET_SYNC])
    expect(cmds).toStrictEqual([seek(727_000), PLAY])
    expect(engine.view(3_000).me.alignedAtMs).toBe(3_000)
  })

  it('입장 뒤 첫 보고가 726,400 재생 중이면 1초 안이고 이미 재생이라 명령 0 — #15', () => {
    const { engine } = startEngine()
    engine.onSnapshot(snapshot(state(), 'watch', 0), 0)

    const cmds = engine.onPlayer(report(726_400), 3_000)

    expect(cmds).toStrictEqual([])
  })

  it('입장 때 다른 회차면 방 회차를 열고, 그 회차에 닿아 맞춤을 마친 때 alignedAtMs를 남긴다 — 맞춤 안내', () => {
    const { engine } = startEngine()
    engine.onSnapshot(snapshot(state(), 'watch', 0), 0)

    const opened = engine.onPlayer(
      report(30_000, { videoId: videoOf(4) }),
      1_000,
    )
    const openedAt = engine.view(1_000).me.alignedAtMs
    const landed = engine.onPlayer(report(0, { paused: true }), 4_000)

    expect(opened).toStrictEqual([openTab(5)])
    expect(openedAt).toBeNull()
    expect(landed).toStrictEqual([seek(728_000), PLAY])
    expect(engine.view(4_000).me.alignedAtMs).toBe(4_000)
  })

  it('입장 때 영상이 없으면 첫 보고가 와서 맞출 때 alignedAtMs를 남긴다 — 맞춤 안내', () => {
    const { engine } = startEngine()
    engine.onSnapshot(snapshot(state(), 'watch', 0), 0)
    engine.onPlayer(LOST, 500)
    const lostAt = engine.view(500).me.alignedAtMs

    const cmds = engine.onPlayer(report(0, { paused: true }), 6_000)

    expect(lostAt).toBeNull()
    expect(cmds).toStrictEqual([seek(730_000), PLAY])
    expect(engine.view(6_000).me.alignedAtMs).toBe(6_000)
  })

  it('맞춘 뒤 지금 방이 아니게 됐다가 다시 지금 방이 되면 그때 맞춘 시각으로 alignedAtMs를 고친다 — 맞춤 안내', () => {
    const { engine } = alignedEngine(state())
    const entered = engine.view(0).me.alignedAtMs

    engine.setCurrent(false, 1_000)
    const shown = engine.setCurrent(true, 2_000)

    expect(entered).toBe(0)
    expect(shown).toStrictEqual([])
    expect(engine.view(2_000).me.alignedAtMs).toBe(2_000)
  })

  it('입장 맞춤이 링크 없음으로 끝나면 뒤이은 새 회차 맞춤도 alignedAtMs를 남기지 않는다 — 맞춤 안내', () => {
    const { engine } = startEngine()
    engine.onSnapshot(snapshot(state({ ott: null }), 'watch', 0), 0)
    engine.applyState(state({ ott: null }), 'rest', 0)
    engine.onPlayer(report(724_000), 500)
    const entered = engine.view(500)

    const opened = engine.applyState(
      state({
        ...onEpisode(6),
        syncVersion: V + 1,
        status: 'PAUSED',
        positionMs: 0,
        cause: 'episode',
      }),
      'broadcast',
      1_000,
    )
    const landed = engine.onPlayer(
      report(1_200, { videoId: videoOf(6) }),
      3_000,
    )

    expect(entered.room?.link).toBe('missing')
    expect(entered.me.alignedAtMs).toBeNull()
    expect(opened).toStrictEqual([openTab(6)])
    expect(landed).toStrictEqual([seek(0), PAUSE])
    expect(engine.view(3_000).me.alignedAtMs).toBeNull()
  })

  it('입장 맞춤이 「다음 화 대기중」으로 끝나면 뒤이은 새 회차 맞춤도 alignedAtMs를 남기지 않는다 — 맞춤 안내', () => {
    const { engine } = startEngine()
    engine.onSnapshot(snapshot(state({ positionMs: 1_490_000 }), 'watch', 0), 0)
    engine.applyState(state({ positionMs: 1_490_000 }), 'rest', 0)
    const entered = engine.onPlayer(
      report(1_485_000, { paused: true, ended: true }),
      0,
    )
    const waiting = engine.view(0).me

    const opened = engine.applyState(
      state({
        ...onEpisode(6),
        syncVersion: V + 1,
        status: 'PAUSED',
        positionMs: 0,
        cause: 'episode',
      }),
      'broadcast',
      1_000,
    )
    const landed = engine.onPlayer(
      report(1_200, { videoId: videoOf(6) }),
      3_000,
    )

    expect(entered).toStrictEqual([])
    expect(waiting.waitingNext).toBe(true)
    expect(waiting.alignedAtMs).toBeNull()
    expect(opened).toStrictEqual([openTab(6)])
    expect(landed).toStrictEqual([seek(0), PAUSE])
    expect(engine.view(3_000).me.alignedAtMs).toBeNull()
  })

  it('방송의 전체 맞춤이 seek 없이 끝나도 alignedAtMs를 남기지 않는다 — 맞춤 안내', () => {
    const { engine } = alignedEngine(state())
    engine.onPlayer(report(725_000), 1_000)

    const cmds = engine.applyState(
      state({ syncVersion: V + 1, positionMs: 725_100, cause: 'seek' }),
      'broadcast',
      1_000,
    )

    expect(cmds).toStrictEqual([])
    expect(engine.view(1_000).me.alignedAtMs).toBe(0)
  })

  it('1분 뒤에서 보던 중 끊겼다가 resubscribed 스냅샷 playing 참 724,000이 오면 GET 1회·seek 724,000, 버튼 없음, 같은 버전 응답에 명령 0 — #16', () => {
    const { engine, roomFacts } = alignedEngine(state({ positionMs: 600_000 }))
    engine.onPlayer(report(541_000), 1_000)
    expect(engine.view(1_000).me.syncNeeded).toBe(true)
    engine.onRoom({ ...roomFacts, connection: 'reconnecting' }, 2_000)
    engine.onPlayer(report(663_900), 4_900)
    engine.onRoom({ ...roomFacts, connection: 'ready' }, 5_000)

    const cmds = engine.onSnapshot(
      snapshot(state({ syncVersion: V + 1 }), 'resubscribed', 5_000),
      5_000,
    )
    const response = engine.applyState(
      state({ syncVersion: V + 1, positionMs: 724_100 }),
      'rest',
      5_100,
    )

    expect(cmds).toStrictEqual([GET_SYNC, seek(724_000)])
    expect(response).toStrictEqual([])
    expect(engine.view(5_100).room?.status).toBe('PLAYING')
    expect(engine.view(5_000).me.syncNeeded).toBe(false)
    expect(engine.view(5_000).me.alignedAtMs).toBe(5_000)
  })

  it('같은 버전 resubscribed 스냅샷이어도 끊긴 동안 1분 뒤로 밀린 참가자를 724,000으로 맞추고 GET 1회, 같은 버전 응답에 명령 0 — #16', () => {
    const { engine, roomFacts } = alignedEngine(state({ positionMs: 719_000 }))
    engine.onPlayer(report(660_000), 1_000)
    expect(engine.view(1_000).me.syncNeeded).toBe(true)
    engine.onRoom({ ...roomFacts, connection: 'reconnecting' }, 2_000)
    engine.onPlayer(report(663_900), 4_900)
    engine.onRoom({ ...roomFacts, connection: 'ready' }, 5_000)

    const cmds = engine.onSnapshot(
      snapshot(state({ positionMs: 724_000 }), 'resubscribed', 5_000),
      5_000,
    )
    const response = engine.applyState(
      state({ positionMs: 724_100 }),
      'rest',
      5_100,
    )

    expect(cmds).toStrictEqual([GET_SYNC, seek(724_000)])
    expect(response).toStrictEqual([])
    expect(engine.view(5_000).me.syncNeeded).toBe(false)
    expect(engine.view(5_000).me.alignedAtMs).toBe(5_000)
  })

  it('끊긴 동안 지금 방이 되면 연결 값이 ready로 돌아와도 맞추지 않고 resubscribed 스냅샷으로 한 번만 맞춘다 — 재연결 맞춤', () => {
    const { engine, roomFacts } = alignedEngine(state(), { current: false })
    engine.onPlayer(report(665_000), 1_000)
    const down = { ...roomFacts, connection: 'reconnecting' as const }
    const up = { ...roomFacts, connection: 'ready' as const }

    const whileDown = [
      ...engine.onRoom(down, 2_000),
      ...engine.setCurrent(true, 3_000),
      ...engine.onPlayer(report(668_000), 4_000),
    ]
    const onReady = engine.onRoom(up, 5_000)
    const onSnapshot = engine.onSnapshot(
      snapshot(
        state({ syncVersion: V + 1, positionMs: 729_000 }),
        'resubscribed',
        5_000,
      ),
      5_000,
    )

    expect(tabCmds(whileDown)).toStrictEqual([])
    expect(tabCmds(onReady)).toStrictEqual([])
    expect(onSnapshot).toStrictEqual([GET_SYNC, seek(729_000)])
    expect(engine.view(5_000).me.alignedAtMs).toBe(5_000)
  })

  it('끊긴 동안 방 영상으로 돌아온 보고가 있어도 ready만으로는 맞추지 않고 같은 버전 resubscribed 스냅샷으로 한 번만 맞춘다 — 재연결 맞춤', () => {
    const { engine, roomFacts } = alignedEngine(state())
    engine.onPlayer(LOST, 1_000)

    const whileDown = [
      ...engine.onRoom({ ...roomFacts, connection: 'reconnecting' }, 2_000),
      ...engine.onPlayer(report(600_000), 3_000),
    ]
    const onReady = engine.onRoom({ ...roomFacts, connection: 'ready' }, 5_000)
    const onSnapshot = engine.onSnapshot(
      snapshot(state({ positionMs: 729_000 }), 'resubscribed', 5_000),
      5_000,
    )

    expect(whileDown).toStrictEqual([])
    expect(onReady).toStrictEqual([])
    expect(onSnapshot).toStrictEqual([GET_SYNC, seek(729_000)])
  })

  it('ready 뒤 스냅샷 전에 온 보고·방송은 판정·적용하지 않고 스냅샷으로 한 번 맞춘다 — #124', () => {
    const { engine, roomFacts } = alignedEngine(state())
    engine.onRoom({ ...roomFacts, connection: 'reconnecting' }, 1_000)
    engine.onRoom({ ...roomFacts, connection: 'ready' }, 3_000)

    const gap = [
      ...engine.onPlayer(report(760_000), 3_000),
      ...engine.applyState(
        state({ syncVersion: V + 1, positionMs: 870_000, cause: 'seek' }),
        'broadcast',
        3_100,
      ),
      ...engine.onPlayer(report(760_250), 3_250),
    ]
    const onSnapshot = engine.onSnapshot(
      snapshot(
        state({ syncVersion: V + 1, positionMs: 870_000 }),
        'resubscribed',
        3_100,
      ),
      3_300,
    )

    expect(gap).toStrictEqual([])
    expect(engine.view(3_250).me.aheadCorrectedAtMs).toBeNull()
    expect(onSnapshot).toStrictEqual([GET_SYNC, seek(870_200)])
  })

  it('resubscribed 스냅샷 sync가 null이면 GET 1회·스냅샷에 명령 0, 응답 v+1 PAUSED 725,100에 seek 725,100·pause, alignedAtMs 응답 시각 — #125', () => {
    const { engine, roomFacts } = alignedEngine(state())
    engine.onRoom({ ...roomFacts, connection: 'reconnecting' }, 1_500)
    const onReady = engine.onRoom({ ...roomFacts, connection: 'ready' }, 3_000)

    const onSnapshot = engine.onSnapshot(
      snapshot(null, 'resubscribed', 3_000),
      3_000,
    )
    const onResponse = receiveSyncResponse(
      engine,
      state({
        syncVersion: V + 1,
        status: 'PAUSED',
        positionMs: 725_100,
        cause: 'pause',
      }),
      3_200,
    )

    expect(tabCmds(onReady)).toStrictEqual([])
    expect(onSnapshot).toStrictEqual([GET_SYNC])
    expect(tabCmds(onResponse)).toStrictEqual([seek(725_100), PAUSE])
    expect(engine.view(3_200).me.alignedAtMs).toBe(3_200)
  })

  it('조회 응답을 기다리는 중 새 버전 pause가 방송으로 먼저 와도 pause 줄을 겹쳐 내지 않고 전체 맞춤 seek·pause 한 번만 — 재연결 맞춤', () => {
    for (const first of ['broadcast', 'rest'] as const) {
      const { engine, roomFacts } = alignedEngine(state())
      engine.onRoom({ ...roomFacts, connection: 'reconnecting' }, 1_500)
      engine.onRoom({ ...roomFacts, connection: 'ready' }, 3_000)
      const onSnapshot = engine.onSnapshot(
        snapshot(null, 'resubscribed', 3_000),
        3_000,
      )
      const paused = state({
        syncVersion: V + 1,
        status: 'PAUSED',
        positionMs: 725_100,
        cause: 'pause',
      })
      const then = first === 'broadcast' ? 'rest' : 'broadcast'

      const onFirst = engine.applyState(paused, first, 3_100)
      const onThen = engine.applyState(paused, then, 3_200)

      expect(onSnapshot).toStrictEqual([GET_SYNC])
      expect(tabCmds(onFirst)).toStrictEqual([seek(725_100), PAUSE])
      expect(tabCmds(onThen)).toStrictEqual([])
    }
  })

  it('resubscribed 스냅샷 sync가 null이면 GET 1회·스냅샷에 명령 0, 같은 버전 응답으로 한 번 맞춘다 — #125', () => {
    const { engine, roomFacts } = alignedEngine(state())
    engine.onPlayer(report(665_000), 1_000)
    engine.onRoom({ ...roomFacts, connection: 'reconnecting' }, 2_000)
    engine.onPlayer(report(667_000), 3_000)
    const onReady = engine.onRoom({ ...roomFacts, connection: 'ready' }, 5_000)

    const onSnapshot = engine.onSnapshot(
      snapshot(null, 'resubscribed', 5_000),
      5_000,
    )
    const onResponse = engine.applyState(
      state({ positionMs: 729_200 }),
      'rest',
      5_200,
    )

    expect(onReady).toStrictEqual([])
    expect(onSnapshot).toStrictEqual([GET_SYNC])
    expect(onResponse).toStrictEqual([seek(729_200)])
    expect(engine.view(5_200).me.alignedAtMs).toBe(5_200)
  })

  it('ready 뒤 재연결 스냅샷이 4,999ms까지 없으면 기다리고 5,000ms에 조회 1회, 그 응답으로 한 번 맞춘 뒤 방송을 다시 적용한다 — #126', () => {
    const { engine, roomFacts } = alignedEngine(state())
    engine.onPlayer(report(665_000), 1_000)
    engine.onRoom({ ...roomFacts, connection: 'reconnecting' }, 2_000)
    engine.onRoom({ ...roomFacts, connection: 'ready' }, 3_000)

    const waiting = [
      ...engine.onPlayer(report(671_900), 7_900),
      ...engine.tick(7_999),
    ]
    const overdue = engine.tick(8_000)
    const answered = receiveSyncResponse(
      engine,
      state({ syncVersion: V + 1, positionMs: 732_000 }),
      8_200,
    )
    const alignedAt = engine.view(8_200).me.alignedAtMs
    const later = engine.tick(20_000)
    const sought = engine.applyState(
      state({ syncVersion: V + 2, positionMs: 870_000, cause: 'seek' }),
      'broadcast',
      21_000,
    )

    expect(waiting).toStrictEqual([])
    expect(overdue).toStrictEqual([GET_SYNC])
    expect(answered).toStrictEqual([seek(732_000)])
    expect(alignedAt).toBe(8_200)
    expect(later).toStrictEqual([])
    expect(sought).toStrictEqual([seek(870_000)])
  })

  it('끊긴 채 5,000ms가 지나도 조회하지 않고, 상한은 ready로 돌아온 8,000부터 세어 13,000에 조회 1회 — #130', () => {
    const { engine, roomFacts } = alignedEngine(state())
    engine.onRoom({ ...roomFacts, connection: 'reconnecting' }, 1_000)

    const whileDown = [6_000, 7_000, 8_000].flatMap((at) => engine.tick(at))
    const backUp = [
      ...engine.onRoom({ ...roomFacts, connection: 'ready' }, 8_000),
      ...engine.tick(12_999),
    ]
    const overdue = engine.tick(13_000)

    expect(whileDown).toStrictEqual([])
    expect(backUp).toStrictEqual([])
    expect(overdue).toStrictEqual([GET_SYNC])
  })

  it('ready 뒤 5,000ms 안에 재연결 스냅샷이 오면 그 스냅샷으로 맞추고 GET 1회, 5,000ms 뒤 상한 조회는 내지 않는다 — #127', () => {
    const { engine, roomFacts } = alignedEngine(state())
    engine.onRoom({ ...roomFacts, connection: 'reconnecting' }, 1_000)
    engine.onRoom({ ...roomFacts, connection: 'ready' }, 3_000)

    const onSnapshot = engine.onSnapshot(
      snapshot(
        state({ syncVersion: V + 1, positionMs: 730_000 }),
        'resubscribed',
        7_900,
      ),
      7_900,
    )
    const ticks = [8_000, 8_250, 20_000].flatMap((at) => engine.tick(at))

    expect(onSnapshot).toStrictEqual([GET_SYNC, seek(730_000)])
    expect(ticks).toStrictEqual([])
  })

  it('방장 — 상한 조회 응답 v+1 732,000으로 한 번 맞추고 도착 보고에 newhost 1회, 같은 상태의 늦은 resubscribed와 그 뒤 보고에 명령 0·newhost 더 없음 — #128', () => {
    const { engine, roomFacts } = alignedEngine(state(), { host: true })
    engine.onPlayer(report(665_000), 500)
    engine.onRoom({ ...roomFacts, connection: 'reconnecting' }, 1_000)
    engine.onRoom({ ...roomFacts, connection: 'ready' }, 3_000)
    const back = state({ syncVersion: V + 1, positionMs: 732_000 })

    const overdue = engine.tick(8_000)
    const answered = receiveSyncResponse(engine, back, 8_200)
    const firstReport = engine.onPlayer(report(732_100), 8_300)
    const lateSnapshot = engine.onSnapshot(
      snapshot(back, 'resubscribed', 9_000),
      9_000,
    )
    const nextReport = engine.onPlayer(report(733_050), 9_250)

    expect(overdue).toStrictEqual([GET_SYNC])
    expect(tabCmds(answered)).toStrictEqual([seek(732_000)])
    expect(causes(firstReport)).toStrictEqual(['newhost'])
    expect(reports(firstReport)[0]?.seq).toBe(1)
    expect(lateSnapshot).toStrictEqual([])
    expect(nextReport).toStrictEqual([])
    expect(engine.view(9_250).me.alignedAtMs).toBe(8_200)
  })

  it('상한 조회 응답보다 이번 재연결 스냅샷(playing 거짓 725,100)이 먼저 오면 그 스냅샷으로 seek·pause 한 번, GET 더 없음, 같은 상태 응답에 명령 0 — #129', () => {
    const { engine, roomFacts } = alignedEngine(state())
    engine.onRoom({ ...roomFacts, connection: 'reconnecting' }, 1_500)
    engine.onRoom({ ...roomFacts, connection: 'ready' }, 3_000)
    const paused = state({
      syncVersion: V + 1,
      status: 'PAUSED',
      positionMs: 725_100,
    })

    const overdue = engine.tick(8_000)
    const lateSnapshot = engine.onSnapshot(
      snapshot(paused, 'resubscribed', 8_100),
      8_100,
    )
    const answered = receiveSyncResponse(
      engine,
      { ...paused, cause: 'pause' },
      8_200,
    )

    expect(overdue).toStrictEqual([GET_SYNC])
    expect(lateSnapshot).toStrictEqual([seek(725_100), PAUSE])
    expect(answered).toStrictEqual([])
    expect(engine.view(8_200).me.alignedAtMs).toBe(8_100)
  })

  it('스냅샷을 기다리는 중 다시 끊기면 상한을 멈추고 다음 ready부터 5,000ms를 다시 센다 — 조회 뒤 끊겨도 같다 — #130', () => {
    const { engine, roomFacts } = alignedEngine(state())
    const down = { ...roomFacts, connection: 'reconnecting' as const }
    const up = { ...roomFacts, connection: 'ready' as const }
    engine.onPlayer(report(665_000), 500)
    engine.onRoom(down, 1_000)
    engine.onRoom(up, 3_000)

    const beforeGet = [
      ...engine.onRoom(down, 6_000),
      ...engine.tick(8_000),
      ...engine.onRoom(up, 10_000),
      ...engine.tick(14_999),
    ]
    const overdue = engine.tick(15_000)
    const afterGet = [
      ...engine.onRoom(down, 15_100),
      ...receiveSyncResponse(
        engine,
        state({ syncVersion: V + 1, positionMs: 739_000 }),
        15_200,
      ),
      ...engine.onRoom(up, 16_000),
    ]
    const onSnapshot = engine.onSnapshot(
      snapshot(
        state({ syncVersion: V + 1, positionMs: 739_000 }),
        'resubscribed',
        15_200,
      ),
      16_500,
    )

    expect(beforeGet).toStrictEqual([])
    expect(overdue).toStrictEqual([GET_SYNC])
    expect(afterGet).toStrictEqual([])
    expect(onSnapshot).toStrictEqual([GET_SYNC, seek(740_300)])
  })

  it('끊긴 동안 +8,000·−10,000 보고에 명령 0, syncNeeded는 직전 값 — #17', () => {
    const { engine, roomFacts } = alignedEngine(state())
    engine.onPlayer(report(720_500), 1_000)
    expect(engine.view(1_000).me.syncNeeded).toBe(true)

    const cmds = [
      ...engine.onRoom({ ...roomFacts, connection: 'reconnecting' }, 2_000),
      ...engine.onPlayer(report(734_000), 2_000),
      ...engine.onPlayer(report(716_250), 2_250),
    ]

    expect(cmds).toStrictEqual([])
    expect(engine.view(2_250).me.syncNeeded).toBe(true)
  })

  it('보고 중 방장이 끊긴 동안 넷플릭스에서 멈춰도 SEND 0(tick 포함), host.phase idle — #17', () => {
    const { engine, roomFacts } = alignedEngine(state(), { host: true })

    const cmds = [
      ...engine.onRoom({ ...roomFacts, connection: 'reconnecting' }, 1_000),
      ...engine.onPlayer(report(725_000, { paused: true }), 1_000),
      ...[2_000, 5_000, 10_000, 15_000].flatMap((at) => engine.tick(at)),
    ]

    expect(reports(cmds)).toStrictEqual([])
    expect(engine.view(15_000).host?.phase).toBe('idle')
  })

  it('PLAYING 중 seek 방송 870,000이 오면 player/seek 870,000, 재생은 그대로 — #21', () => {
    const { engine } = alignedEngine(state())
    engine.onPlayer(report(724_500), 500)

    const cmds = engine.applyState(
      state({ syncVersion: V + 1, positionMs: 870_000, cause: 'seek' }),
      'broadcast',
      500,
    )

    expect(cmds).toStrictEqual([seek(870_000)])
    // 방장 탐색에 따른 맞춤은 맞춤 안내(alignedAtMs)를 남기지 않는다 — 입장 맞춤의 0 그대로.
    expect(engine.view(500).me.alignedAtMs).toBe(0)
  })

  it('방 PAUSED 724,000에 나 664,000 멈춤일 때 play 방송이 오면 player/play만, syncNeeded 참·diff −60,000 — #22', () => {
    const { engine } = alignedEngine(state({ status: 'PAUSED' }))
    engine.onPlayer(report(664_000, { paused: true }), 1_000)

    const cmds = engine.applyState(
      state({ syncVersion: V + 1, cause: 'play' }),
      'broadcast',
      1_100,
    )

    expect(cmds).toStrictEqual([PLAY])
    expect(engine.view(1_100).me.syncNeeded).toBe(true)
    expect(engine.view(1_100).me.diffMs).toBe(-60_000)
  })

  it('1분 뒤에서 재생 중일 때 pause P 724,000이 오면 받을 때 명령 0, 723,900 보고도 0, 724,150 보고에 pause·seek 724,000 — #23', () => {
    const { engine } = alignedEngine(state({ positionMs: 723_000 }))
    engine.onPlayer(report(664_000), 1_000)

    const received = engine.applyState(
      state({ syncVersion: V + 1, status: 'PAUSED', cause: 'pause' }),
      'broadcast',
      1_000,
    )
    const before = engine.onPlayer(report(723_900), 60_900)
    const reached = engine.onPlayer(report(724_150), 61_150)

    expect(received).toStrictEqual([])
    expect(before).toStrictEqual([])
    expect(reached).toStrictEqual([PAUSE, seek(724_000)])
  })

  it('지연 동안 724,300까지 재생한 뒤 pause P 724,000이 오면 곧바로 pause·seek 724,000 — #24', () => {
    const { engine } = alignedEngine(state({ positionMs: 723_000 }))
    engine.onPlayer(report(724_300), 1_300)

    const cmds = engine.applyState(
      state({ syncVersion: V + 1, status: 'PAUSED', cause: 'pause' }),
      'broadcast',
      1_300,
    )

    expect(cmds).toStrictEqual([PAUSE, seek(724_000)])
  })

  it('혼자 664,000에 멈춰 있던 사람은 pause를 받을 때 명령 0, 넷플릭스에서 재생해 724,100이 되면 pause·seek 724,000 — #25', () => {
    const { engine } = alignedEngine(state({ positionMs: 723_000 }))
    engine.onPlayer(report(664_000, { paused: true }), 1_000)

    const received = engine.applyState(
      state({ syncVersion: V + 1, status: 'PAUSED', cause: 'pause' }),
      'broadcast',
      1_000,
    )
    const reached = engine.onPlayer(report(724_100), 61_100)

    expect(received).toStrictEqual([])
    expect(reached).toStrictEqual([PAUSE, seek(724_000)])
  })

  it('5화 PLAYING 중 episode 방송 6화 0 PAUSED가 오면 6화 주소를 열고 finding, 6화 보고 1,200 재생 중에 seek 0·pause — #26', () => {
    const { engine } = alignedEngine(state())

    const opened = engine.applyState(
      state({
        ...onEpisode(6),
        syncVersion: V + 1,
        status: 'PAUSED',
        positionMs: 0,
        cause: 'episode',
      }),
      'broadcast',
      1_000,
    )
    const findingView = engine.view(1_000).me.video
    const landed = engine.onPlayer(
      report(1_200, { videoId: videoOf(6) }),
      3_000,
    )

    expect(opened).toStrictEqual([openTab(6)])
    expect(findingView).toBe('finding')
    // 전체 맞춤 4단계 — seek 다음에 방 상태(멈춤)를 맞춘다(§5).
    expect(landed).toStrictEqual([seek(0), PAUSE])
    expect(engine.view(3_000).me.alignedAtMs).toBe(0)
  })

  it('interval·host-changed·silence 방송 v+1~v+3은 changeVersion 그대로라 탭 명령 0이고 기준만 고친다 — #28', () => {
    const { engine } = alignedEngine(state())
    engine.onPlayer(report(721_000), 1_000)

    const cmds = [
      ...engine.applyState(
        state({
          syncVersion: V + 1,
          positionMs: 725_000,
          cause: 'interval',
          reportIntervalMs: 30_000,
        }),
        'broadcast',
        1_000,
      ),
      ...engine.applyState(
        state({
          syncVersion: V + 2,
          positionMs: 726_000,
          cause: 'host-changed',
          hostReporting: false,
          reportSeq: null,
        }),
        'broadcast',
        2_000,
      ),
      ...engine.applyState(
        state({
          syncVersion: V + 3,
          positionMs: 727_000,
          cause: 'silence',
          hostReporting: false,
          reportSeq: null,
        }),
        'broadcast',
        3_000,
      ),
    ]

    expect(tabCmds(cmds)).toStrictEqual([])
    expect(engine.view(3_000).room?.referenceMs).toBe(727_000)
  })

  it('t=0 v PLAYING 724,000에 일부러 3초 뒤 721,000에서 보던 사람은 t=5,000 tick v+1 729,000에 명령 0, 기준만 729,000 — #29', () => {
    const { engine } = alignedEngine(state())
    engine.onPlayer(report(721_000), 0)

    const cmds = [
      ...engine.onPlayer(report(726_000), 5_000),
      ...engine.applyState(
        state({ syncVersion: V + 1, positionMs: 729_000, cause: 'tick' }),
        'broadcast',
        5_000,
      ),
    ]

    expect(cmds).toStrictEqual([])
    expect(engine.view(5_000).room?.referenceMs).toBe(729_000)
  })

  it('seek 방송 v+1 875,000을 놓친 뒤 t=5,000 tick v+2 880,000·changeVersion v+1이 오면 보고 729,000에서 전체 맞춤 seek 880,000 — #30', () => {
    const { engine } = alignedEngine(state())
    engine.onPlayer(report(729_000), 5_000)

    const cmds = engine.applyState(
      state({
        syncVersion: V + 2,
        positionMs: 880_000,
        changeVersion: V + 1,
        cause: 'tick',
      }),
      'broadcast',
      5_000,
    )

    expect(cmds).toStrictEqual([seek(880_000)])
    expect(engine.view(5_000).me.alignedAtMs).toBe(0)
  })

  it('모르는 cause rewind의 새 버전은 changeVersion v+1이면 전체 맞춤, 그대로면 명령 0 — #31', () => {
    const changed = alignedEngine(state()).engine
    const unchanged = alignedEngine(state()).engine
    changed.onPlayer(report(725_000), 1_000)
    unchanged.onPlayer(report(725_000), 1_000)
    const rewind = state({
      syncVersion: V + 1,
      positionMs: 700_000,
      cause: 'rewind',
    })

    const onChanged = changed.applyState(
      { ...rewind, changeVersion: V + 1 },
      'broadcast',
      1_000,
    )
    const onUnchanged = unchanged.applyState(rewind, 'broadcast', 1_000)

    expect(onChanged).toStrictEqual([seek(700_000)])
    expect(changed.view(1_000).me.alignedAtMs).toBe(0)
    expect(onUnchanged).toStrictEqual([])
  })

  it('조회 응답의 새 버전은 cause가 play여도 전체 맞춤을 하고 맞춤 안내는 남기지 않는다 — 적용 표 출처 rest', () => {
    const { engine } = alignedEngine(state())
    engine.onPlayer(report(725_000), 1_000)

    const cmds = receiveSyncResponse(
      engine,
      state({ syncVersion: V + 1, positionMs: 875_000, cause: 'play' }),
      1_000,
    )

    expect(cmds).toStrictEqual([seek(875_000)])
    expect(engine.view(1_000).me.alignedAtMs).toBe(0)
  })

  it('4화를 보던 참가자도 episode 방송 6화가 오면 6화 주소를 연다 — #32', () => {
    const { engine } = alignedEngine(state())
    engine.onPlayer(report(30_000, { videoId: videoOf(4) }), 1_000)

    const cmds = engine.applyState(
      state({
        ...onEpisode(6),
        syncVersion: V + 1,
        status: 'PAUSED',
        positionMs: 0,
        cause: 'episode',
      }),
      'broadcast',
      2_000,
    )

    expect(cmds).toStrictEqual([openTab(6)])
  })

  it('종료 회차 12화 532 PLAYING 중 completed 참 PAUSED(pause) 방송이 오면 보고 중 방장은 탭 명령 0, 이후 SEND 0 — #33', () => {
    const final = { ...onEpisode(12), finalEpisode: true }
    const { engine } = alignedEngine(
      state({ ...final, positionMs: 1_400_000 }),
      { host: true },
    )

    const done = engine.applyState(
      state({
        ...final,
        syncVersion: V + 1,
        status: 'PAUSED',
        positionMs: 1_400_500,
        completed: true,
        cause: 'pause',
      }),
      'broadcast',
      1_000,
    )
    const later = [
      ...engine.onPlayer(
        report(1_420_000, { videoId: videoOf(12), paused: true }),
        1_250,
      ),
      ...engine.tick(10_000),
    ]

    expect(done).toStrictEqual([])
    expect(later).toStrictEqual([])
  })

  it('재생 중인 참가자는 completed에 player/pause, 이후 보고에 명령 0 — #33', () => {
    const final = { ...onEpisode(12), finalEpisode: true }
    const { engine } = alignedEngine(state({ ...final, positionMs: 1_400_000 }))

    const done = engine.applyState(
      state({
        ...final,
        syncVersion: V + 1,
        status: 'PAUSED',
        positionMs: 1_400_500,
        completed: true,
        cause: 'pause',
      }),
      'broadcast',
      1_000,
    )
    const later = engine.onPlayer(
      report(1_420_000, { videoId: videoOf(12) }),
      1_250,
    )

    expect(done).toStrictEqual([PAUSE])
    expect(later).toStrictEqual([])
  })
})
