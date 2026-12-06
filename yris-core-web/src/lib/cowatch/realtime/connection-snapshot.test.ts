import { afterEach, describe, expect, it } from 'vitest'
import { useOpenRoomsStore } from '@/stores/open-rooms-store'
import type {
  RoomGoneEvent,
  RoomSnapshotEvent,
} from '@/lib/cowatch/realtime/types'
import {
  createHarness,
  deferred,
  destinationsOf,
  framesFor,
  jsonResponse,
  openRoom,
  problemResponse,
  setRooms,
  snapshotOf,
  type FakeWebSocket,
  type Harness,
} from '@/test/cowatch/realtime-harness'

/** SPEC-FDH-234-ext-connection §4 — 방 정보 다시 받기·재입장·구독 거절(케이스 37~50). */

let h: Harness

afterEach(() => h.dispose())

function record(roomId = 'A') {
  const snapshots: RoomSnapshotEvent[] = []
  const gone: RoomGoneEvent[] = []
  h.connection.onRoomSnapshot(roomId, (e) => snapshots.push(e))
  h.connection.onRoomGone(roomId, (e) => gone.push(e))
  return { snapshots, gone }
}

async function readyRooms(...roomIds: string[]) {
  setRooms(roomIds.map((id) => openRoom(id)))
  const socket = await h.connect()
  for (const id of roomIds) socket.ackRoom(id)
  await h.tick()
  return socket
}

/** 1006으로 끊고 3,000ms 뒤(random 0) 다시 붙는다. 방 RECEIPT는 보내지 않는다. */
async function dropAndReconnect(socket: FakeWebSocket) {
  socket.serverClose(1006)
  await h.tick(3000)
  return h.connect()
}

function notAMember(socket: FakeWebSocket, destination: string) {
  socket.problem({ type: 'not-a-member', destination })
}

function viewerCountOf(roomId: string) {
  return useOpenRoomsStore.getState().rooms.find((r) => r.roomId === roomId)
    ?.viewerCount
}

