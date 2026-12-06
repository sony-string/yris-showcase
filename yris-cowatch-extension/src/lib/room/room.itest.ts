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
import { i18n } from '@/lib/i18n'
import { selectPanelScreen } from '@/lib/panel-screen'
import { playerChannel } from '@/lib/player-channel'
import { memberLabel, sortMembers } from '@/lib/room/apply'
import { confirmKick } from '@/lib/room/kick'
import { openKickDialog } from '@/lib/room/panel-ui'
import { getRoomState, startRoomModule } from '@/lib/room/room-state'
import { roomSnapshotSchema } from '@/schemas/room-snapshot'
import {
  resetOpenRoomsStore,
  useOpenRoomsStore,
} from '@/stores/open-rooms-store'
import { useRoomStateStore } from '@/stores/room-state-store'
import { resetAccountSignal } from '@/lib/account'
import { resetRoomRuntime } from '@/lib/room/runtime'
import { getPanelRealtime, resetPanelRealtime } from '@/realtime/react'
import { flushMicrotasks, installFakeChrome } from '@/test/fake-chrome'
import { signedIn, writeAccount } from '@/test/render-panel'
import { enter } from '@/test/room-testbed'
import { StompStubClient, stubRequest, stubToken } from '@/test/stomp-stub'

/**
 * `I` 케이스 71~73(SPEC-FDH-234-ext-room §4) — cowatch-api `stub` 프로필(계약 9-1)에 실제로 붙는다.
 * `npm run test:integration`(`vitest.integration.config.ts` — node 환경·MSW 없음). 기본 `npm test`·CI에는
 * 들지 않는다. 주소는 `COWATCH_STUB_URL`(기본 `http://localhost:18082`).
 *
 * - 패널 연결은 패널 시작(`usePanelStartup`)과 같은 `getPanelRealtime()`(ext-connection §3.2)이다. 연 방
 *   목록에 들어온 방을 그 연결이 구독한다. 패널 밖 사람(방장·다른 참여자)은 시험용 최소 STOMP
 *   (`test/stomp-stub.ts`)로 붙어 받은 알림을 모은다
 * - node 환경이라 화면 대신 화면이 그리는 값(줄 순서·글자, 본문 자리 `selectPanelScreen`)을 본다.
 *   그 값으로 그린 화면은 C 케이스가 본다
 * - stub 고정 사용자 닉네임은 U1 민우 · U2 영표 · U3 의현 · U4 방문자(cowatch-api
 *   `FixedDisplayNameResolver`). 방은 U3이 새로 만든다(방장 의현). 시험마다 `/stub/reset`을 부른다
 */

vi.mock('@/lib/env', () => ({
  env: {
    coreApiBaseUrl: 'http://localhost:8080',
    cowatchApiBaseUrl: process.env.COWATCH_STUB_URL ?? 'http://localhost:18082',
    webBaseUrl: 'http://localhost:5173',
  },
}))

type User = 'U1' | 'U2' | 'U3' | 'U4'
const UID: Record<User, string> = {
  U1: '00000000-0000-7000-8000-000000000001',
  U2: '00000000-0000-7000-8000-000000000002',
  U3: '00000000-0000-7000-8000-000000000003',
  U4: '00000000-0000-7000-8000-000000000004',
}

interface Snapshot {
  roomId: string
  subscribe: string[]
}

/** 조건이 맞을 때까지 기다린다(실서버 알림은 2초 안팎에 온다 — 계약 4-4). */
async function until(check: () => boolean, timeoutMs = 15_000) {
  const deadline = Date.now() + timeoutMs
  while (!check()) {
    if (Date.now() > deadline) throw new Error('기다린 조건이 오지 않았다')
    await new Promise((resolve) => setTimeout(resolve, 100))
  }
}

