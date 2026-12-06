import { afterEach, describe, expect, it } from 'vitest'
import { useOpenRoomsStore } from '@/stores/open-rooms-store'
import type { Domain, RoomGoneEvent } from '@/lib/cowatch/realtime/types'
import {
  createHarness,
  deferred,
  destinationsOf,
  framesFor,
  jsonResponse,
  openRoom,
  setRooms,
  snapshotOf,
  type FakeWebSocket,
  type Harness,
} from '@/test/cowatch/realtime-harness'

/** SPEC-FDH-234-ext-connection §4 — 방 알림 전달·강퇴·종료·인원 수·오류 나눠 주기(케이스 53~64·70~74). */

let h: Harness

afterEach(() => h.dispose())

async function readyRooms(...roomIds: string[]) {
  setRooms(roomIds.map((id) => openRoom(id)))
  const socket = await h.connect()
  for (const id of roomIds) socket.ackRoom(id)
  await h.tick()
  return socket
}

function listen(roomId: string, domain: Domain = 'room') {
  const messages: unknown[] = []
  const gone: RoomGoneEvent[] = []
  h.connection.onMessage(roomId, domain, (body) => messages.push(body))
  h.connection.onRoomGone(roomId, (e) => gone.push(e))
  return { messages, gone }
}

function envelope(
  type: string,
  roomId: string,
  eventId: string,
  payload: Record<string, unknown> = {},
  at = '2026-10-01T12:00:00.000Z',
) {
  return { eventId, type, roomId, at, payload }
}

const T1 = '2026-10-01T12:00:01.000Z'
const T2 = '2026-10-01T12:00:02.000Z'
const T3 = '2026-10-01T12:00:03.000Z'

function viewerCount(
  socket: FakeWebSocket,
  roomId: string,
  n: number,
  at: string,
  eventId: string,
) {
  socket.message(
    `/topic/rooms/${roomId}/room`,
    envelope('room.viewer-count', roomId, eventId, { viewerCount: n }, at),
  )
}

function recordViewerCounts(roomId: string): number[] {
  const seen: number[] = []
  const valueOf = () =>
    useOpenRoomsStore.getState().rooms.find((r) => r.roomId === roomId)
      ?.viewerCount ?? null
  let last = valueOf()
  useOpenRoomsStore.subscribe(() => {
    const next = valueOf()
    if (next !== last && next !== null) seen.push(next)
    last = next
  })
  return seen
}