describe('createRealtimeConnection', () => {
  it('재접속 뒤 다시 준비되면 GET을 1번 부르고 받은 시각과 함께 resubscribed로 넘기며 인원 수를 고친다 — #37', async () => {
    h = createHarness()
    const first = await readyRooms('A')
    const events = record()
    const fresh = snapshotOf('A', {
      viewerCount: 7,
      sync: { playing: true, positionMs: 1000, syncVersion: 9 },
    })
    const response = deferred<Response>()
    h.onApi(() => response.promise)

    const second = await dropAndReconnect(first)
    second.ackRoom('A')
    await h.tick()
    expect(h.gets('A')).toBe(1)
    await h.tick(52_000 - Date.now())
    response.resolve(jsonResponse(200, fresh))
    await h.tick()

    expect(events.snapshots).toEqual([
      {
        reason: 'resubscribed',
        snapshot: fresh,
        sync: fresh.sync,
        receivedAtMs: 52_000,
      },
    ])
    expect(viewerCountOf('A')).toBe(7)
    expect(h.gets('A')).toBe(1)
  })

  it.each([
    {
      label: 'status ENDED',
      response: () => jsonResponse(200, snapshotOf('A', { status: 'ENDED' })),
    },
    {
      label: '404 room-not-found',
      response: () => problemResponse(404, 'room-not-found'),
    },
  ])(
    '다시 받은 방이 $label이면 refetch로 종료를 1번 내고 스냅샷은 넘기지 않는다 — #38',
    async ({ response }) => {
      h = createHarness()
      const first = await readyRooms('A')
      const events = record()
      h.onApi(response)

      const second = await dropAndReconnect(first)
      second.ackRoom('A')
      await h.tick()

      expect(events.gone).toEqual([{ reason: 'ended', source: 'refetch' }])
      expect(events.snapshots).toEqual([])
    },
  )

  it('GET이 503이면 3,000ms 뒤 한 번 더 부르고 또 실패하면 snapshot null로 넘긴다 — #39', async () => {
    h = createHarness({ random: 0 })
    const first = await readyRooms('A')
    const events = record()
    h.onApi(() => problemResponse(503, 'server-busy'))

    const second = await dropAndReconnect(first)
    second.ackRoom('A')
    await h.tick()
    expect(h.gets('A')).toBe(1)
    await h.tick(2999)
    expect(h.gets('A')).toBe(1)
    await h.tick(1)

    expect(h.gets('A')).toBe(2)
    expect(events.snapshots).toEqual([
      {
        reason: 'resubscribed',
        snapshot: null,
        sync: null,
        receivedAtMs: Date.now(),
      },
    ])
  })

  it('GET 응답 전에 다시 끊기면 그 응답을 버린다 — #40', async () => {
    h = createHarness()
    const first = await readyRooms('A')
    const events = record()
    const response = deferred<Response>()
    h.onApi(() => response.promise)
    const second = await dropAndReconnect(first)
    second.ackRoom('A')
    await h.tick()
    expect(h.gets('A')).toBe(1)

    second.serverClose(1006)
    response.resolve(jsonResponse(200, snapshotOf('A', { viewerCount: 9 })))
    await h.tick()

    expect(events.snapshots).toEqual([])
    expect(viewerCountOf('A')).toBe(4)
  })

  it('준비된 방에 requestSnapshot을 응답 전에 두 번 불러도 GET은 1번이고 requested 1번이다 — #41', async () => {
    h = createHarness()
    await readyRooms('A')
    const events = record()
    const response = deferred<Response>()
    h.onApi(() => response.promise)

    h.connection.requestSnapshot('A')
    h.connection.requestSnapshot('A')
    response.resolve(jsonResponse(200, snapshotOf('A')))
    await h.tick()

    expect(h.gets('A')).toBe(1)
    expect(events.snapshots.map((e) => e.reason)).toEqual(['requested'])
  })

  it('다시 연결하는 중의 requestSnapshot은 무시하고 재접속 뒤 resubscribed GET 1번만 부른다 — #42', async () => {
    h = createHarness()
    const first = await readyRooms('A')
    first.serverClose(1006)
    expect(h.connection.getRoomConnection('A')).toBe('reconnecting')

    h.connection.requestSnapshot('A')
    await h.tick(3000)
    const second = await h.connect()
    second.ackRoom('A')
    await h.tick()

    expect(h.gets('A')).toBe(1)
  })

  it('목적지 셋이 not-a-member로 거절되면 재입장 1번 뒤 같은 id로 다시 구독하고 준비되면 rejoined로 넘긴다 — #43', async () => {
    h = createHarness()
    setRooms([openRoom('A')])
    const events = record()
    const socket = await h.connect()

    for (const destination of destinationsOf('A'))
      notAMember(socket, destination)
    await h.tick()

    expect(h.joins('A')).toBe(1)
    const [, , init] =
      h.apiFetch.mock.calls.find(([, path]) => path.endsWith('/join')) ?? []
    expect(init).toMatchObject({ method: 'POST', body: '{}' })
    const subscribes = framesFor(socket, 'SUBSCRIBE', 'A')
    expect(subscribes.map((f) => f.headers.id)).toEqual([
      ...destinationsOf('A'),
      ...destinationsOf('A'),
    ])
    expect(socket.ackRoom('A')).toBe(3)
    await h.tick()
    expect(events.snapshots.map((e) => e.reason)).toEqual(['rejoined'])
    expect(h.gets('A')).toBe(0)
    expect(h.connection.getRoomConnection('A')).toBe('ready')
  })

  it('재입장 뒤 다시 구독도 not-a-member면 재입장을 더 보내지 않고 failed로 둔다 — #44', async () => {
    h = createHarness()
    setRooms([openRoom('A')])
    const socket = await h.connect()
    for (const destination of destinationsOf('A'))
      notAMember(socket, destination)
    await h.tick()

    for (const destination of destinationsOf('A'))
      notAMember(socket, destination)
    await h.tick(10_000)

    expect(h.joins('A')).toBe(1)
    expect(h.connection.getRoomConnection('A')).toBe('failed')
  })

  it('재입장이 403 kicked면 rejoin으로 강퇴를 1번 낸다 — #45', async () => {
    h = createHarness()
    setRooms([openRoom('A')])
    const events = record()
    h.onApi(() => problemResponse(403, 'kicked'))
    const socket = await h.connect()

    notAMember(socket, '/topic/rooms/A/room')
    await h.tick()

    expect(events.gone).toEqual([{ reason: 'kicked', source: 'rejoin' }])
    expect(h.connection.getRoomConnection('A')).toBe('closed')
  })

  it.each([
    { status: 409, type: 'room-ended' },
    { status: 404, type: 'room-not-found' },
  ])(
    '재입장이 $status $type이면 rejoin으로 종료를 낸다 — #46',
    async ({ status, type }) => {
      h = createHarness()
      setRooms([openRoom('A')])
      const events = record()
      h.onApi(() => problemResponse(status, type))
      const socket = await h.connect()

      notAMember(socket, '/topic/rooms/A/sync')
      await h.tick()

      expect(events.gone).toEqual([{ reason: 'ended', source: 'rejoin' }])
    },
  )

  it('준비된 뒤 room 목적지가 not-a-member로 거둬지면 같은 재입장을 한다 — #47', async () => {
    h = createHarness()
    const socket = await readyRooms('A')
    const events = record()

    notAMember(socket, '/topic/rooms/A/room')
    await h.tick()
    expect(h.joins('A')).toBe(1)
    expect(h.connection.getRoomConnection('A')).toBe('reconnecting')
    expect(framesFor(socket, 'SUBSCRIBE', 'A').at(-1)?.headers.id).toBe(
      '/topic/rooms/A/room',
    )
    expect(socket.ackRoom('A')).toBe(1)
    await h.tick()

    expect(events.snapshots.map((e) => e.reason)).toEqual(['rejoined'])
    expect(h.connection.getRoomConnection('A')).toBe('ready')
  })

  it('sync 구독이 internal-error면 3,000ms 뒤 그 목적지만 다시 구독하고 셋째 거절 뒤 failed로 둔다 — #48', async () => {
    h = createHarness({ random: 0 })
    setRooms([openRoom('A')])
    const socket = await h.connect()
    socket.ackRoom('A', ['room', 'chat'])
    const internalError = () =>
      socket.problem({
        type: 'internal-error',
        status: 500,
        destination: '/topic/rooms/A/sync',
      })
    const syncSubscribes = () =>
      framesFor(socket, 'SUBSCRIBE', 'A').filter((f) =>
        f.headers.id?.endsWith('/sync'),
      ).length

    internalError()
    await h.tick(2999)
    expect(syncSubscribes()).toBe(1)
    await h.tick(1)
    expect(syncSubscribes()).toBe(2)
    expect(framesFor(socket, 'SUBSCRIBE', 'A')).toHaveLength(4)

    internalError()
    await h.tick(3000)
    expect(syncSubscribes()).toBe(3)
    internalError()
    await h.tick(10_000)

    expect(syncSubscribes()).toBe(3)
    expect(h.connection.getRoomConnection('A')).toBe('failed')
  })

  it.each([
    { type: 'kicked', reason: 'kicked' },
    { type: 'room-ended', reason: 'ended' },
    { type: 'room-not-found', reason: 'ended' },
  ])(
    '재접속 뒤 구독이 $type로 거절되면 subscribe로 $reason을 낸다 — #49',
    async ({ type, reason }) => {
      h = createHarness()
      const first = await readyRooms('A')
      const events = record()

      const second = await dropAndReconnect(first)
      second.problem({ type, destination: '/topic/rooms/A/room' })
      await h.tick()

      expect(events.gone).toEqual([{ reason, source: 'subscribe' }])
    },
  )

  it.each(['connection-room-limit-reached', 'invalid-destination'])(
    '구독이 %s로 거절되면 그 방만 failed로 두고 기록 1줄을 남긴다 — #50',
    async (type) => {
      h = createHarness()
      setRooms([openRoom('A'), openRoom('B')])
      const socket = await h.connect()
      socket.ackRoom('B')

      for (const destination of destinationsOf('A'))
        socket.problem({ type, status: 409, destination })
      await h.tick(10_000)

      expect(h.connection.getRoomConnection('A')).toBe('failed')
      expect(h.connection.getRoomConnection('B')).toBe('ready')
      expect(h.warn).toHaveBeenCalledTimes(1)
      expect(socket.isClosed).toBe(false)
    },
  )

  it('연결은 그대로인 채 A /sync만 internal-error로 다시 구독해 준비되면 GET 1번 뒤 resubscribed를 A에만 넘긴다 — #84', async () => {
    h = createHarness({ random: 0 })
    const socket = await readyRooms('A', 'B')
    const eventsA = record('A')
    const eventsB = record('B')
    const socketCount = h.sockets.length

    socket.problem({
      type: 'internal-error',
      status: 500,
      destination: '/topic/rooms/A/sync',
    })
    await h.tick()
    expect(h.connection.getRoomConnection('A')).toBe('reconnecting')
    await h.tick(3000)
    expect(socket.ackRoom('A')).toBe(1)
    await h.tick()

    expect(h.connection.getRoomConnection('A')).toBe('ready')
    expect(h.gets('A')).toBe(1)
    expect(eventsA.snapshots.map((e) => e.reason)).toEqual(['resubscribed'])
    expect(eventsA.snapshots[0]?.snapshot).toEqual(snapshotOf('A'))
    expect(h.gets('B')).toBe(0)
    expect(eventsB.snapshots).toEqual([])
    expect(h.sockets.length).toBe(socketCount)
    expect(socket.isClosed).toBe(false)
  })

  it('준비됐던 A가 failed가 된 뒤 reconnect()로 셋을 다시 구독해 준비되면 GET 1번 뒤 resubscribed 1번이다 — #85', async () => {
    h = createHarness({ random: 0 })
    const socket = await readyRooms('A')
    const events = record()
    const internalError = () =>
      socket.problem({
        type: 'internal-error',
        status: 500,
        destination: '/topic/rooms/A/sync',
      })
    for (let attempt = 0; attempt < 3; attempt += 1) {
      internalError()
      await h.tick(3000)
    }
    expect(h.connection.getRoomConnection('A')).toBe('failed')
    expect(h.gets('A')).toBe(0)
    const subscribesBefore = framesFor(socket, 'SUBSCRIBE', 'A').length

    h.connection.reconnect()
    await h.tick()
    expect(framesFor(socket, 'SUBSCRIBE', 'A').length - subscribesBefore).toBe(
      3,
    )
    socket.ackRoom('A')
    await h.tick()

    expect(h.connection.getRoomConnection('A')).toBe('ready')
    expect(h.gets('A')).toBe(1)
    expect(events.snapshots.map((e) => e.reason)).toEqual(['resubscribed'])
    expect(socket.isClosed).toBe(false)
  })

  it('requested GET이 진행 중일 때 A /sync만 다시 구독해 준비되면 그 GET이 끝난 뒤 GET을 1번 더 해 새 스냅샷을 resubscribed로 1번 넘긴다 — #84', async () => {
    h = createHarness({ random: 0 })
    const socket = await readyRooms('A')
    const events = record()
    const stale = snapshotOf('A', { viewerCount: 5 })
    const fresh = snapshotOf('A', {
      viewerCount: 7,
      sync: { playing: true, positionMs: 1000, syncVersion: 9 },
    })
    const inFlight = deferred<Response>()
    let calls = 0
    h.onApi(() => {
      calls += 1
      return calls === 1 ? inFlight.promise : jsonResponse(200, fresh)
    })

    h.connection.requestSnapshot('A')
    socket.problem({
      type: 'internal-error',
      status: 500,
      destination: '/topic/rooms/A/sync',
    })
    await h.tick(3000)
    expect(socket.ackRoom('A')).toBe(1)
    await h.tick()
    expect(h.connection.getRoomConnection('A')).toBe('ready')
    expect(h.gets('A')).toBe(1)
    expect(events.snapshots).toEqual([])

    inFlight.resolve(jsonResponse(200, stale))
    await h.tick()

    expect(h.gets('A')).toBe(2)
    expect(events.snapshots.map((e) => [e.reason, e.snapshot])).toEqual([
      ['requested', stale],
      ['resubscribed', fresh],
    ])
    expect(viewerCountOf('A')).toBe(7)
  })

  it.each([
    {
      label: '503',
      fail: (inFlight: ReturnType<typeof deferred<Response>>) =>
        inFlight.resolve(problemResponse(503, 'server-busy')),
      again: () => problemResponse(503, 'server-busy'),
    },
    {
      label: '네트워크 오류',
      fail: (inFlight: ReturnType<typeof deferred<Response>>) =>
        inFlight.reject(new TypeError('Failed to fetch')),
      again: (): Response => {
        throw new TypeError('Failed to fetch')
      },
    },
  ])(
    '재구독을 기다리는 진행 중 requested GET이 $label로 재시도까지 실패하면 requested를 snapshot null로 넘긴 뒤 GET을 1번 더 해 resubscribed를 1번 넘긴다 — #84',
    async ({ fail, again }) => {
      h = createHarness({ random: 0 })
      const socket = await readyRooms('A')
      const events = record()
      const fresh = snapshotOf('A', { viewerCount: 7 })
      const inFlight = deferred<Response>()
      let calls = 0
      h.onApi(() => {
        calls += 1
        if (calls === 1) return inFlight.promise
        if (calls === 2) return again()
        return jsonResponse(200, fresh)
      })

      h.connection.requestSnapshot('A')
      socket.problem({
        type: 'internal-error',
        status: 500,
        destination: '/topic/rooms/A/sync',
      })
      await h.tick(3000)
      socket.ackRoom('A')
      await h.tick()
      expect(h.connection.getRoomConnection('A')).toBe('ready')
      expect(h.gets('A')).toBe(1)

      fail(inFlight)
      await h.tick()
      expect(h.gets('A')).toBe(1)
      expect(events.snapshots).toEqual([])
      await h.tick(3000)

      expect(h.gets('A')).toBe(3)
      expect(events.snapshots.map((e) => [e.reason, e.snapshot])).toEqual([
        ['requested', null],
        ['resubscribed', fresh],
      ])
      expect(viewerCountOf('A')).toBe(7)

      await h.tick(10_000)
      expect(h.gets('A')).toBe(3)
      expect(events.snapshots).toHaveLength(2)
    },
  )

  it('재구독을 기다리는 진행 중 GET 도중 소켓이 끊기면 그 응답은 버리고 재접속 뒤 resubscribed를 1번만 넘긴다 — #84', async () => {
    h = createHarness({ random: 0 })
    const socket = await readyRooms('A')
    const events = record()
    const inFlight = deferred<Response>()
    let calls = 0
    h.onApi(() => {
      calls += 1
      return calls === 1
        ? inFlight.promise
        : jsonResponse(200, snapshotOf('A', { viewerCount: 7 }))
    })

    h.connection.requestSnapshot('A')
    socket.problem({
      type: 'internal-error',
      status: 500,
      destination: '/topic/rooms/A/sync',
    })
    await h.tick(3000)
    socket.ackRoom('A')
    await h.tick()
    const second = await dropAndReconnect(socket)
    second.ackRoom('A')
    await h.tick()
    inFlight.resolve(jsonResponse(200, snapshotOf('A', { viewerCount: 5 })))
    await h.tick()

    expect(h.gets('A')).toBe(2)
    expect(events.snapshots.map((e) => e.reason)).toEqual(['resubscribed'])
    expect(viewerCountOf('A')).toBe(7)
  })
})
