import { http, HttpResponse } from 'msw'
import {
  afterEach,
  beforeEach,
  describe,
  expect,
  it,
  onTestFinished,
} from 'vitest'
import { startRoomModule } from '@/lib/room/room-state'
import { server } from '@/mocks/server'
import { useOpenRoomsStore } from '@/stores/open-rooms-store'
import { flushMicrotasks } from '@/test/fake-chrome'
import {
  createHarness,
  deferred,
  jsonResponse,
  problemResponse,
  signedIn as connectionAccount,
  UNREACHABLE as CONNECTION_UNREACHABLE,
  type FakeWebSocket,
  type Harness,
} from '@/test/realtime-harness'
import { signedIn, UNREACHABLE, writeAccount } from '@/test/render-panel'
import {
  MINWOO,
  R,
  snapshotOf,
  viewerCount,
  youWereKicked,
} from '@/test/room-testbed'
import { panelSyncDeps } from '@/sync/engine/panel-sync'
import type { SyncStateFull } from '@/sync/engine/schemas'
import { startSyncController } from '@/sync/engine/sync-controller'
import { useSyncViewStore } from '@/sync/engine/sync-view-store'
import { RECONNECT_SNAPSHOT_WAIT_MS } from '@/sync/engine/sync-engine'
import { onEpisode, report, state, urlOf, V } from '@/sync/engine/test-fixtures'
import {
  FakePlayerChannel,
  lockValues,
  serveAccessToken,
} from '@/sync/engine/test-ports'

// 실제 모듈로 결선 — ext-connection `createRealtimeConnection`(가짜 소켓·STOMP 프레임) + ext-room
// `startRoomModule` + `panelSyncDeps`의 포트 고르기. 넷플릭스 탭만 가짜 PlayerChannel이고 `GET …/sync`는
// 골격 `apiFetch`가 MSW로 부른다. 방 R은 나(U3)가 방장이거나(방장 보고) 민우(U1)가 방장이고(참가자 적용)
// 스냅샷이 방 알림·싱크 두 목적지를 준다.
// 연결 모듈의 `GET /v1/rooms/{id}`(재연결·요청 스냅샷)는 하네스 `h.onApi`가 답한다.
// 스냅샷 `sync`는 위치 상태 여섯 칸이라(SD-17) 입장·재연결 스냅샷마다 엔진이 `GET …/sync`를 한 번
// 부르고 전체 칸(`view.room`)은 그 응답으로 채운다. 실제 패널은 `usePanelStartup`이 싱크 결선을
// ext-room(`startRoomModule`)보다 먼저 띄운다(sync-first) — 순서에 기대는 규칙은 둘 다 돌린다.

const ROOM_TOPIC = `/topic/rooms/${R}/room`
const SYNC_TOPIC = `/topic/rooms/${R}/sync`
const view = () => useSyncViewStore.getState().view

/** 끊긴 동안 놓친 상태 — 방장이 14:20에 멈췄다(v+1). 멈춤이라 기준 위치가 받은 시각과 무관하다. */
const MISSED = state({
  syncVersion: V + 1,
  status: 'PAUSED',
  positionMs: 860_000,
})
/** 놓친 상태로 맞춘 탭 명령 — 14:20으로 옮기고 멈춘다. */
const ALIGNED_TO_MISSED = [
  { type: 'player/seek', positionMs: 860_000 },
  { type: 'player/pause' },
]
/** 놓친 상태에 맞춘 뒤 탭 보고 — 14:20에 멈춰 있다. */
const PAUSED_AT_MISSED = report(860_000, { paused: true })

/** 방 R의 스냅샷 — 방 알림·싱크 두 목적지와 그때 `sync`. 방장은 나(U3) 또는 민우(U1). */
function roomSnapshot(sync: SyncStateFull, role: Role) {
  const host =
    role === 'host'
      ? { userId: 'U3', nickname: '영표', nicknameCode: '000412' }
      : {
          userId: MINWOO.userId,
          nickname: MINWOO.nickname,
          nicknameCode: MINWOO.nicknameCode,
        }
  return snapshotOf(R, {
    host,
    me: { userId: 'U3', isHost: role === 'host' },
    subscribe: [ROOM_TOPIC, SYNC_TOPIC],
    sync,
  })
}

type Role = 'host' | 'participant'

