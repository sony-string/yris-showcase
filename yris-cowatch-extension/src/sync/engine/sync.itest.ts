import {
  afterEach,
  beforeEach,
  describe,
  expect,
  it,
  onTestFinished,
  vi,
} from 'vitest'
import { fakeBrowser } from 'wxt/testing/fake-browser'
import {
  onAccountChange,
  resetAccountSignal,
  subscribeAccount,
} from '@/lib/account'
import { apiFetch } from '@/lib/api-fetch'
import { getAccessToken } from '@/lib/auth/get-access-token'
import { getVisitorId } from '@/lib/visitor-id'
import { startRoomModule } from '@/lib/room/room-state'
import { resetRoomRuntime } from '@/lib/room/runtime'
import { createRealtimeConnection } from '@/realtime/connection'
import { roomSnapshotSchema } from '@/schemas/room-snapshot'
import {
  resetOpenRoomsStore,
  useOpenRoomsStore,
} from '@/stores/open-rooms-store'
import { flushMicrotasks, installFakeChrome } from '@/test/fake-chrome'
import { signedIn, writeAccount } from '@/test/render-panel'
import { stubRequest, stubToken } from '@/test/stomp-stub'
import { panelSyncDeps } from '@/sync/engine/panel-sync'
import { parseSyncStateFull } from '@/sync/engine/schemas'
import { resetSyncActions } from '@/sync/engine/sync-actions'
import { startSyncController } from '@/sync/engine/sync-controller'
import {
  resetSyncViewStore,
  useSyncViewStore,
} from '@/sync/engine/sync-view-store'
import { FakePlayerChannel } from '@/sync/engine/test-ports'

/**
 * 싱크 결선 통합 시험 — cowatch-api `stub` 프로필(sync-api FDH-274가 들어간 판)에 진짜 WebSocket으로
 * 붙는다. `npm run test:integration`(node 환경·MSW 없음), 기본 `npm test`·CI에는 들지 않는다. 주소는
 * `COWATCH_STUB_URL`(기본 `http://localhost:18082`).
 *
 * 실제 `createRealtimeConnection` + ext-room `startRoomModule` + `panelSyncDeps` 포트 고르기로 결선을
 * 띄우고, 넷플릭스 탭만 가짜 PlayerChannel이다. 방은 U1(민우)이 새로 만들고 U2가 들어온다. 시험마다
 * `/stub/reset`을 부른다.
 */

vi.mock('@/lib/env', () => ({
  env: {
    coreApiBaseUrl: 'http://localhost:8080',
    cowatchApiBaseUrl: process.env.COWATCH_STUB_URL ?? 'http://localhost:18082',
    webBaseUrl: 'http://localhost:5173',
  },
}))

const BASE = process.env.COWATCH_STUB_URL ?? 'http://localhost:18082'
const U1 = '00000000-0000-7000-8000-000000000001'
/** A1 시즌 2 1화(4127)의 넷플릭스 영상 ID — cowatch-api `FixedCatalogClient`. */
const EPISODE_1_VIDEO = '81000201'

const view = () => useSyncViewStore.getState().view

async function until(check: () => boolean, timeoutMs = 15_000) {
  const deadline = Date.now() + timeoutMs
  while (!check()) {
    if (Date.now() > deadline) throw new Error('기다린 조건이 오지 않았다')
    await new Promise((resolve) => setTimeout(resolve, 50))
  }
}

/** U1이 A1 1~12화 방을 만들고 U2가 들어온다. U1 입장 스냅샷과 토큰을 준다. */
async function arrangeRoom() {
  await stubRequest(null, 'POST', '/stub/reset')
  const [hostToken, viewerToken] = await Promise.all([
    stubToken('U1'),
    stubToken('U2'),
  ])
  const created = await stubRequest(hostToken, 'POST', '/v1/rooms', {
    title: '싱크 결선 통합',
    visibility: 'PUBLIC',
    cowatchTitleId: 17,
    episodeRange: { startCowatchEpisodeId: 4127, endCowatchEpisodeId: 4138 },
  })
  expect(created.status).toBe(200)
  const snapshot = roomSnapshotSchema.parse(await created.json())
  const joined = await stubRequest(
    viewerToken,
    'POST',
    `/v1/rooms/${snapshot.roomId}/join`,
    {},
  )
  expect(joined.status).toBe(200)
  return { snapshot, hostToken }
}

