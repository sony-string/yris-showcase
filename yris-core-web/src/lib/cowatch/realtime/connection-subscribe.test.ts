import { afterEach, describe, expect, it } from 'vitest'
import { useOpenRoomsStore } from '@/stores/open-rooms-store'
import type { RoomEntry, RoomSnapshotEvent } from '@/lib/cowatch/realtime/types'
import {
  createHarness,
  destinationsOf,
  framesFor,
  jsonResponse,
  openRoom,
  setRooms,
  snapshotOf,
  type FakeWebSocket,
  type Harness,
} from '@/test/cowatch/realtime-harness'

/** SPEC-FDH-234-ext-connection §4 — 구독·해제·준비·보이는 방 신호(케이스 9~18·36·51·52·58). */

let h: Harness

afterEach(() => h.dispose())

async function readyRooms(...roomIds: string[]) {
  setRooms(roomIds.map((id) => openRoom(id)))
  const socket = await h.connect()
  for (const id of roomIds) socket.ackRoom(id)
  await h.tick()
  return socket
}

function subscribedDestinations(socket: FakeWebSocket, from = 0): string[] {
  return socket.frames
    .slice(from)
    .filter((f) => f.command === 'SUBSCRIBE')
    .map((f) => f.headers.destination ?? '')
}

describe('createRealtimeConnection', () => {
  it('CONNECTED 뒤 개인 큐 둘을 먼저, 이어 목록 순서로 B 셋·A 셋을 구독한다 — #9', async () => {
    h = createHarness()
    setRooms([openRoom('B'), openRoom('A')])

    const socket = await h.connect()

    const subscribes = socket.commands('SUBSCRIBE')
    expect(subscribes.map((f) => f.headers.destination)).toEqual([
      '/user/queue/errors',
      '/user/queue/room',
      ...destinationsOf('B'),
      ...destinationsOf('A'),
    ])
    for (const frame of subscribes)
      expect(frame.headers.id).toBe(frame.headers.destination)
    expect(subscribes.slice(0, 2).map((f) => f.headers.receipt)).toEqual([
      undefined,
      undefined,
    ])
    for (const frame of subscribes.slice(2))
      expect(frame.headers.receipt).toMatch(/^r-[A-Za-z0-9]{8}$/)
  })

  it('연결된 동안 새 방이 들어오면 그 방 셋만 구독하고 CONNECT를 더 보내지 않는다 — #10', async () => {
    h = createHarness()
    const socket = await readyRooms('A')
    const before = socket.frames.length

    setRooms([openRoom('B'), ...useOpenRoomsStore.getState().rooms])
    await h.tick()

    expect(socket.frames.slice(before).map((f) => f.command)).toEqual([
      'SUBSCRIBE',
      'SUBSCRIBE',
      'SUBSCRIBE',
    ])
    expect(subscribedDestinations(socket, before)).toEqual(destinationsOf('B'))
    expect(h.sockets).toHaveLength(1)
    expect(socket.commands('CONNECT')).toHaveLength(1)
  })

  it('여섯째 방이 들어오면 밀려난 E 셋을 먼저 풀고 F 셋을 구독한다 — #11', async () => {
    h = createHarness()
    const socket = await readyRooms('A', 'B', 'C', 'D', 'E')
    const before = socket.frames.length

    setRooms(['F', 'A', 'B', 'C', 'D'].map((id) => openRoom(id)))
    await h.tick()

    const after = socket.frames.slice(before)
    expect(after.map((f) => `${f.command} ${f.headers.id}`)).toEqual([
      ...destinationsOf('E').map((d) => `UNSUBSCRIBE ${d}`),
      ...destinationsOf('F').map((d) => `SUBSCRIBE ${d}`),
    ])
  })

  it('목록의 A 줄이 강퇴로 닫히면 A 셋만 풀고 연결과 B는 그대로 둔다 — #12', async () => {
    h = createHarness()
    const socket = await readyRooms('A', 'B')
    const before = socket.frames.length

    useOpenRoomsStore.getState().markClosed('A', 'kicked')
    await h.tick()

    const after = socket.frames.slice(before)
    expect(after.map((f) => `${f.command} ${f.headers.id}`)).toEqual(
      destinationsOf('A').map((d) => `UNSUBSCRIBE ${d}`),
    )
    expect(socket.isClosed).toBe(false)
    expect(h.connection.getRoomConnection('A')).toBe('closed')
    expect(h.connection.getRoomConnection('B')).toBe('ready')
  })

  it('목록 순서만 바뀌면 프레임 없이 보이는 방 신호만 한 번 낸다 — #13', async () => {
    h = createHarness()
    const socket = await readyRooms('A', 'B')
    const before = socket.sent.length
    const notified: RoomEntry[][] = []
    h.connection.subscribeRooms((rooms) => notified.push(rooms))

    setRooms([openRoom('B'), openRoom('A')])
    await h.tick()

    expect(socket.sent.length).toBe(before)
    expect(notified).toEqual([
      [
        { roomId: 'B', visible: true },
        { roomId: 'A', visible: false },
      ],
    ])
  })

  it('RECEIPT 셋이 모두 오면 ready가 되고 이어 처음 본 시각과 함께 watch 스냅샷을 넘긴다 — #14', async () => {
    h = createHarness()
    await h.tick(1000)
    const snapshot = snapshotOf('A')
    setRooms([openRoom('A', { snapshot })])
    const log: unknown[] = []
    h.connection.subscribeRoomConnection('A', (value) => log.push(value))
    h.connection.onRoomSnapshot('A', (event) => log.push(event))
    expect(h.connection.getRoomConnection('A')).toBe('subscribing')

    const socket = await h.connect()
    await h.tick(2000)
    expect(h.connection.getRoomConnection('A')).toBe('subscribing')
    socket.ackRoom('A')
    await h.tick()

    expect(Date.now()).toBe(3000)
    expect(log).toEqual([
      'ready',
      {
        reason: 'watch',
        snapshot,
        sync: snapshot.sync,
        receivedAtMs: 1000,
      } satisfies RoomSnapshotEvent,
    ])
  })

  it('RECEIPT가 둘만 오면 마지막 SUBSCRIBE 뒤 5,000ms에 ready가 되고 늦은 셋째는 무시한다 — #15', async () => {
    h = createHarness()
    setRooms([openRoom('A')])
    const events: RoomSnapshotEvent[] = []
    h.connection.onRoomSnapshot('A', (event) => events.push(event))
    const socket = await h.connect()
    socket.ackRoom('A', ['room', 'sync'])

    await h.tick(4999)
    expect(h.connection.getRoomConnection('A')).toBe('subscribing')
    await h.tick(1)
    expect(h.connection.getRoomConnection('A')).toBe('ready')
    expect(events).toHaveLength(1)

    socket.ackRoom('A')
    await h.tick(10_000)
    expect(events).toHaveLength(1)
    expect(h.connection.getRoomConnection('A')).toBe('ready')
  })

  it('스냅샷 subscribe의 다른 방 목적지·개인 큐 같은 낯선 값은 구독하지 않는다 — #16', async () => {
    h = createHarness()
    setRooms([
      openRoom('A', {
        snapshot: snapshotOf('A', {
          subscribe: [
            '/topic/rooms/A/room',
            '/topic/rooms/B/chat',
            '/topic/rooms/A/sync',
            '/queue/x',
            '/topic/rooms/A/chat',
          ],
        }),
      }),
    ])

    const socket = await h.connect()

    expect(subscribedDestinations(socket).slice(2)).toEqual(destinationsOf('A'))
  })

  it.each([
    { label: 'null', subscribe: null },
    { label: '빈 배열', subscribe: [] },
  ])(
    '스냅샷 subscribe가 $label이면 연결 뒤 재입장을 1번 보내고 응답 목적지를 구독한다 — #17',
    async ({ subscribe }) => {
      h = createHarness()
      setRooms([openRoom('A', { snapshot: snapshotOf('A', { subscribe }) })])
      const events: RoomSnapshotEvent[] = []
      h.connection.onRoomSnapshot('A', (event) => events.push(event))

      const socket = await h.connect()
      expect(h.joins('A')).toBe(1)
      const [, path, init] = h.apiFetch.mock.calls[0] ?? []
      expect(path).toBe('/v1/rooms/A/join')
      expect(init).toMatchObject({ method: 'POST', body: '{}' })
      expect(subscribedDestinations(socket).slice(2)).toEqual(
        destinationsOf('A'),
      )

      socket.ackRoom('A')
      await h.tick()
      expect(events.map((e) => e.reason)).toEqual(['rejoined'])
      expect(h.gets('A')).toBe(0)
    },
  )

  it('보이는 방 신호는 목록이 바뀔 때마다 프레임보다 먼저 한 번씩 온다 — #18', async () => {
    h = createHarness()
    const notified: { rooms: RoomEntry[]; subscribesSeen: number }[] = []
    const subscribeCount = () =>
      h.sockets.at(-1)?.commands('SUBSCRIBE').length ?? 0
    h.connection.subscribeRooms((rooms) =>
      notified.push({ rooms, subscribesSeen: subscribeCount() }),
    )
    const expectNoFramesInsideCallback = (before: number) =>
      expect(notified.at(-1)?.subscribesSeen).toBe(before)

    setRooms([openRoom('A')])
    expectNoFramesInsideCallback(0)
    const socket = await h.connect()
    socket.ackRoom('A')
    await h.tick()

    let before = subscribeCount()
    setRooms([openRoom('B'), openRoom('A')])
    expectNoFramesInsideCallback(before)
    expect(subscribeCount()).toBe(before + 3)

    before = subscribeCount()
    setRooms([openRoom('A'), openRoom('B')])
    expectNoFramesInsideCallback(before)

    socket.message('/user/queue/room', {
      eventId: 'e1',
      type: 'you-were-kicked',
      roomId: 'A',
      at: '2026-10-01T00:00:00Z',
      payload: {},
    })
    await h.tick()
    before = subscribeCount()
    useOpenRoomsStore.getState().remove('A')
    expectNoFramesInsideCallback(before)

    const A = (visible: boolean) => ({ roomId: 'A', visible })
    const B = (visible: boolean) => ({ roomId: 'B', visible })
    expect(notified.map((n) => n.rooms)).toEqual([
      [A(true)],
      [B(true), A(false)],
      [A(true), B(false)],
      [B(false)],
      [B(true)],
    ])
    expect(h.connection.getRooms()).toEqual([B(true)])
  })

  it('끊긴 뒤 다시 붙으면 개인 큐 둘·A 셋·B 셋 순서로 다시 구독하고 방 값은 reconnecting에서 ready가 된다 — #36', async () => {
    h = createHarness()
    const first = await readyRooms('A', 'B')
    const values: unknown[] = []
    h.connection.subscribeRoomConnection('A', (value) => values.push(value))

    first.serverClose(1006)
    await h.tick(3000)
    const second = await h.connect()

    expect(subscribedDestinations(second)).toEqual([
      '/user/queue/errors',
      '/user/queue/room',
      ...destinationsOf('A'),
      ...destinationsOf('B'),
    ])
    second.ackRoom('A')
    second.ackRoom('B')
    await h.tick()
    expect(values).toEqual(['reconnecting', 'ready'])
    expect(h.connection.getRoomConnection('B')).toBe('ready')
  })

  it('실패한 방은 연결을 둔 채 reconnect로 그 방 셋만 다시 구독한다 — #51', async () => {
    h = createHarness()
    setRooms([openRoom('A')])
    const socket = await h.connect()
    socket.problem({
      type: 'connection-room-limit-reached',
      destination: '/topic/rooms/A/room',
    })
    await h.tick()
    expect(h.connection.getRoomConnection('A')).toBe('failed')
    const before = socket.frames.length

    h.connection.reconnect()
    await h.tick()

    expect(subscribedDestinations(socket, before)).toEqual(destinationsOf('A'))
    expect(h.sockets).toHaveLength(1)
    socket.ackRoom('A')
    await h.tick()
    expect(h.connection.getRoomConnection('A')).toBe('ready')
  })

  it('실패한 방도 새 연결에서는 다시 구독한다 — #52', async () => {
    h = createHarness()
    setRooms([openRoom('A'), openRoom('B')])
    const first = await h.connect()
    first.ackRoom('B')
    first.problem({
      type: 'invalid-destination',
      destination: '/topic/rooms/A/sync',
    })
    await h.tick()
    expect(h.connection.getRoomConnection('A')).toBe('failed')

    first.serverClose(1006)
    await h.tick(3000)
    const second = await h.connect()

    expect(framesFor(second, 'SUBSCRIBE', 'A')).toHaveLength(3)
    expect(framesFor(second, 'SUBSCRIBE', 'B')).toHaveLength(3)
  })

  it('강퇴로 닫힌 방은 줄이 남아 있어도 재접속 뒤 다시 구독하지 않는다 — #58', async () => {
    h = createHarness()
    const first = await readyRooms('A', 'B')
    first.message('/user/queue/room', {
      eventId: 'e1',
      type: 'you-were-kicked',
      roomId: 'A',
      at: '2026-10-01T00:00:00Z',
      payload: {},
    })
    await h.tick()
    expect(useOpenRoomsStore.getState().rooms[0]?.closed).toBeNull()

    first.serverClose(1006)
    await h.tick(3000)
    h.onApi(() => jsonResponse(200, snapshotOf('B')))
    const second = await h.connect()

    expect(framesFor(second, 'SUBSCRIBE', 'A')).toHaveLength(0)
    expect(framesFor(second, 'SUBSCRIBE', 'B')).toHaveLength(3)
  })
})
