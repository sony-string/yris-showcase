import { afterEach, describe, expect, it } from 'vitest'
import { AccountUnavailableError } from '@/lib/cowatch/account'
import {
  createHarness,
  openRoom,
  setRooms,
  type FakeWebSocket,
  type Harness,
} from '@/test/cowatch/realtime-harness'

/** SPEC-FDH-234-ext-connection §4 — 닫힘 분류·재접속·하트비트(케이스 19~35·75). */

const TEN_MINUTES = 10 * 60 * 1000

let h: Harness

afterEach(() => h.dispose())

async function readyRoom(heartBeat = '0,0') {
  setRooms([openRoom('A')])
  const socket = await h.connect('U1', heartBeat)
  socket.ackRoom('A')
  await h.tick()
  return socket
}

/** 지금부터 `ms` 뒤에 정확히 새 소켓 하나가 생기는지 본다. */
async function expectNextSocketAfter(ms: number) {
  const count = h.sockets.length
  if (ms > 0) {
    await h.tick(ms - 1)
    expect(h.sockets).toHaveLength(count)
  }
  await h.tick(ms > 0 ? 1 : 0)
  expect(h.sockets).toHaveLength(count + 1)
}

/** 소켓을 열어 CONNECT까지 보낸 상태(CONNECTED 전). */
async function openNextSocket(): Promise<FakeWebSocket> {
  await h.tick()
  const socket = h.socket()
  socket.open()
  return socket
}

function stompError(socket: FakeWebSocket, type: string) {
  socket.error(
    JSON.stringify({
      type,
      title: type,
      status: 401,
      detail: null,
      destination: null,
      requestId: null,
    }),
    type,
  )
}