/** U3이 방을 만들고 나머지가 입장한 뒤, 패널 쪽이 아닌 사람은 STOMP로 접속해 둔다. */
async function arrangeRoom(panelUser: User) {
  await stubRequest(null, 'POST', '/stub/reset')
  const tokens = Object.fromEntries(
    await Promise.all(
      (['U1', 'U2', 'U3', 'U4'] as const).map(
        async (user) => [user, await stubToken(user)] as const,
      ),
    ),
  ) as Record<User, string>
  const created = await stubRequest(tokens.U3, 'POST', '/v1/rooms', {
    title: 'ext-room 통합',
    visibility: 'PUBLIC',
    cowatchTitleId: 17,
    episodeRange: { startCowatchEpisodeId: 4127, endCowatchEpisodeId: 4138 },
  })
  expect(created.status).toBe(200)
  const room = (await created.json()) as Snapshot
  const snapshots: Partial<Record<User, unknown>> = { U3: room }
  for (const user of ['U1', 'U2', 'U4'] as const) {
    const joined = await stubRequest(
      tokens[user],
      'POST',
      `/v1/rooms/${room.roomId}/join`,
      {},
    )
    expect(joined.status).toBe(200)
    snapshots[user] = await joined.json()
  }

  const actors: Partial<Record<User, StompStubClient>> = {}
  onTestFinished(() => {
    for (const actor of Object.values(actors)) actor.close()
  })
  for (const user of ['U1', 'U2', 'U3', 'U4'] as const) {
    if (user === panelUser) continue
    const actor = new StompStubClient(tokens[user])
    actors[user] = actor
    await actor.connect()
    await actor.subscribeRoom(room.roomId, room.subscribe)
  }
  return { room, tokens, snapshots, actors }
}

/** 패널 쪽 — 계정·백그라운드(토큰·room/forget)·패널 연결·모듈을 두고 입장 스냅샷으로 방을 연다. */
async function startPanel(
  user: User,
  arranged: Awaited<ReturnType<typeof arrangeRoom>>,
) {
  const { room, tokens, snapshots } = arranged
  await writeAccount(signedIn(UID[user]))
  const forgets = vi.fn<(roomId: string) => void>()
  fakeBrowser.runtime.onMessage.addListener(
    (message: { type?: string; roomId?: string }, _sender, sendResponse) => {
      if (message.type === 'room/forget') forgets(message.roomId ?? '')
      if (message.type !== 'auth/get-token') return undefined
      sendResponse({ accessToken: tokens[user] })
      return true
    },
  )
  const playerSend = vi.spyOn(playerChannel, 'send')
  // 실서버 스냅샷·알림이 §3.4 스키마를 하나도 벗어나지 않는지 본다(벗어나면 모듈이 warn을 남긴다).
  const warn = vi.spyOn(console, 'warn')
  // CONNECT의 확장 버전 — fakeBrowser는 getManifest가 없다.
  const manifest = vi
    .spyOn(fakeBrowser.runtime, 'getManifest')
    .mockReturnValue({ manifest_version: 3, name: 'yris', version: '0.1.0' })
  onTestFinished(() => {
    playerSend.mockRestore()
    warn.mockRestore()
    manifest.mockRestore()
  })
  startRoomModule(getPanelRealtime())
  await flushMicrotasks()
  useOpenRoomsStore.getState().markPicked()
  // 연 방 목록에 들어오면 패널 연결이 접속해 방을 구독한다.
  enter(room.roomId, roomSnapshotSchema.parse(snapshots[user]))
  await until(
    () => getPanelRealtime().getRoomConnection(room.roomId) === 'ready',
  )
  // 넷이 접속하면 변화분이 온다. 버전 틈이면 모듈이 다시 받는다(GET).
  await until(
    () =>
      useRoomStateStore.getState().rooms[room.roomId]?.members?.length === 4,
  )
  return { forgets, playerSend, warn }
}

/** P27이 그리는 줄 — 글자 · 방장 표시 · 「나」(MemberListPanel과 같은 규칙). */
function panelRows(roomId: string, me: User) {
  const record = useRoomStateStore.getState().rooms[roomId]
  const hostUserId = record?.state.hostUserId ?? null
  return sortMembers(record?.members ?? [], hostUserId, UID[me]).map((member) =>
    [
      memberLabel(member, i18n.t('panel.members.unknown')),
      member.userId === hostUserId ? i18n.t('panel.members.host') : '',
      member.userId === UID[me] ? i18n.t('panel.members.me') : '',
    ].join(''),
  )
}

/** 패널 본문 자리(골격 §5.2). */
const panelScreen = () =>
  selectPanelScreen({
    account: 'signed-in',
    visibleRoom: useOpenRoomsStore.getState().rooms[0] ?? null,
    picked: true,
    entryResult: null,
  })