describe('createRealtimeConnection', () => {
  it('you-were-kicked를 받으면 봉투를 넘기고 event 강퇴를 1번 내며 A 셋만 풀고 연결을 둔다 — #53', async () => {
    h = createHarness()
    const socket = await readyRooms('A', 'B')
    const a = listen('A')
    const before = socket.frames.length
    const body = envelope('you-were-kicked', 'A', 'e1')

    socket.message('/user/queue/room', body)
    await h.tick()

    expect(a.messages).toEqual([body])
    expect(a.gone).toEqual([{ reason: 'kicked', source: 'event' }])
    expect(
      socket.frames.slice(before).map((f) => `${f.command} ${f.headers.id}`),
    ).toEqual(destinationsOf('A').map((d) => `UNSUBSCRIBE ${d}`))
    expect(socket.isClosed).toBe(false)
    expect(h.connection.getRoomConnection('A')).toBe('closed')
    expect(h.connection.getRoomConnection('B')).toBe('ready')
  })

  it('나를 내보낸 member-kicked 뒤 you-were-kicked가 와도 강퇴는 1번이고 봉투는 둘 다 넘긴다 — #54', async () => {
    h = createHarness()
    const socket = await readyRooms('A', 'B')
    const a = listen('A')

    socket.message(
      '/topic/rooms/A/room',
      envelope('room.member-kicked', 'A', 'e1', { userId: 'U1' }),
    )
    socket.message('/user/queue/room', envelope('you-were-kicked', 'A', 'e2'))
    await h.tick()

    expect(a.messages).toHaveLength(2)
    expect(a.gone).toEqual([{ reason: 'kicked', source: 'event' }])
  })

  it('남이 강퇴되면 봉투만 넘기고 방을 닫지 않는다 — #55', async () => {
    h = createHarness()
    const socket = await readyRooms('A')
    const a = listen('A')

    socket.message(
      '/topic/rooms/A/room',
      envelope('room.member-kicked', 'A', 'e1', { userId: 'U3' }),
    )
    await h.tick()

    expect(a.messages).toHaveLength(1)
    expect(a.gone).toEqual([])
    expect(h.connection.getRoomConnection('A')).toBe('ready')
  })

  it('room.ended가 방 토픽과 개인 큐 두 길로 와도 봉투 1번·종료 1번이다 — #56', async () => {
    h = createHarness()
    const socket = await readyRooms('A', 'B')
    const a = listen('A')

    socket.message(
      '/topic/rooms/A/room',
      envelope('room.ended', 'A', 'e1', { reason: 'EPISODE_COMPLETED' }),
    )
    socket.message(
      '/user/queue/room',
      envelope('room.ended', 'A', 'e2', { reason: null }),
    )
    await h.tick()

    expect(a.messages).toHaveLength(1)
    expect(a.gone).toEqual([{ reason: 'ended', source: 'event' }])
  })

  it('같은 eventId의 room.host-changed는 1번만 넘긴다 — #57', async () => {
    h = createHarness()
    const socket = await readyRooms('A')
    const a = listen('A')
    const body = envelope('room.host-changed', 'A', 'e7', { hostVersion: 2 })

    socket.message('/topic/rooms/A/room', body)
    socket.message('/topic/rooms/A/room', body)
    await h.tick()

    expect(a.messages).toEqual([body])
  })

  it('구독할 마지막 방이 끝나면 DISCONNECT 뒤 idle이 되고 방 값은 closed다 — #59', async () => {
    h = createHarness()
    const socket = await readyRooms('A')

    socket.message('/topic/rooms/A/room', envelope('room.ended', 'A', 'e1'))
    await h.tick()

    expect(socket.commands('DISCONNECT')).toHaveLength(1)
    expect(socket.isClosed).toBe(true)
    expect(h.connection.getStatus().status).toBe('idle')
    expect(h.connection.getRoomConnection('A')).toBe('closed')
  })

  it('room.viewer-count는 봉투 그대로 넘긴다 — #60', async () => {
    h = createHarness()
    const socket = await readyRooms('A')
    const a = listen('A')
    const body = envelope('room.viewer-count', 'A', 'e1', {
      viewerCount: 5,
      memberVersion: 53,
      hostUserId: 'U1',
      hostVersion: 1,
      joined: [
        {
          userId: 'U3',
          nickname: '의현',
          nicknameCode: '007781',
          isHost: false,
        },
      ],
      left: [],
    })

    socket.message('/topic/rooms/A/room', body)
    await h.tick()

    expect(a.messages).toEqual([body])
  })

  it('room.viewer-count로 인원 수를 고친다 — #61', async () => {
    h = createHarness()
    const socket = await readyRooms('A')
    const counts = recordViewerCounts('A')

    viewerCount(socket, 'A', 5, T2, 'e1')
    await h.tick()

    expect(counts).toEqual([5])
  })

  it('늦게 온 옛 at의 인원 수는 버린다 — #62', async () => {
    h = createHarness()
    const socket = await readyRooms('A')
    const counts = recordViewerCounts('A')

    viewerCount(socket, 'A', 6, T3, 'e1')
    viewerCount(socket, 'A', 5, T2, 'e2')
    await h.tick()

    expect(counts).toEqual([6])
  })

  it('보이지 않는 방의 인원 수도 고친다 — #63', async () => {
    h = createHarness()
    const socket = await readyRooms('A', 'B')
    const counts = recordViewerCounts('B')

    viewerCount(socket, 'B', 9, T2, 'e1')
    await h.tick()

    expect(counts).toEqual([9])
  })

  it('다시 받은 스냅샷이 적용한 at을 지워 그 뒤 더 이른 at의 값도 적용한다 — #64', async () => {
    h = createHarness()
    const first = await readyRooms('A')
    const counts = recordViewerCounts('A')
    viewerCount(first, 'A', 5, T2, 'e1')
    await h.tick()
    const response = deferred<Response>()
    h.onApi(() => response.promise)

    first.serverClose(1006)
    await h.tick(3000)
    const second = await h.connect()
    second.ackRoom('A')
    await h.tick()
    response.resolve(jsonResponse(200, snapshotOf('A', { viewerCount: 7 })))
    await h.tick()
    viewerCount(second, 'A', 8, T1, 'e2')
    await h.tick()

    expect(counts).toEqual([5, 7, 8])
  })

  it('싱크 SEND 오류는 그 방 sync 오류로 본문 그대로 넘기고 chat에는 주지 않는다 — #70', async () => {
    h = createHarness()
    const socket = await readyRooms('A')
    const sync: unknown[] = []
    const chat: unknown[] = []
    h.connection.onError('A', 'sync', (p) => sync.push(p))
    h.connection.onError('A', 'chat', (p) => chat.push(p))
    const problem = {
      type: 'not-host',
      title: '방장만 할 수 있습니다',
      status: 403,
      detail: '동기화 제어는 방장 전용입니다',
      destination: '/app/rooms/A/sync',
      requestId: 'Kq7Zp2Lm',
    }

    socket.message('/user/queue/errors', problem)
    await h.tick()

    expect(sync).toEqual([problem])
    expect(chat).toEqual([])
  })

  it('채팅 SEND 오류는 그 방 chat 오류로 넘긴다 — #71', async () => {
    h = createHarness()
    const socket = await readyRooms('A')
    const chat: unknown[] = []
    h.connection.onError('A', 'chat', (p) => chat.push(p))

    socket.problem({ type: 'chat-muted', destination: '/app/rooms/A/chat' })
    await h.tick()

    expect(chat).toHaveLength(1)
  })

  it.each(['frame-rate-exceeded', 'not-a-member'])(
    'SEND 쪽 %s 거절은 sync 오류로만 넘기고 재입장하지 않는다 — #72',
    async (type) => {
      h = createHarness()
      const socket = await readyRooms('A')
      const sync: unknown[] = []
      h.connection.onError('A', 'sync', (p) => sync.push(p))

      socket.problem({ type, destination: '/app/rooms/A/sync' })
      await h.tick()

      expect(sync).toHaveLength(1)
      expect(h.joins('A')).toBe(0)
      expect(h.connection.getRoomConnection('A')).toBe('ready')
    },
  )

  it.each([
    { label: 'destination null', destination: null },
    { label: 'room 앱 목적지', destination: '/app/rooms/A/room' },
    { label: '목록에 없는 방 토픽', destination: '/topic/rooms/C/room' },
  ])(
    '$label 오류는 받는 쪽 없이 기록만 남긴다 — #73',
    async ({ destination }) => {
      h = createHarness()
      const socket = await readyRooms('A')
      const received: unknown[] = []
      for (const domain of ['sync', 'chat'] as const) {
        h.connection.onError('A', domain, (p) => received.push(p))
        h.connection.onError('C', domain, (p) => received.push(p))
      }

      socket.problem({ type: 'not-a-member', destination })
      await h.tick()

      expect(received).toEqual([])
      expect(h.warn).toHaveBeenCalledTimes(1)
      expect(h.joins('A') + h.joins('C')).toBe(0)
      expect(h.connection.getRoomConnection('A')).toBe('ready')
    },
  )

  it('방 sync·chat 메시지는 해석만 해서 넘기고 JSON이 아니면 버리고 기록한다 — #74', async () => {
    h = createHarness()
    const socket = await readyRooms('A')
    const sync = listen('A', 'sync').messages
    const chat = listen('A', 'chat').messages
    const syncBody = envelope('sync.state', 'A', 's1', { syncVersion: 3 })
    const chatBody = [{ i: '0192…', u: 'U3', b: '안녕' }]

    socket.message('/topic/rooms/A/sync', syncBody)
    socket.message('/topic/rooms/A/chat', chatBody)
    socket.message('/topic/rooms/A/sync', 'not json{')
    await h.tick()

    expect(sync).toEqual([syncBody])
    expect(chat).toEqual([chatBody])
    expect(h.warn).toHaveBeenCalledTimes(1)
    expect(framesFor(socket, 'UNSUBSCRIBE', 'A')).toHaveLength(0)
  })
})