/** 재연결 뒤 방장 seek 방송 — v+2 PLAYING 14:30. 놓친 상태에 맞춘 참가자 탭에는 seek·play로 간다. */
function seekBroadcast(socket: FakeWebSocket): void {
  socket.message(SYNC_TOPIC, {
    eventId: 'e_sync_2',
    type: 'sync.state',
    roomId: R,
    at: '2026-10-01T12:00:00Z',
    payload: state({ syncVersion: V + 2, positionMs: 870_000, cause: 'seek' }),
  })
}

/** 엔진의 `GET …/sync`가 받은 방 ID(차례로). 답은 `syncAnswer`(입장 때는 `state()`). */
let syncGets: string[] = []
let syncAnswer: { body: SyncStateFull; gate?: Promise<unknown> } = {
  body: state(),
}

/** 이제부터 엔진의 `GET …/sync`가 답할 상태. `gate`가 있으면 그것이 풀릴 때 답한다. */
function serveSyncGet(body: SyncStateFull, gate?: Promise<unknown>): void {
  syncAnswer = gate === undefined ? { body } : { body, gate }
}

/** 입장 조회 뒤에 낸 `GET …/sync`. */
function syncGetsAfterEntry(): string[] {
  return syncGets.slice(1)
}

/** 소켓으로 나간 방장 보고 SEND의 `cause`를 차례로. */
function reportSends(socket: FakeWebSocket): string[] {
  return socket.commands('SEND').flatMap((frame) => {
    const body = JSON.parse(frame.body) as { type?: string; cause?: string }
    return body.type === 'report' ? [body.cause ?? ''] : []
  })
}

let h: Harness
let player: FakePlayerChannel
let stops: (() => void)[] = []

type StartOrder = 'room-first' | 'sync-first'

beforeEach(async () => {
  await writeAccount(signedIn('U3'))
  await serveAccessToken()
  syncGets = []
  syncAnswer = { body: state() }
  server.use(
    http.get('*/v1/rooms/:roomId/sync', async ({ params }) => {
      syncGets.push(String(params.roomId))
      const { body, gate } = syncAnswer
      await gate
      return HttpResponse.json(body)
    }),
  )
  h = createHarness({ account: connectionAccount('U3') })
  player = new FakePlayerChannel()
  stops = []
})

afterEach(() => {
  for (const stop of stops.reverse()) stop()
  h.dispose()
})

/** 연결 모듈이 그 방에 낸 스냅샷 이유를 차례로 적는다. */
function recordSnapshotReasons(roomId: string): string[] {
  const reasons: string[] = []
  stops.push(
    h.connection.onRoomSnapshot(roomId, (event) => reasons.push(event.reason)),
  )
  return reasons
}

/** MSW 응답(`apiFetch` → `fetch`)이 결선까지 닿게 마이크로태스크와 0ms 타이머를 비운다. */
async function settleFetch(): Promise<void> {
  await flushMicrotasks()
  await h.tick()
}

/** ext-room과 싱크 결선을 띄운다. 먼저 띄운 쪽이 연 방 목록 알림을 먼저 받는다. */
async function startPanel(order: StartOrder): Promise<void> {
  const startRoom = () => startRoomModule(h.connection)
  const startSync = () =>
    startSyncController({
      ...panelSyncDeps(h.connection),
      player,
      clock: () => Date.now(),
    })
  stops =
    order === 'room-first'
      ? [startRoom(), startSync()]
      : [startSync(), startRoom()]
  await flushMicrotasks()
}

/**
 * 방 R에 들어가 연결·구독 확인까지 — 입장 스냅샷 sync는 5화 PLAYING 12:04 여섯 칸이고, 엔진이 부른 입장
 * 조회(`GET …/sync` 1회)가 같은 상태로 전체 칸을 채운다.
 */
async function enter(
  role: Role,
  order: StartOrder = 'sync-first',
): Promise<FakeWebSocket> {
  await startPanel(order)
  const rooms = useOpenRoomsStore.getState()
  rooms.show(R)
  rooms.setSnapshot(R, roomSnapshot(state(), role))
  const socket = await h.connect('U3')
  socket.ackRoom(R)
  await h.tick()
  await settleFetch()
  return socket
}

const enterAsHost = (order?: StartOrder) => enter('host', order)
const enterAsParticipant = () => enter('participant')