describe('startRoomModule — cowatch-api stub', () => {
  // 통합 설정은 `setup.ts`를 읽지 않는다 — 크롬 대역과 모듈 싱글턴을 여기서 두고 걷는다.
  beforeEach(() => {
    fakeBrowser.reset()
    installFakeChrome()
  })
  afterEach(() => {
    resetRoomRuntime()
    resetPanelRealtime()
    resetAccountSignal()
    resetOpenRoomsStore()
  })

  it('stub 방에 넷이 접속하면 판이 4줄이고 순서·표시가 15·29의 규칙과 같다 — #71', async () => {
    const arranged = await arrangeRoom('U2')
    await startPanel('U2', arranged)

    expect(getRoomState(arranged.room.roomId)).toMatchObject({
      hostUserId: UID.U3,
      hostDisplay: { nickname: '의현', nicknameCode: '007781' },
      amHost: false,
      startEpisodeId: 4127,
    })
    expect(panelRows(arranged.room.roomId, 'U2')).toEqual([
      '의현#007781방장',
      '영표#000412나',
      '민우#001233',
      '방문자#009000',
    ])
    expect(console.warn).not.toHaveBeenCalled()
  }, 30_000)

  it('방장 패널에서 민우를 내보내면 200에 방장 목록에서 민우가 빠지고 민우 연결은 you-were-kicked를 받는다 — #72', async () => {
    const arranged = await arrangeRoom('U3')
    await startPanel('U3', arranged)
    const { roomId } = arranged.room
    expect(getRoomState(roomId)?.amHost).toBe(true)
    const minwoo = useRoomStateStore
      .getState()
      .rooms[roomId]?.members?.find((member) => member.userId === UID.U1)
    expect(minwoo).toBeDefined()

    if (minwoo) openKickDialog(roomId, minwoo)
    await confirmKick()

    expect(useRoomStateStore.getState().kickDialog).toBeNull()
    expect(panelRows(roomId, 'U3')).not.toContain('민우#001233')
    await until(
      () =>
        arranged.actors.U1?.received.some(
          ({ body }) => body.type === 'you-were-kicked',
        ) ?? false,
    )
    expect(console.warn).not.toHaveBeenCalled()
  }, 30_000)

  it('방장이 민우를 내보내면 민우 패널이 P29가 되고 그 방 탭에 player/detach를 보낸다 — #72', async () => {
    const arranged = await arrangeRoom('U1')
    const { playerSend, forgets } = await startPanel('U1', arranged)
    const { roomId } = arranged.room

    const kicked = await stubRequest(
      arranged.tokens.U3,
      'POST',
      `/v1/rooms/${roomId}/kick`,
      { userId: UID.U1 },
    )
    expect(kicked.status).toBe(200)

    await until(() => getRoomState(roomId)?.kicked === true)
    expect(panelScreen()).toBe('P29')
    expect(playerSend).toHaveBeenCalledWith(roomId, { type: 'player/detach' })
    expect(forgets).toHaveBeenCalledWith(roomId)
    expect(console.warn).not.toHaveBeenCalled()
  }, 30_000)

  it('stub 종료 요청이면 패널은 P01에 P30 띠가 되고 탭을 떼며 다른 참여자도 room.ended를 받는다 — #73', async () => {
    const arranged = await arrangeRoom('U2')
    const { playerSend } = await startPanel('U2', arranged)
    const { roomId } = arranged.room

    const ended = await stubRequest(null, 'POST', `/stub/rooms/${roomId}/end`)
    expect(ended.ok).toBe(true)

    await until(() => getRoomState(roomId)?.ended === true)
    expect(useOpenRoomsStore.getState().rooms[0]).toMatchObject({
      roomId,
      closed: 'ended',
    })
    expect(panelScreen()).toBe('P01')
    expect(playerSend).toHaveBeenCalledWith(roomId, { type: 'player/detach' })
    await until(
      () =>
        arranged.actors.U3?.received.some(
          ({ body }) => body.type === 'room.ended',
        ) ?? false,
    )
    expect(console.warn).not.toHaveBeenCalled()
  }, 30_000)
})
