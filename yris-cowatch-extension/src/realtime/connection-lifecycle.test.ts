import { afterEach, describe, expect, it } from 'vitest'
import { useOpenRoomsStore } from '@/stores/open-rooms-store'
import {
  RECONSENT,
  SIGNED_OUT,
  UNREACHABLE,
  createHarness,
  destinationsOf,
  guest,
  openRoom,
  setRooms,
  signedIn,
  snapshotOf,
  type Harness,
} from '@/test/realtime-harness'

/** SPEC-FDH-234-ext-connection §4 — 연결 열고 닫기·CONNECT(케이스 1~8). */

const TEN_MINUTES = 10 * 60 * 1000

let h: Harness

afterEach(() => h.dispose())

async function readyRooms(...roomIds: string[]) {
  setRooms(roomIds.map((id) => openRoom(id)))
  const socket = await h.connect()
  for (const id of roomIds) socket.ackRoom(id)
  await h.tick()
  return socket
}

describe('createRealtimeConnection', () => {
  it('로그인 전에는 소켓을 열지 않고 로그인하면 CONNECT 1번으로 connecting에서 connected가 된다 — #1', async () => {
    h = createHarness({ account: SIGNED_OUT })
    const statuses: string[] = []
    h.connection.subscribeStatus((s) => statuses.push(s.status))

    setRooms([openRoom('A')])
    await h.tick(1000)
    expect(h.sockets).toHaveLength(0)

    h.account.set(signedIn())
    const socket = await h.connect()

    expect(socket.commands('CONNECT')).toHaveLength(1)
    expect(statuses).toEqual(['connecting', 'connected'])
  })

  it.each([
    { label: '빈 목록', rooms: [] },
    {
      label: '종료로 닫힌 줄',
      rooms: [openRoom('A', { closed: 'ended' })],
    },
    { label: '스냅샷 없는 줄', rooms: [openRoom('A', { snapshot: null })] },
  ])(
    '구독할 방이 없으면 소켓을 열지 않고 idle이다 — $label — #2',
    async ({ rooms }) => {
      h = createHarness()

      setRooms(rooms)
      await h.tick(10_000)

      expect(h.sockets).toHaveLength(0)
      expect(h.getAccessToken).not.toHaveBeenCalled()
      expect(h.connection.getStatus().status).toBe('idle')
    },
  )

  it.each([
    {
      base: 'https://cowatch.yris.live',
      url: 'wss://cowatch.yris.live/ws',
    },
    { base: 'http://localhost:8082', url: 'ws://localhost:8082/ws' },
  ])(
    '$base 주소로 $url에 v12.stomp로 붙고 CONNECT 헤더 넷을 싣는다 — #3',
    async ({ base, url }) => {
      h = createHarness({ cowatchBaseUrl: base, globalWebSocket: true })
      setRooms([openRoom('A')])
      await h.tick()

      const socket = h.socket()
      socket.open()

      expect(socket.url).toBe(url)
      expect(socket.protocols).toEqual(['v12.stomp'])
      const [connect] = socket.commands('CONNECT')
      expect(connect?.headers).toEqual({
        'accept-version': '1.2',
        Authorization: 'Bearer AT1',
        'heart-beat': '10000,10000',
        'x-client': 'extension/0.1.0',
      })
    },
  )

  it('마지막 방이 빠지면 UNSUBSCRIBE 3 → DISCONNECT 뒤 닫고 idle로 둔다 — #4', async () => {
    h = createHarness()
    const socket = await readyRooms('A')
    const before = socket.frames.length

    useOpenRoomsStore.getState().remove('A')
    await h.tick()

    const after = socket.frames.slice(before)
    expect(after.map((f) => f.command)).toEqual([
      'UNSUBSCRIBE',
      'UNSUBSCRIBE',
      'UNSUBSCRIBE',
      'DISCONNECT',
    ])
    expect(after.slice(0, 3).map((f) => f.headers.id)).toEqual(
      destinationsOf('A'),
    )
    expect(socket.isClosed).toBe(true)
    expect(h.connection.getStatus().status).toBe('idle')
    await h.tick(TEN_MINUTES)
    expect(h.sockets).toHaveLength(1)
  })

  it('로그아웃이면 소켓을 닫고 방 연결 값을 null로 지우며 다시 붙지 않는다 — #5', async () => {
    h = createHarness()
    const socket = await readyRooms('A', 'B')
    expect(h.connection.getRoomConnection('A')).toBe('ready')

    h.account.set(SIGNED_OUT)
    await h.tick()

    expect(socket.isClosed).toBe(true)
    expect(h.connection.getRoomConnection('A')).toBeNull()
    expect(h.connection.getRoomConnection('B')).toBeNull()
    expect(h.connection.getStatus().status).toBe('idle')
    await h.tick(TEN_MINUTES)
    expect(h.sockets).toHaveLength(1)
  })

  it('재동의 필요면 로그아웃과 같이 닫는다 — #6', async () => {
    h = createHarness()
    const socket = await readyRooms('A', 'B')

    h.account.set(RECONSENT)
    await h.tick(TEN_MINUTES)

    expect(socket.isClosed).toBe(true)
    expect(h.connection.getRoomConnection('A')).toBeNull()
    expect(h.connection.getRoomConnection('B')).toBeNull()
    expect(h.sockets).toHaveLength(1)
  })

  it('다른 계정으로 바뀌면 onAccountChange로 닫고 메모리를 지운다 — #6', async () => {
    h = createHarness()
    const socket = await readyRooms('A', 'B')

    h.account.set(signedIn('U2'))
    await h.tick(TEN_MINUTES)

    expect(socket.isClosed).toBe(true)
    expect(h.connection.getRoomConnection('A')).toBeNull()
    expect(h.connection.getRoomConnection('B')).toBeNull()
    expect(h.connection.getStatus()).toMatchObject({
      status: 'idle',
      userId: null,
    })
    expect(h.sockets).toHaveLength(1)
  })

  it('계정이 연결 실패 신호여도 열린 연결은 두고 프레임을 보내지 않는다 — #7', async () => {
    h = createHarness()
    const socket = await readyRooms('A')
    const sent = socket.sent.length

    h.account.set(UNREACHABLE)
    await h.tick(1000)

    expect(socket.isClosed).toBe(false)
    expect(socket.sent.length).toBe(sent)
    expect(h.connection.getStatus().status).toBe('connected')
    expect(h.connection.getRoomConnection('A')).toBe('ready')
  })

  it('CONNECTED user-name이 계정 uid와 다르면 닫고 client-error로 멈추며 기록 1줄을 남긴다 — #8', async () => {
    h = createHarness()
    setRooms([openRoom('A', { snapshot: snapshotOf('A') })])

    const socket = await h.connect('U2')

    expect(socket.isClosed).toBe(true)
    expect(h.connection.getStatus()).toMatchObject({
      status: 'stopped',
      stopReason: 'client-error',
    })
    expect(h.warn).toHaveBeenCalledTimes(1)
    await h.tick(TEN_MINUTES)
    expect(h.sockets).toHaveLength(1)
    expect(socket.commands('CONNECT')).toHaveLength(1)
  })

  it('비회원이어도 회원처럼 CONNECT 1번으로 연결되고 user-name을 비회원 번호와 맞춘다', async () => {
    h = createHarness({ account: SIGNED_OUT })
    setRooms([openRoom('A')])
    await h.tick(1000)
    expect(h.sockets).toHaveLength(0)

    h.account.set(guest('G1'))
    const socket = await h.connect('G1')

    expect(socket.commands('CONNECT')).toHaveLength(1)
    expect(h.connection.getStatus()).toMatchObject({
      status: 'connected',
      userId: 'G1',
    })
  })

  it('비회원 → 회원(웹 로그인)이면 다른 계정이라 닫고 메모리를 지운다', async () => {
    h = createHarness({ account: guest('G1') })
    setRooms([openRoom('A')])
    const socket = await h.connect('G1')
    socket.ackRoom('A')
    await h.tick()

    h.account.set(signedIn('U1'))
    await h.tick(TEN_MINUTES)

    expect(socket.isClosed).toBe(true)
    expect(h.connection.getRoomConnection('A')).toBeNull()
    expect(h.connection.getStatus()).toMatchObject({ userId: null })
  })
})