/** 방장 U1의 패널 — 계정·토큰 처리기, 실시간 연결, ext-room, 싱크 결선을 두고 방을 연다. */
async function startHostPanel(
  arranged: Awaited<ReturnType<typeof arrangeRoom>>,
) {
  await writeAccount(signedIn(U1))
  fakeBrowser.runtime.onMessage.addListener(
    (message: { type?: string }, _sender, sendResponse) => {
      if (message.type !== 'auth/get-token') return undefined
      sendResponse({ accessToken: arranged.hostToken })
      return true
    },
  )
  const connection = createRealtimeConnection({
    cowatchBaseUrl: BASE,
    clientVersion: '0.1.0',
    getAccessToken,
    getVisitorId,
    subscribeAccount,
    onAccountChange,
    apiFetch,
    openRooms: useOpenRoomsStore,
  })
  const player = new FakePlayerChannel()
  const stopSync = startSyncController({
    ...panelSyncDeps(connection),
    player,
  })
  const stopRoom = startRoomModule(connection)
  onTestFinished(() => {
    stopSync()
    stopRoom()
    connection.dispose()
  })
  await flushMicrotasks()
  const { roomId } = arranged.snapshot
  const rooms = useOpenRoomsStore.getState()
  rooms.markPicked()
  rooms.show(roomId)
  rooms.setSnapshot(roomId, arranged.snapshot)
  await until(() => view()?.connection === 'ready' && view()?.room !== null)
  return { roomId, player }
}

/** 탭이 1화 재생 화면을 보고한다 — 위치 `positionMs`, 기본 멈춤. */
function tabReports(
  player: FakePlayerChannel,
  roomId: string,
  positionMs = 0,
  paused = true,
) {
  player.tabSends(roomId, {
    type: 'player/state',
    videoId: EPISODE_1_VIDEO,
    positionMs,
    durationMs: 1_485_000,
    paused,
    ended: false,
    seeking: false,
    buffering: false,
  })
}

describe('startSyncController — cowatch-api stub', () => {
  // 통합 설정은 `setup.ts`를 읽지 않는다 — 크롬 대역과 모듈 싱글턴을 여기서 두고 걷는다.
  beforeEach(() => {
    fakeBrowser.reset()
    installFakeChrome()
  })
  afterEach(() => {
    resetRoomRuntime()
    resetAccountSignal()
    resetOpenRoomsStore()
    resetSyncViewStore()
    resetSyncActions()
  })

  it('새 방 입장 뒤 준비중 1화 상태를 받고 방장 화면 모델(첫 보고 맞춤 중)이 된다 — 입장', async () => {
    const arranged = await arrangeRoom()
    await startHostPanel(arranged)

    expect(view()?.role).toBe('host')
    expect(view()?.room?.status).toBe('PREPARING')
    expect(view()?.room?.episode.cowatchEpisodeId).toBe(4127)
    expect(view()?.room?.link).toBe('ok')
    expect(view()?.host?.phase).toBe('aligning')
  }, 60_000)

  it('방장 탭이 1화 0:00 멈춤을 보고하면 newhost로 보고 중이 되고, 넷플릭스에서 재생하면 play 보고가 방송 PLAYING이 된다 — 재생', async () => {
    const arranged = await arrangeRoom()
    const { roomId, player } = await startHostPanel(arranged)

    tabReports(player, roomId)
    await until(() => view()?.host?.phase === 'reporting')
    tabReports(player, roomId, 0, false)
    await until(() => view()?.room?.status === 'PLAYING')

    expect(player.sentTo(roomId)).not.toContainEqual({ type: 'player/play' })
  }, 60_000)

  it('재생 중 넷플릭스에서 멈추면 pause 보고가 방송 PAUSED가 되고, 같은 상태를 GET …/sync로 다시 읽어도 엔진 스키마에 맞는다 — 멈춤·조회', async () => {
    const arranged = await arrangeRoom()
    const { roomId, player } = await startHostPanel(arranged)
    tabReports(player, roomId)
    await until(() => view()?.host?.phase === 'reporting')
    tabReports(player, roomId, 0, false)
    await until(() => view()?.room?.status === 'PLAYING')

    await new Promise((resolve) => setTimeout(resolve, 300))
    tabReports(player, roomId, 300, true)
    await until(() => view()?.room?.status === 'PAUSED')
    const response = await stubRequest(
      arranged.hostToken,
      'GET',
      `/v1/rooms/${roomId}/sync`,
    )
    const body: unknown = await response.json()

    expect(response.status).toBe(200)
    expect(parseSyncStateFull(body)?.status).toBe('PAUSED')
  }, 60_000)
})
