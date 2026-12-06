import { afterEach, describe, expect, it, vi } from 'vitest'
import {
  receiveSyncBroadcast,
  receiveSyncResponse,
} from '@/sync/engine/receive'
import {
  GET_SYNC,
  PAUSE,
  PLAY,
  V,
  alignedEngine,
  onEpisode,
  openTab,
  report,
  seek,
  snapshot,
  startEngine,
  state,
  videoOf,
} from '@/sync/engine/test-fixtures'

// SPEC-FDH-233-sync-engine §2 「상태 받기」 · §5 store — 버전·같은 버전·위치 칸과 전체 칸·본 바뀜.

/** `/topic/rooms/{id}/sync` 봉투(계약 4-4). */
function envelope(payload: unknown) {
  return {
    eventId: 'e_0192b3c45d6e7f809a1b2c3d4e5f6a7c',
    type: 'sync.state',
    roomId: 'r_00000000000070008000000000000101',
    at: '2026-09-30T12:00:00.124Z',
    payload,
  }
}

afterEach(() => vi.useRealTimers())

describe('createSyncEngine', () => {
  it('v PLAYING 724,000 뒤 v+1 PAUSED 724,500이 오면 v+1을 채택하고 기준은 724,500에 고정된다 — #1', () => {
    const { engine } = startEngine()
    engine.applyState(state(), 'broadcast', 0)

    engine.applyState(
      state({
        syncVersion: V + 1,
        status: 'PAUSED',
        positionMs: 724_500,
        cause: 'pause',
      }),
      'broadcast',
      500,
    )

    expect(engine.view(500).room?.status).toBe('PAUSED')
    expect(engine.view(500).room?.referenceMs).toBe(724_500)
    expect(engine.view(60_000).room?.referenceMs).toBe(724_500)
  })

  it('v+1을 적용한 뒤 낡은 v의 탐색 870,000이 늦게 오면 상태를 그대로 두고 명령 0 — #2', () => {
    const { engine } = alignedEngine(state())
    engine.applyState(
      state({
        syncVersion: V + 1,
        status: 'PAUSED',
        positionMs: 724_500,
        cause: 'pause',
      }),
      'broadcast',
      500,
    )

    const cmds = engine.applyState(
      state({ positionMs: 870_000, cause: 'seek' }),
      'broadcast',
      600,
    )

    expect(cmds).toStrictEqual([])
    expect(engine.view(600).room?.status).toBe('PAUSED')
    expect(engine.view(600).room?.referenceMs).toBe(724_500)
  })

  it('같은 버전은 기준을 바꾸지 않는다 — 5,000의 729,400·6,000의 729,900에도 처음 받은 기준대로 729,000·730,000, 명령 0 — #3', () => {
    const { engine } = alignedEngine(state())

    const at5000 = engine.applyState(
      state({ positionMs: 729_400, cause: 'tick' }),
      'broadcast',
      5_000,
    )
    expect(engine.view(5_000).room?.referenceMs).toBe(729_000)

    const at6000 = engine.applyState(
      state({ positionMs: 729_900, cause: 'tick' }),
      'broadcast',
      6_000,
    )
    expect(engine.view(6_000).room?.referenceMs).toBe(730_000)
    expect([...at5000, ...at6000]).toStrictEqual([])
  })

  it('받은 뒤 PC 시계만 180,000ms 앞으로 가도 기준 위치는 그대로다 — #4', () => {
    vi.useFakeTimers()
    vi.setSystemTime(new Date('2026-10-01T12:00:00.000Z'))
    const { engine } = startEngine()
    engine.applyState(state(), 'broadcast', 0)
    const before = engine.view(1_000).room?.referenceMs

    vi.setSystemTime(Date.now() + 180_000)

    expect(before).toBe(725_000)
    expect(engine.view(1_000).room?.referenceMs).toBe(before)
  })

  it('추정 725,000일 때 v+1 PAUSED 724,000이 오면 뒤로 가도 받아들이고 흐르지 않는다 — #5', () => {
    const { engine } = startEngine()
    engine.applyState(state(), 'broadcast', 0)
    expect(engine.view(1_000).room?.referenceMs).toBe(725_000)

    engine.applyState(
      state({ syncVersion: V + 1, status: 'PAUSED', cause: 'pause' }),
      'broadcast',
      1_000,
    )

    expect(engine.view(1_000).room?.referenceMs).toBe(724_000)
    expect(engine.view(30_000).room?.referenceMs).toBe(724_000)
  })

  it('6화를 보던 중 v+1로 1화 0 PREPARING이 오면 앞 회차여도 채택하고 1화 주소를 연다 — #6', () => {
    const { engine } = alignedEngine(state(onEpisode(6)))

    const cmds = engine.applyState(
      state({
        ...onEpisode(1),
        syncVersion: V + 1,
        status: 'PREPARING',
        positionMs: 0,
        cause: 'tick',
      }),
      'broadcast',
      1_000,
    )

    expect(cmds).toStrictEqual([openTab(1)])
    expect(engine.view(1_000).room?.episode.cowatchEpisodeId).toBe(521)
    expect(engine.view(1_000).me.video).toBe('finding')
    // 1화에 닿으면 맞춤을 마치지만 입장·재연결 맞춤이 아니라 맞춤 안내는 남기지 않는다.
    const landed = engine.onPlayer(
      report(0, { videoId: videoOf(1), paused: true }),
      3_000,
    )
    expect(landed).toStrictEqual([])
    expect(engine.view(3_000).me.video).toBe('match')
    expect(engine.view(3_000).me.alignedAtMs).toBe(0)
  })

  it('방송 값 밖의 status ENDED는 방송·REST 모두 버리고 상태 v를 둔다 — #8', () => {
    const { engine } = alignedEngine(state())
    const ended = {
      ...state({ syncVersion: V + 1, positionMs: 725_100, cause: 'pause' }),
      status: 'ENDED',
    }

    const cmds = [
      ...receiveSyncBroadcast(engine, envelope(ended), 1_100),
      ...receiveSyncResponse(engine, ended, 1_300),
    ]

    expect(cmds).toStrictEqual([])
    expect(engine.view(1_300).room?.status).toBe('PLAYING')
    expect(engine.view(1_300).room?.referenceMs).toBe(725_300)
    // 버전도 v 그대로다 — 제대로 된 v+1은 새 버전으로 받는다.
    engine.applyState(
      state({ syncVersion: V + 1, status: 'PAUSED', positionMs: 725_400 }),
      'broadcast',
      1_400,
    )
    expect(engine.view(1_400).room?.status).toBe('PAUSED')
  })

  it('positionMs가 문자열 "724000"이거나 syncVersion이 없으면 버리고 명령 0 — #9', () => {
    const { engine } = alignedEngine(state())
    const stringPosition = {
      ...state({ syncVersion: V + 1, positionMs: 0, cause: 'seek' }),
      positionMs: '724000',
    }
    const noVersion = Object.fromEntries(
      Object.entries(state({ positionMs: 870_000, cause: 'seek' })).filter(
        ([key]) => key !== 'syncVersion',
      ),
    )

    const cmds = [
      ...receiveSyncBroadcast(engine, envelope(stringPosition), 1_000),
      ...receiveSyncBroadcast(engine, envelope(noVersion), 1_000),
      ...receiveSyncResponse(engine, stringPosition, 1_000),
      ...engine.onSnapshot(snapshot(noVersion, 'requested', 1_000), 1_000),
    ]

    expect(cmds).toStrictEqual([])
    expect(engine.view(1_000).room?.referenceMs).toBe(725_000)
  })

  it('payload에 모르는 칸 foo가 있어도 정상 채택한다 — #10', () => {
    const { engine } = alignedEngine(state())

    const cmds = receiveSyncBroadcast(
      engine,
      envelope({
        ...state({ syncVersion: V + 1, positionMs: 870_000, cause: 'seek' }),
        foo: 1,
      }),
      1_000,
    )

    expect(engine.view(1_000).room?.referenceMs).toBe(870_000)
    expect(cmds).toStrictEqual([seek(870_000)])
  })

  it('입장 스냅샷은 sync가 null이든 여섯 칸 v PLAYING 724,000이든 GET 1회, 응답 전 room은 null — #11', () => {
    const empty = startEngine().engine
    const positioned = startEngine().engine

    const withoutSync = empty.onSnapshot(snapshot(null, 'watch', 0), 0)
    const withSync = positioned.onSnapshot(snapshot(state(), 'watch', 0), 0)

    expect(withoutSync).toStrictEqual([GET_SYNC])
    expect(withSync).toStrictEqual([GET_SYNC])
    expect(empty.view(0).room).toBeNull()
    expect(positioned.view(0).room).toBeNull()
    // 위치 상태만 있어도 맞춤은 한다 — 첫 보고에 기준 724,000으로 간다.
    expect(positioned.onPlayer(report(0, { paused: true }), 0)).toStrictEqual([
      seek(724_000),
      PLAY,
    ])
  })

  it('스냅샷 sync에 전체 칸이 실려 와도 위치 상태로만 받아 room은 null이고 재생 상태·완료·안내는 조회 응답으로 정한다 — 위치 상태', () => {
    const { engine } = startEngine()
    const full = state({
      status: 'AD',
      positionMs: 724_000,
      completed: false,
      hostReporting: false,
      cause: 'silence',
    })

    const cmds = engine.onSnapshot(
      { reason: 'watch', snapshot: {}, sync: full, receivedAtMs: 0 },
      0,
    )
    engine.onPlayer(report(724_000, { paused: true }), 0)
    const before = engine.view(0)
    engine.applyState(full, 'rest', 100)

    expect(cmds).toStrictEqual([GET_SYNC])
    expect(before.room).toBeNull()
    expect(before.notice).toBeNull()
    expect(engine.view(100).room?.status).toBe('AD')
    expect(engine.view(100).notice).toStrictEqual({ kind: 'host-silent' })
  })

  it('t=0 REST v PLAYING 724,000 뒤 t=300 방송 같은 v 724,400이면 기준은 처음 받은 기준대로 724,300이고 명령 0 — #12', () => {
    const { engine } = startEngine()
    engine.applyState(state({ cause: 'seek' }), 'rest', 0)

    const cmds = engine.applyState(
      state({ positionMs: 724_400, cause: 'tick' }),
      'broadcast',
      300,
    )

    expect(cmds).toStrictEqual([])
    expect(engine.view(300).room?.referenceMs).toBe(724_300)
  })

  it('다시 받은 스냅샷이 같은 버전이면 GET·명령 0에 room 그대로, 새 버전 875,000이면 기준만 고치고 room null·GET 1회·명령 0, 그 버전 응답 changeVersion v+1에 전체 맞춤 seek 875,000 — #119', () => {
    const { engine } = alignedEngine(state())

    const same = engine.onSnapshot(snapshot(state(), 'requested', 1_000), 1_000)
    const roomAfterSame = engine.view(1_000).room
    const newer = engine.onSnapshot(
      snapshot(
        state({ syncVersion: V + 1, positionMs: 875_000 }),
        'requested',
        2_000,
      ),
      2_000,
    )
    const roomAfterNewer = engine.view(2_000).room
    const response = engine.applyState(
      state({
        syncVersion: V + 1,
        positionMs: 875_000,
        changeVersion: V + 1,
        cause: 'seek',
      }),
      'rest',
      2_000,
    )

    expect(same).toStrictEqual([])
    expect(roomAfterSame?.status).toBe('PLAYING')
    expect(newer).toStrictEqual([GET_SYNC])
    expect(roomAfterNewer).toBeNull()
    expect(engine.view(2_000).me.alignedAtMs).toBe(0)
    // 같은 버전이라 빈 전체 칸만 채우지만, 본 바뀜보다 큰 changeVersion이라 조회 응답 줄로 전체 맞춤.
    expect(response).toStrictEqual([seek(875_000)])
    expect(engine.view(2_100).room?.status).toBe('PLAYING')
    expect(engine.view(2_100).room?.referenceMs).toBe(875_100)
  })

  it('새 버전 스냅샷 뒤 같은 버전 조회 응답이 changeVersion 그대로(하한에 걸려 저장만 한 tick)면 room만 채우고 명령 0 — #119', () => {
    const { engine } = alignedEngine(state())
    engine.onSnapshot(
      snapshot(
        state({ syncVersion: V + 1, positionMs: 729_000 }),
        'requested',
        5_000,
      ),
      5_000,
    )

    const response = engine.applyState(
      state({ syncVersion: V + 1, positionMs: 729_100, cause: 'tick' }),
      'rest',
      5_100,
    )

    expect(response).toStrictEqual([])
    expect(engine.view(5_100).room?.referenceMs).toBe(729_100)
  })

  it('입장 스냅샷 여섯 칸 v 724,000에 GET 1회·room null, t=200 첫 보고 724,100은 1초 안이라 명령 0·alignedAtMs 200, t=400 같은 버전 응답에 명령 0·room PLAYING 724,400 — #133', () => {
    const { engine } = startEngine()

    const atSnapshot = engine.onSnapshot(snapshot(state(), 'watch', 0), 0)
    const roomBefore = engine.view(0).room
    const atReport = engine.onPlayer(report(724_100), 200)
    const atResponse = engine.applyState(
      state({ positionMs: 724_400 }),
      'rest',
      400,
    )

    expect(atSnapshot).toStrictEqual([GET_SYNC])
    expect(roomBefore).toBeNull()
    expect(atReport).toStrictEqual([])
    expect(engine.view(200).me.alignedAtMs).toBe(200)
    expect(atResponse).toStrictEqual([])
    expect(engine.view(400).room?.status).toBe('PLAYING')
    expect(engine.view(400).room?.referenceMs).toBe(724_400)
  })

  it('입장 스냅샷으로 맞춘 뒤 t=400 응답이 새 버전 v+1 PAUSED 725,000·changeVersion v+1이면 1초 안이라 player/pause만, room PAUSED — #133', () => {
    const { engine } = startEngine()
    engine.onSnapshot(snapshot(state(), 'watch', 0), 0)
    engine.onPlayer(report(724_100), 200)

    const atResponse = engine.applyState(
      state({
        syncVersion: V + 1,
        status: 'PAUSED',
        positionMs: 725_000,
        changeVersion: V + 1,
      }),
      'rest',
      400,
    )

    expect(atResponse).toStrictEqual([PAUSE])
    expect(engine.view(400).room?.status).toBe('PAUSED')
    expect(engine.view(400).me.alignedAtMs).toBe(200)
  })

  it('stub — 스냅샷 syncVersion 1 5화 734,120 멈춤으로 첫 보고 0에서 seek 734,120, 그 사이 보고 없이 온 큰 버전 응답 5화 0 PREPARING에 seek 0·room PREPARING — #135', () => {
    const { engine } = startEngine()
    engine.onSnapshot(
      snapshot(
        state({ syncVersion: 1, status: 'PAUSED', positionMs: 734_120 }),
        'watch',
        0,
      ),
      0,
    )

    const atReport = engine.onPlayer(report(0, { paused: true }), 1_000)
    const atResponse = engine.applyState(
      state({ status: 'PREPARING', positionMs: 0 }),
      'rest',
      1_200,
    )

    expect(atReport).toStrictEqual([seek(734_120)])
    expect(atResponse).toStrictEqual([seek(0)])
    expect(engine.view(1_200).room?.status).toBe('PREPARING')
  })

  it('stub — 스냅샷보다 작은 syncVersion 0 응답은 버리고 room은 null 그대로 — #135', () => {
    const { engine } = startEngine()
    engine.onSnapshot(
      snapshot(
        state({ syncVersion: 1, status: 'PAUSED', positionMs: 734_120 }),
        'watch',
        0,
      ),
      0,
    )
    engine.onPlayer(report(0, { paused: true }), 1_000)

    const atResponse = engine.applyState(
      state({ syncVersion: 0, status: 'PREPARING', positionMs: 0 }),
      'rest',
      1_200,
    )

    expect(atResponse).toStrictEqual([])
    expect(engine.view(1_200).room).toBeNull()
    expect(engine.view(1_200).me.positionMs).toBe(0)
  })

  it('새 버전 requested v+1 875,000에 GET 1회, 응답 없이 t=5,000 tick 방송 v+2가 오면 room을 채우고 명령 0, GET은 다시 부르지 않는다 — #136', () => {
    const { engine } = alignedEngine(state())

    const atSnapshot = engine.onSnapshot(
      snapshot(
        state({ syncVersion: V + 1, positionMs: 875_000 }),
        'requested',
        1_000,
      ),
      1_000,
    )
    const roomBefore = engine.view(4_999).room
    const atTick = engine.applyState(
      state({ syncVersion: V + 2, positionMs: 879_000, cause: 'tick' }),
      'broadcast',
      5_000,
    )
    const later = engine.tick(20_000)

    expect(atSnapshot).toStrictEqual([GET_SYNC])
    expect(roomBefore).toBeNull()
    expect(atTick).toStrictEqual([])
    expect(engine.view(5_000).room?.status).toBe('PLAYING')
    expect(later).toStrictEqual([])
  })

  it('재연결 상한 조회 응답 v+1 뒤 늦게 온 resubscribed v+2는 GET 없이 전체 맞춤·room null, 같은 버전 seek 방송 v+2에 room을 채우고 명령 0 — #136', () => {
    const { engine, roomFacts } = alignedEngine(state())
    engine.onRoom({ ...roomFacts, connection: 'reconnecting' }, 1_000)
    engine.onRoom(roomFacts, 3_000)
    const overdue = engine.tick(8_000)
    engine.applyState(
      state({ syncVersion: V + 1, positionMs: 732_000 }),
      'rest',
      8_100,
    )

    const late = engine.onSnapshot(
      snapshot(
        state({ syncVersion: V + 2, positionMs: 900_000 }),
        'resubscribed',
        9_000,
      ),
      9_000,
    )
    const roomAfterLate = engine.view(9_000).room
    const broadcast = engine.applyState(
      state({ syncVersion: V + 2, positionMs: 900_500, cause: 'seek' }),
      'broadcast',
      9_500,
    )

    expect(overdue).toStrictEqual([GET_SYNC])
    expect(late).toStrictEqual([seek(900_000)])
    expect(roomAfterLate).toBeNull()
    expect(broadcast).toStrictEqual([])
    expect(engine.view(9_500).room?.status).toBe('PLAYING')
  })
})
