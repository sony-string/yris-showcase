import { afterEach, describe, expect, it } from 'vitest'
import { useOpenRoomsStore } from '@/stores/open-rooms-store'
import { newRequestId } from '@/lib/cowatch/realtime/request-id'
import {
  createHarness,
  openRoom,
  setRooms,
  type Harness,
} from '@/test/cowatch/realtime-harness'

/** SPEC-FDH-234-ext-connection §4 — 보내기·요청 ID(케이스 65~69). */

let h: Harness | null = null

afterEach(() => {
  h?.dispose()
  h = null
})

async function readyRoom(harness: Harness) {
  setRooms([openRoom('A')])
  const socket = await harness.connect()
  socket.ackRoom('A')
  await harness.tick()
  return socket
}

/** SEND 프레임 전체(명령·헤더 줄·빈 줄·본문·NUL) 바이트가 `bytes`가 되는 채팅 본문. */
function bodyOfFrameSize(bytes: number) {
  const overhead = new TextEncoder().encode(
    'SEND\ndestination:/app/rooms/A/chat\nx-request-id:Kq7Zp2Lm\ncontent-type:application/json\n\n{"text":""}\0',
  ).length
  return { text: 'a'.repeat(bytes - overhead) }
}

describe('createRealtimeConnection', () => {
  it('준비된 방에 send하면 sent를 돌려주고 §3.3과 같은 SEND 1개를 보낸다 — #65', async () => {
    const harness = (h = createHarness())
    const socket = await readyRoom(harness)

    const result = harness.connection.send(
      'A',
      'sync',
      { type: 'pause' },
      'Kq7Zp2Lm',
    )

    expect(result).toBe('sent')
    const sends = socket.commands('SEND')
    expect(sends).toEqual([
      {
        command: 'SEND',
        headers: {
          destination: '/app/rooms/A/sync',
          'x-request-id': 'Kq7Zp2Lm',
          'content-type': 'application/json',
        },
        body: '{"type":"pause"}',
      },
    ])
    expect(socket.sent.at(-1)).toBe(
      'SEND\ndestination:/app/rooms/A/sync\nx-request-id:Kq7Zp2Lm\ncontent-type:application/json\n\n{"type":"pause"}\0',
    )
  })

  it('끊긴 동안의 send는 not-connected이고 재접속 뒤에도 보내지 않는다 — #66', async () => {
    const harness = (h = createHarness())
    const first = await readyRoom(harness)
    first.serverClose(1006)

    const result = harness.connection.send(
      'A',
      'sync',
      { type: 'pause' },
      'Kq7Zp2Lm',
    )
    await harness.tick(3000)
    const second = await harness.connect()
    second.ackRoom('A')
    await harness.tick()

    expect(result).toBe('not-connected')
    expect(first.commands('SEND')).toHaveLength(0)
    expect(second.commands('SEND')).toHaveLength(0)
  })

  it.each(['subscribing', 'failed', 'closed'] as const)(
    '방이 %s면 room-not-ready이고 SEND를 보내지 않는다 — #67',
    async (state) => {
      const harness = (h = createHarness())
      setRooms([openRoom('A'), openRoom('B')])
      const socket = await harness.connect()
      socket.ackRoom('B')
      if (state === 'failed')
        socket.problem({
          type: 'invalid-destination',
          destination: '/topic/rooms/A/room',
        })
      if (state === 'closed') {
        socket.ackRoom('A')
        await harness.tick()
        useOpenRoomsStore.getState().markClosed('A', 'ended')
      }
      await harness.tick()
      expect(harness.connection.getRoomConnection('A')).toBe(state)

      const result = harness.connection.send(
        'A',
        'chat',
        { text: '안녕' },
        'Kq7Zp2Lm',
      )

      expect(result).toBe('room-not-ready')
      expect(socket.commands('SEND')).toHaveLength(0)
    },
  )

  it.each([
    { label: 'requestId c9f2', requestId: 'c9f2', body: { text: '안녕' } },
    {
      label: '프레임 8,193바이트',
      requestId: 'Kq7Zp2Lm',
      body: bodyOfFrameSize(8193),
    },
  ])(
    '$label이면 예외를 던지고 보내지 않으며 연결은 그대로다 — #68',
    async ({ requestId, body }) => {
      const harness = (h = createHarness())
      const socket = await readyRoom(harness)

      expect(() =>
        harness.connection.send('A', 'chat', body, requestId),
      ).toThrow()

      expect(socket.commands('SEND')).toHaveLength(0)
      expect(socket.isClosed).toBe(false)
      expect(harness.connection.getStatus().status).toBe('connected')
    },
  )

  it('프레임이 딱 8,192바이트면 보낸다 — #68', async () => {
    const harness = (h = createHarness())
    const socket = await readyRoom(harness)

    const result = harness.connection.send(
      'A',
      'chat',
      bodyOfFrameSize(8192),
      'Kq7Zp2Lm',
    )

    expect(result).toBe('sent')
    expect(new TextEncoder().encode(socket.sent.at(-1)).length).toBe(8192)
  })
})

describe('newRequestId', () => {
  it('1,000번 만들어도 모두 영숫자 8자다 — #69', () => {
    const ids = Array.from({ length: 1000 }, () => newRequestId())

    for (const id of ids) expect(id).toMatch(/^[A-Za-z0-9]{8}$/)
    expect(new Set(ids).size).toBeGreaterThan(990)
  })
})