describe('createRealtimeConnection', () => {
  it.each([
    { random: 0, delay: 0 },
    { random: 0.9995, delay: 1999 },
  ])(
    '1012면 random $random에 $delay ms 뒤 다시 붙고 그동안 reconnecting이다 — #19',
    async ({ random, delay }) => {
      h = createHarness({ random })
      const socket = await readyRoom()

      socket.serverClose(1012)
      expect(h.connection.getStatus().status).toBe('reconnecting')

      await expectNextSocketAfter(delay)
      h.socket().open()
      expect(h.socket().commands('CONNECT')).toHaveLength(1)
    },
  )

  it('1001이면 random 0.5에 1,000ms 뒤 다시 붙는다 — #20', async () => {
    h = createHarness({ random: 0.5 })
    const socket = await readyRoom()

    socket.serverClose(1001)

    await expectNextSocketAfter(1000)
  })

  it.each(
    [1006, 1000, 1011, 4001, 4500].flatMap((code) => [
      { code, random: 0, delay: 3000 },
      { code, random: 0.5, delay: 4000 },
    ]),
  )(
    '그 밖의 닫힘 $code는 random $random에 $delay ms 뒤 다시 붙는다 — #21',
    async ({ code, random, delay }) => {
      h = createHarness({ random })
      const socket = await readyRoom()

      socket.serverClose(code)

      await expectNextSocketAfter(delay)
    },
  )

  it.each(['frame-rate-exceeded', 'too-many-connections'])(
    '1008 사유 %s면 server-protection으로 멈추고 방 값도 stopped이며 다시 붙지 않는다 — #22',
    async (reason) => {
      h = createHarness()
      const socket = await readyRoom()

      socket.serverClose(1008, reason)
      await h.tick(TEN_MINUTES)

      expect(h.connection.getStatus()).toMatchObject({
        status: 'stopped',
        stopReason: 'server-protection',
      })
      expect(h.connection.getRoomConnection('A')).toBe('stopped')
      expect(h.sockets).toHaveLength(1)
    },
  )

  it('CONNECT가 unauthenticated로 거절되면 rejected로 새 AT를 받아 지연 없이 다시 붙는다 — #23', async () => {
    h = createHarness()
    setRooms([openRoom('A')])
    const socket = await openNextSocket()
    expect(socket.commands('CONNECT')[0]?.headers.Authorization).toBe(
      'Bearer AT1',
    )

    stompError(socket, 'unauthenticated')
    socket.serverClose(1002)
    await expectNextSocketAfter(0)

    expect(h.getAccessToken.mock.calls).toEqual([[], [{ rejected: 'AT1' }]])
    const next = h.socket()
    next.open()
    expect(next.commands('CONNECT')[0]?.headers.Authorization).toBe(
      'Bearer AT2',
    )
  })

  it('unauthenticated가 연달아 오면 둘째부터 rejected로 받고 3~5초 뒤 붙는다 — #24', async () => {
    h = createHarness({ random: 0 })
    setRooms([openRoom('A')])
    const first = await openNextSocket()
    stompError(first, 'unauthenticated')
    first.serverClose(1002)
    const second = await openNextSocket()

    stompError(second, 'unauthenticated')
    second.serverClose(1002)

    await expectNextSocketAfter(3000)
    expect(h.getAccessToken).toHaveBeenLastCalledWith({ rejected: 'AT2' })
  })

  it('토큰을 받다 로그아웃을 알면 CONNECT 없이 로그아웃과 같이 정리한다 — #25', async () => {
    h = createHarness()
    setRooms([openRoom('A')])
    const socket = await openNextSocket()
    h.getAccessToken.mockRejectedValueOnce(
      new AccountUnavailableError('signed-out'),
    )

    stompError(socket, 'unauthenticated')
    socket.serverClose(1002)
    await h.tick(TEN_MINUTES)

    expect(h.sockets).toHaveLength(1)
    expect(h.connection.getStatus().status).toBe('idle')
    expect(h.connection.getRoomConnection('A')).toBeNull()
  })

  it('토큰을 연결 실패로 못 받으면 3~5초 뒤 다시 받는다 — #26', async () => {
    h = createHarness({ random: 0 })
    h.getAccessToken.mockRejectedValueOnce(
      new AccountUnavailableError('unreachable'),
    )

    setRooms([openRoom('A')])
    await h.tick()
    expect(h.getAccessToken).toHaveBeenCalledTimes(1)
    expect(h.sockets).toHaveLength(0)

    await h.tick(2999)
    expect(h.getAccessToken).toHaveBeenCalledTimes(1)
    await h.tick(1)
    expect(h.getAccessToken).toHaveBeenCalledTimes(2)
    expect(h.sockets).toHaveLength(1)
  })

  it('본문 없는 ERROR Session closed 뒤 1002면 random 0.25에 500ms 뒤 붙는다 — #27', async () => {
    h = createHarness({ random: 0.25 })
    const socket = await readyRoom()

    socket.error('', 'Session closed.')
    socket.serverClose(1002)

    await expectNextSocketAfter(500)
  })

  it('heartbeat-required로 거절되면 client-error로 멈추고 다시 붙지 않는다 — #28', async () => {
    h = createHarness()
    setRooms([openRoom('A')])
    const socket = await openNextSocket()

    stompError(socket, 'heartbeat-required')
    socket.serverClose(1002)
    await h.tick(TEN_MINUTES)

    expect(h.connection.getStatus()).toMatchObject({
      status: 'stopped',
      stopReason: 'client-error',
    })
    expect(h.sockets).toHaveLength(1)
  })

  it('다른 슬러그 ERROR 뒤 1002면 3~5초 뒤 붙는다 — #29', async () => {
    h = createHarness({ random: 0 })
    const socket = await readyRoom()

    stompError(socket, 'invalid-request')
    socket.serverClose(1002)

    await expectNextSocketAfter(3000)
  })

  it('1012 뒤 0ms 시도의 소켓이 1006으로 닫히면 둘째 시도는 3,000ms 뒤다 — #30', async () => {
    h = createHarness({ random: 0 })
    const socket = await readyRoom()
    socket.serverClose(1012)
    await expectNextSocketAfter(0)

    h.socket().serverClose(1006)

    await expectNextSocketAfter(3000)
  })

  it('재접속 중 옛 소켓의 늦은 close는 상태와 예약을 바꾸지 않는다 — #31', async () => {
    h = createHarness({ random: 0.5 })
    const old = await readyRoom()
    old.serverClose(1012)
    const statuses: string[] = []
    h.connection.subscribeStatus((s) => statuses.push(s.status))

    old.onclose?.({ code: 1006, reason: '', wasClean: false })

    expect(statuses).toEqual([])
    expect(h.connection.getStatus().status).toBe('reconnecting')
    await expectNextSocketAfter(1000)
    await h.tick(10_000)
    expect(h.sockets).toHaveLength(2)
  })

  it('CONNECTED 없이 10,000ms가 지나면 소켓을 닫고 13,000ms에 다시 붙는다 — #32', async () => {
    h = createHarness({ random: 0 })
    setRooms([openRoom('A')])
    const socket = await openNextSocket()

    await h.tick(9999)
    expect(socket.isClosed).toBe(false)
    await h.tick(1)
    expect(socket.isClosed).toBe(true)

    await expectNextSocketAfter(3000)
    expect(Date.now()).toBe(13_000)
  })

  it('CONNECTED 뒤 서버 무소식이 20,000ms를 넘으면 소켓을 버리고 3,000ms 뒤 다시 붙는다 — #33', async () => {
    h = createHarness({ random: 0 })
    const socket = await readyRoom('10000,10000')

    await h.tick(20_000)
    expect(socket.isClosed).toBe(false)
    await h.tick(10_000)
    expect(socket.isClosed).toBe(true)
    expect(h.connection.getStatus().status).toBe('reconnecting')

    await expectNextSocketAfter(3000)
  })

  it.each([
    { idle: 5000, lf: 1 },
    { idle: 4999, lf: 0 },
  ])(
    '마지막 송신 뒤 $idle ms에 서버 LF를 받으면 LF를 $lf개 보낸다 — #34',
    async ({ idle, lf }) => {
      h = createHarness()
      const socket = await readyRoom()

      await h.tick(idle)
      socket.heartbeat()

      expect(socket.lfCount).toBe(lf)
    },
  )

  it('마지막 송신 뒤 6,000ms에 MESSAGE, 1,000ms 뒤 또 MESSAGE면 LF는 1개다 — #35', async () => {
    h = createHarness()
    const socket = await readyRoom()

    await h.tick(6000)
    socket.message('/topic/rooms/A/sync', { type: 'sync.state' })
    await h.tick(1000)
    socket.message('/topic/rooms/A/sync', { type: 'sync.state' })

    expect(socket.lfCount).toBe(1)
  })

  it('멈춘 상태에서 reconnect하면 곧바로 붙고 그 연결이 1006이면 3,000ms 뒤 다시 붙는다 — #75', async () => {
    h = createHarness({ random: 0 })
    const socket = await readyRoom()
    socket.serverClose(1008)
    expect(h.connection.getStatus().status).toBe('stopped')

    h.connection.reconnect()
    expect(h.connection.getStatus().status).toBe('connecting')
    await expectNextSocketAfter(0)

    h.socket().serverClose(1006)
    await expectNextSocketAfter(3000)
  })

  it('재접속 대기 중 reconnect하면 예약을 지우고 곧바로 붙는다 — #75', async () => {
    h = createHarness({ random: 0 })
    const socket = await readyRoom()
    socket.serverClose(1006)

    await h.tick(1000)
    h.connection.reconnect()
    await expectNextSocketAfter(0)
    await h.connect()

    await h.tick(TEN_MINUTES)
    expect(h.sockets).toHaveLength(2)
    expect(h.connection.getStatus().status).toBe('connected')
  })
})
