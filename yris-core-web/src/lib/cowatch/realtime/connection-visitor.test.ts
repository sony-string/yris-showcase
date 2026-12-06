import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import {
  createHarness,
  deferred,
  openRoom,
  setRooms,
  type Harness,
} from '@/test/cowatch/realtime-harness'
import { setTimeZone } from '@/test/cowatch/time-zone'

/** CONNECT의 방문자 번호·기록 거부 표시. */

const A = '3f2504e0-4f89-41d3-9a0c-0305e82c3301'
const B = '9b2c7d1e-0a4f-4c3b-8e21-6d5f4a3b2c10'

let h: Harness

beforeEach(() => setTimeZone('Asia/Seoul'))
afterEach(() => h.dispose())

async function connectHeaders() {
  setRooms([openRoom('A')])
  const socket = await h.connect()
  return socket.commands('CONNECT')[0]?.headers
}

describe('createRealtimeConnection CONNECT 헤더', () => {
  it('번호가 있으면 Authorization·x-client와 X-Yris-Visitor-Id를 싣고 거부 표시는 없다 — #23', async () => {
    h = createHarness()
    h.getVisitorId.mockResolvedValue(A)

    const headers = await connectHeaders()

    expect(headers).toMatchObject({
      Authorization: 'Bearer AT1',
      'x-client': 'web/0.1.0',
      'X-Yris-Visitor-Id': A,
    })
    expect(headers).not.toHaveProperty('X-Yris-No-Track')
  })

  it('번호가 없으면 칸 없이 연결이 성립한다 — #24', async () => {
    h = createHarness()

    const headers = await connectHeaders()

    expect(Object.keys(headers ?? {})).not.toContain('X-Yris-Visitor-Id')
    expect(h.connection.getStatus().status).toBe('connected')
  })

  it('번호 읽기가 reject해도 연결 실패로 세지 않고 번호 없이 붙는다 — #24', async () => {
    h = createHarness()
    h.getVisitorId.mockRejectedValue(new Error('boom'))

    const headers = await connectHeaders()

    expect(Object.keys(headers ?? {})).not.toContain('X-Yris-Visitor-Id')
    expect(h.sockets).toHaveLength(1)
    expect(h.connection.getStatus().status).toBe('connected')
  })

  it('Europe/London이면 X-Yris-Visitor-Id와 X-Yris-No-Track: 1을 이 대소문자 그대로 싣는다 — #25', async () => {
    setTimeZone('Europe/London')
    h = createHarness()
    h.getVisitorId.mockResolvedValue(A)
    setRooms([openRoom('A')])
    await h.tick()
    const socket = h.socket()
    socket.open()

    // 프레임 원문에서 헤더 이름의 대소문자를 본다.
    const raw = socket.sent.find((data) => data.startsWith('CONNECT'))
    expect(raw).toContain(`\nX-Yris-Visitor-Id:${A}\n`)
    expect(raw).toContain('\nX-Yris-No-Track:1\n')
  })

  it('재접속하면 그때의 번호를 다시 읽어 싣는다 — #26', async () => {
    h = createHarness()
    h.getVisitorId.mockResolvedValue(A)
    const first = await connectHeaders()
    expect(first?.['X-Yris-Visitor-Id']).toBe(A)

    h.getVisitorId.mockResolvedValue(B)
    h.socket().serverClose(1012)
    await h.tick(2000)
    h.socket().open()

    expect(h.sockets).toHaveLength(2)
    expect(h.socket().commands('CONNECT')[0]?.headers).toMatchObject({
      'X-Yris-Visitor-Id': B,
    })
  })

  it('번호 읽기가 토큰보다 늦게 끝나면 둘 다 끝난 뒤 CONNECT 1회이고 시도 수가 늘지 않는다 — #27', async () => {
    h = createHarness()
    const late = deferred<string | null>()
    h.getVisitorId.mockReturnValue(late.promise)
    setRooms([openRoom('A')])
    await h.tick(5000)

    expect(h.getAccessToken).toHaveBeenCalledTimes(1)
    expect(h.sockets).toHaveLength(0)

    late.resolve(A)
    await h.tick()
    const socket = h.socket()
    socket.open()

    expect(h.sockets).toHaveLength(1)
    expect(h.getAccessToken).toHaveBeenCalledTimes(1)
    expect(h.getVisitorId).toHaveBeenCalledTimes(1)
    expect(socket.commands('CONNECT')).toHaveLength(1)
    expect(socket.commands('CONNECT')[0]?.headers['X-Yris-Visitor-Id']).toBe(A)
  })
})