describe('panelSyncDeps', () => {
  it('구독 확인 뒤 오는 입장 스냅샷을 엔진이 받아 GET …/sync 1회로 전체 칸을 채우고, 방 상태 연결 값과 방장이 화면 모델로 온다 — 실제 연결', async () => {
    await enterAsHost()

    expect(syncGets).toStrictEqual([R])
    expect(view()?.connection).toBe('ready')
    expect(view()?.role).toBe('host')
    expect(view()?.room?.status).toBe('PLAYING')
    expect(view()?.room?.episode.cowatchEpisodeId).toBe(525)
  })

  it('방장 첫 보고는 그 방 sync 목적지로 x-request-id를 단 report SEND가 되고, 같은 ID의 not-host 오류가 와도 화면 변화 0·다음 tick은 예정대로 — #118', async () => {
    const socket = await enterAsHost()
    player.tabSends(R, report(724_000))

    const [send] = socket.commands('SEND')
    const requestId = send?.headers['x-request-id'] ?? ''
    const before = view()
    socket.problem({
      type: 'not-host',
      status: 403,
      requestId,
      destination: `/app/rooms/${R}/sync`,
    })
    socket.problem({
      type: 'frame-rate-exceeded',
      status: 429,
      requestId: null,
      destination: `/app/rooms/${R}/sync`,
    })
    const afterProblem = view()
    await h.tick(5_000)

    expect(send?.headers.destination).toBe(`/app/rooms/${R}/sync`)
    expect(requestId).toMatch(/^[A-Za-z0-9]{8}$/)
    expect(JSON.parse(send?.body ?? '{}')).toMatchObject({
      type: 'report',
      cause: 'newhost',
      seq: 1,
    })
    expect(afterProblem?.host).toStrictEqual(before?.host)
    expect(afterProblem?.notice).toBeNull()
    expect(reportSends(socket)).toStrictEqual(['newhost', 'tick'])
  })

  it('참가자는 sync 목적지의 sync.state 방송을 받아 화면 모델과 탭 명령이 바뀐다 — 실제 연결', async () => {
    const socket = await enterAsParticipant()
    player.tabSends(R, report(724_000))
    const sentBefore = player.sentTo(R).length

    socket.message(SYNC_TOPIC, {
      eventId: 'e_sync_1',
      type: 'sync.state',
      roomId: R,
      at: '2026-10-01T12:00:00Z',
      payload: state({
        syncVersion: V + 1,
        positionMs: 870_000,
        cause: 'seek',
      }),
    })

    expect(view()?.room?.referenceMs).toBe(870_000)
    expect(player.sentTo(R).slice(sentBefore)).toStrictEqual([
      { type: 'player/seek', positionMs: 870_000 },
    ])
  })

  it('참가자 — 패널 문서가 hidden(visibilitychange)인 동안 6화 episode 방송은 탭을 열지 않고, visible로 돌아오면 6화를 1회 연다 — #183 실제 연결', async () => {
    const socket = await enterAsParticipant()
    player.tabSends(R, report(724_000))
    let visibility: DocumentVisibilityState = 'visible'
    Object.defineProperty(document, 'visibilityState', {
      configurable: true,
      get: () => visibility,
    })
    onTestFinished(() => {
      Reflect.deleteProperty(document, 'visibilityState')
    })
    const turn = (next: DocumentVisibilityState) => {
      visibility = next
      document.dispatchEvent(new Event('visibilitychange'))
    }

    turn('hidden')
    socket.message(SYNC_TOPIC, {
      eventId: 'e_sync_1',
      type: 'sync.state',
      roomId: R,
      at: '2026-10-01T12:00:00Z',
      payload: state({
        ...onEpisode(6),
        syncVersion: V + 1,
        status: 'PAUSED',
        positionMs: 0,
        cause: 'episode',
      }),
    })
    await h.tick(12_000)
    const openedWhileHidden = [...player.opened]
    turn('visible')

    expect(openedWhileHidden).toStrictEqual([])
    expect(player.opened).toStrictEqual([{ roomId: R, url: urlOf(6) }])
  })

  it.each<StartOrder>(['room-first', 'sync-first'])(
    '방장으로 PLAYING 방에 들어가면 「방장이 됨」이 아니고 탭 잠금 끔이 한 번만 나간다 — %s — #131 실제 연결',
    async (order) => {
      await enterAsHost(order)

      expect(view()?.role).toBe('host')
      expect(view()?.room?.status).toBe('PLAYING')
      expect(view()?.host?.becameHostAtMs).toBeNull()
      expect(lockValues(player.sentTo(R))).toStrictEqual([false])
    },
  )

  it('참가자 — sync 목적지만 internal-error로 다시 구독되어 ready가 되면 연결 모듈이 GET 1회 뒤 준 resubscribed 스냅샷으로 한 번 맞추고, 그 스냅샷의 GET …/sync 1회(같은 버전이라 명령 0) 말고 상한 조회 없이 뒤이은 seek 방송이 탭에 간다 — #137 실제 연결', async () => {
    const socket = await enterAsParticipant()
    serveSyncGet(MISSED)
    h.onApi(() => jsonResponse(200, roomSnapshot(MISSED, 'participant')))
    const reasons = recordSnapshotReasons(R)
    player.tabSends(R, report(724_000))

    socket.problem({
      type: 'internal-error',
      status: 500,
      destination: SYNC_TOPIC,
    })
    await h.tick()
    const down = view()?.connection
    await h.tick(3_000)
    const sentAtReady = player.sentTo(R).length
    socket.ackRoom(R, ['sync'])
    await h.tick()
    const readyAgain = view()?.connection
    const aligned = player.sentTo(R).slice(sentAtReady)
    player.tabSends(R, PAUSED_AT_MISSED)
    await h.tick(RECONNECT_SNAPSHOT_WAIT_MS * 2)
    await settleFetch()
    player.tabSends(R, PAUSED_AT_MISSED)
    const roomAfterReconnect = view()?.room?.status
    const sentBeforeBroadcast = player.sentTo(R).length
    seekBroadcast(socket)

    expect(down).toBe('reconnecting')
    expect(readyAgain).toBe('ready')
    expect(h.gets(R)).toBe(1)
    expect(reasons).toStrictEqual(['resubscribed'])
    expect(aligned).toStrictEqual(ALIGNED_TO_MISSED)
    expect(syncGetsAfterEntry()).toStrictEqual([R])
    expect(roomAfterReconnect).toBe('PAUSED')
    expect(reportSends(socket)).toStrictEqual([])
    expect(player.sentTo(R).slice(sentBeforeBroadcast)).toStrictEqual([
      { type: 'player/seek', positionMs: 870_000 },
      { type: 'player/play' },
    ])
  })

  // 연결 모듈은 그 방 GET이 진행 중이면 새 GET을 내지 않는다(`fetching`). ext-room의 requestSnapshot
  // (방 알림 memberVersion 틈)이 503을 받아 3~5초 뒤 다시 부르기를 기다리는 사이 sync 목적지 재구독이
  // 끝나면, 기다리던 GET은 requested로 나가고 연결 모듈이 그 뒤 한 번 더 받아 resubscribed를 넘긴다
  // (FDH-234 SD-27, ext-connection #10). 엔진은 큰 버전 requested 스냅샷에 GET …/sync를 한 번 부르되
  // 재연결 맞춤 상태가 아니라 맞추지 않고(SD-14·SD-17), resubscribed로 한 번 맞춘다 — 상한 조회는 없다.
  it('참가자 — requested 조회가 503 뒤 다시 부르기를 기다리는 사이 sync 목적지 재구독이 끝나면 연결 모듈이 그 조회 뒤 넘긴 resubscribed로 ready 뒤 5,000ms 전에 한 번 맞추고(GET …/sync는 큰 버전 requested·resubscribed 각 1회), 상한 조회 없이 그 뒤 seek 방송이 탭에 간다 — #137 실제 연결', async () => {
    const socket = await enterAsParticipant()
    serveSyncGet(MISSED)
    let roomGets = 0
    h.onApi(() => {
      roomGets += 1
      return roomGets === 1
        ? problemResponse(503, 'server-busy')
        : jsonResponse(200, roomSnapshot(MISSED, 'participant'))
    })
    const reasons = recordSnapshotReasons(R)
    player.tabSends(R, report(724_000))

    // ext-room이 memberVersion 틈(52 → 54)을 보고 requestSnapshot — 첫 GET 503, 다시 부르기는
    // 5,000ms 뒤(random 1). sync 목적지 다시 구독은 3,000ms 뒤(random 0)라 그보다 먼저 ready가 된다.
    h.random.value = 1
    socket.message(ROOM_TOPIC, viewerCount(54))
    await h.tick()
    h.random.value = 0
    socket.problem({
      type: 'internal-error',
      status: 500,
      destination: SYNC_TOPIC,
    })
    await h.tick(3_000)
    const sentAtReady = player.sentTo(R).length
    socket.ackRoom(R, ['sync'])
    await h.tick()
    const readyAgain = view()?.connection
    const getsAtReady = h.gets(R)
    player.tabSends(R, report(727_000))
    await h.tick(RECONNECT_SNAPSHOT_WAIT_MS - 250)
    const syncGetsBeforeLimit = syncGetsAfterEntry()
    const sentBeforeLimit = player.sentTo(R).slice(sentAtReady)
    await h.tick(250)
    await settleFetch()
    const aligned = player.sentTo(R).slice(sentAtReady)
    player.tabSends(R, PAUSED_AT_MISSED)
    player.tabSends(R, PAUSED_AT_MISSED)
    const sentBeforeBroadcast = player.sentTo(R).length
    seekBroadcast(socket)

    expect(readyAgain).toBe('ready')
    expect(getsAtReady).toBe(1)
    expect(h.gets(R)).toBe(3)
    expect(reasons).toStrictEqual(['requested', 'resubscribed'])
    expect(syncGetsBeforeLimit).toStrictEqual([R, R])
    expect(sentBeforeLimit).toStrictEqual(ALIGNED_TO_MISSED)
    expect(syncGetsAfterEntry()).toStrictEqual([R, R])
    expect(aligned).toStrictEqual(ALIGNED_TO_MISSED)
    expect(reportSends(socket)).toStrictEqual([])
    expect(player.sentTo(R).slice(sentBeforeBroadcast)).toStrictEqual([
      { type: 'player/seek', positionMs: 870_000 },
      { type: 'player/play' },
    ])
  })

  it('방장 — 연결 모듈의 GET이 늦어 resubscribed 스냅샷이 ready 뒤 4,999ms에 오면 그 스냅샷으로 한 번 맞추고 그 스냅샷의 GET …/sync 1회뿐, 상한 조회 없이 도착 보고에 newhost 한 번 — #138 실제 연결', async () => {
    const socket = await enterAsHost()
    serveSyncGet(MISSED)
    const slowSnapshot = deferred<Response>()
    h.onApi(() => slowSnapshot.promise)
    player.tabSends(R, report(724_000))
    const reportsBefore = reportSends(socket).length

    socket.problem({
      type: 'internal-error',
      status: 500,
      destination: SYNC_TOPIC,
    })
    await h.tick(3_000)
    const sentAtReady = player.sentTo(R).length
    socket.ackRoom(R, ['sync'])
    await h.tick()
    player.tabSends(R, report(727_000))
    await h.tick(RECONNECT_SNAPSHOT_WAIT_MS - 1)
    const sentBeforeSnapshot = player.sentTo(R).slice(sentAtReady)
    slowSnapshot.resolve(jsonResponse(200, roomSnapshot(MISSED, 'host')))
    await h.tick()
    const aligned = player.sentTo(R).slice(sentAtReady)
    // 맞춘 자리에 도착한 보고 — 첫 보고 맞춤이 끝나 newhost를 보낸다.
    player.tabSends(R, PAUSED_AT_MISSED)
    await h.tick(RECONNECT_SNAPSHOT_WAIT_MS)
    await settleFetch()
    player.tabSends(R, PAUSED_AT_MISSED)

    expect(h.gets(R)).toBe(1)
    expect(sentBeforeSnapshot).toStrictEqual([])
    expect(aligned).toStrictEqual(ALIGNED_TO_MISSED)
    expect(syncGetsAfterEntry()).toStrictEqual([R])
    expect(player.sentTo(R).slice(sentAtReady + aligned.length)).toStrictEqual(
      [],
    )
    expect(
      reportSends(socket)
        .slice(reportsBefore)
        .filter((cause) => cause === 'newhost'),
    ).toStrictEqual(['newhost'])
  })

  it.each(['GET …/sync 응답 먼저', '늦은 스냅샷 먼저'])(
    '방장 — resubscribed 스냅샷이 늦어 ready 뒤 5,000ms에 상한 GET …/sync를 부른 뒤에 오면 먼저 받은 상태로 한 번만 맞추고 newhost도 한 번이다 — %s — #138 실제 연결',
    async (order) => {
      const syncResponse = deferred<null>()
      const socket = await enterAsHost()
      serveSyncGet(MISSED, syncResponse.promise)
      const slowSnapshot = deferred<Response>()
      h.onApi(() => slowSnapshot.promise)
      const reasons = recordSnapshotReasons(R)
      player.tabSends(R, report(724_000))
      const reportsBefore = reportSends(socket).length
      const answerSyncGet = async () => {
        syncResponse.resolve(null)
        await settleFetch()
      }
      const deliverLateSnapshot = async () => {
        slowSnapshot.resolve(jsonResponse(200, roomSnapshot(MISSED, 'host')))
        await h.tick()
      }

      socket.problem({
        type: 'internal-error',
        status: 500,
        destination: SYNC_TOPIC,
      })
      await h.tick(3_000)
      const sentAtReady = player.sentTo(R).length
      socket.ackRoom(R, ['sync'])
      await h.tick()
      player.tabSends(R, report(727_000))
      await h.tick(RECONNECT_SNAPSHOT_WAIT_MS)
      await settleFetch()
      const syncGetsAtLimit = syncGetsAfterEntry()
      const sentBeforeFirst = player.sentTo(R).slice(sentAtReady)
      const getFirst = order === 'GET …/sync 응답 먼저'
      await (getFirst ? answerSyncGet() : deliverLateSnapshot())
      const alignedByFirst = player.sentTo(R).slice(sentAtReady)
      player.tabSends(R, PAUSED_AT_MISSED)
      await h.tick(1_000)
      await (getFirst ? deliverLateSnapshot() : answerSyncGet())
      await h.tick(RECONNECT_SNAPSHOT_WAIT_MS)
      await settleFetch()
      const sentAfterReady = player.sentTo(R).slice(sentAtReady)
      player.tabSends(R, PAUSED_AT_MISSED)
      player.tabSends(R, PAUSED_AT_MISSED)

      expect(syncGetsAtLimit).toStrictEqual([R])
      expect(sentBeforeFirst).toStrictEqual([])
      expect(alignedByFirst).toStrictEqual(ALIGNED_TO_MISSED)
      expect(syncGetsAfterEntry()).toStrictEqual([R])
      expect(reasons).toStrictEqual(['resubscribed'])
      expect(sentAfterReady).toStrictEqual(ALIGNED_TO_MISSED)
      expect(view()?.me.alignedAtMs).not.toBeNull()
      expect(
        reportSends(socket)
          .slice(reportsBefore)
          .filter((cause) => cause === 'newhost'),
      ).toStrictEqual(['newhost'])
    },
  )

  it('방장이 PLAYING 방에 있는 중 계정이 unreachable이 되면 역할은 방장 그대로이고 잠금 명령이 더 나가지 않으며 보고도 이어 가고, 같은 uid로 돌아와도 「방장이 됨」이 남지 않는다 — 실제 연결', async () => {
    const socket = await enterAsHost()
    player.tabSends(R, report(724_000))
    const reportsBefore = reportSends(socket).length

    await writeAccount(UNREACHABLE)
    h.account.set(CONNECTION_UNREACHABLE)
    await flushMicrotasks()
    const roleWhileUnreachable = view()?.role
    await h.tick(1_000)
    player.tabSends(R, report(725_000, { paused: true }))
    const reportsWhileUnreachable = reportSends(socket).slice(reportsBefore)
    await writeAccount(signedIn('U3'))
    h.account.set(connectionAccount('U3'))
    await flushMicrotasks()

    expect(roleWhileUnreachable).toBe('host')
    expect(reportsWhileUnreachable).toStrictEqual(['pause'])
    expect(lockValues(player.sentTo(R))).toStrictEqual([false])
    expect(view()?.role).toBe('host')
    expect(view()?.room?.status).toBe('PLAYING')
    expect(view()?.host?.becameHostAtMs).toBeNull()
  })

  it('보이는 방이 강퇴되면 ext-room 닫기 순서대로 엔진이 닫히고 탭 통로 구독을 풀며 화면 모델은 closed kicked로 남는다 — 실제 연결', async () => {
    const socket = await enterAsHost()
    const tabBefore = player.sentTo(R)

    socket.message('/user/queue/room', youWereKicked(R))
    await h.tick()

    expect(lockValues(tabBefore).at(-1)).toBe(false)
    expect(useOpenRoomsStore.getState().rooms[0]?.closed).toBe('kicked')
    expect(view()?.closed).toBe('kicked')
    expect(player.subscriberCount(R)).toBe(0)
    expect(player.sentTo(R)).toStrictEqual(tabBefore)
  })
})
