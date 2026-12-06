import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { latestSocket } from '@/test/cowatch/fake-sockets'
import type { LiveStatus } from './tier-live'
import {
  connectStompTierRealtime,
  READY_TIMEOUT_MS,
  type TierRealtime,
} from './tier-realtime'

const BOARD = 't_0192f3a0c1d27b8e9f00a1b2c3d4e501'
const TOPIC = `/topic/tier-boards/${BOARD}`
const VISITOR = '3f2504e0-4f89-41d3-9a0c-0305e82c3301'

let transport: TierRealtime | null = null

beforeEach(() => {
  vi.useFakeTimers()
})

afterEach(() => {
  transport?.close()
  transport = null
  vi.useRealTimers()
})

/** 연결을 열고 서버 CONNECTED까지 — 구독 프레임이 나간 소켓과 받은 상태들을 돌려준다. */
async function connectToServer() {
  const statuses: LiveStatus[] = []
  transport = connectStompTierRealtime(
    { boardId: BOARD, visitorId: VISITOR, displayName: '졸린펭귄' },
    {
      onStatus: (status) => statuses.push(status),
      onEvent: vi.fn(),
      onRejected: vi.fn(),
    },
  )
  // STOMP 클라이언트는 다음 틱에 소켓을 만든다.
  await vi.advanceTimersByTimeAsync(0)
  const socket = latestSocket()
  socket.open()
  socket.connected()
  const subscribe = socket
    .commands('SUBSCRIBE')
    .find((frame) => frame.headers.destination === TOPIC)
  return { socket, statuses, receipt: subscribe?.headers.receipt }
}

describe('티어표 실시간 연결(STOMP)', () => {
  it('CONNECT에 방문자 번호와 표시 이름을 싣고, 티어표와 거절 큐를 구독한다', async () => {
    const { socket } = await connectToServer()

    expect(socket.commands('CONNECT')[0]?.headers).toMatchObject({
      'X-Yris-Visitor-Id': VISITOR,
      'x-display-name': '졸린펭귄',
    })
    expect(
      socket.commands('SUBSCRIBE').map((frame) => frame.headers.destination),
    ).toEqual(expect.arrayContaining([TOPIC, '/user/queue/errors']))
  })

  it('티어표 구독에 receipt를 달고, RECEIPT를 받은 뒤에야 연결됨으로 알린다(그때 스냅샷을 다시 받는다)', async () => {
    const { socket, statuses, receipt } = await connectToServer()
    expect(receipt).toBeTruthy()
    expect(statuses).toEqual(['connecting'])

    socket.receipt(receipt ?? '')

    expect(statuses).toEqual(['connecting', 'connected'])
    // RECEIPT 뒤 대기 시간이 지나도 다시 알리지 않는다(스냅샷을 두 번 받지 않는다).
    await vi.advanceTimersByTimeAsync(READY_TIMEOUT_MS)
    expect(statuses).toEqual(['connecting', 'connected'])
  })

  it('RECEIPT가 5초 안에 오지 않아도 연결됨으로 본다', async () => {
    const { statuses } = await connectToServer()

    await vi.advanceTimersByTimeAsync(READY_TIMEOUT_MS - 1)
    expect(statuses).toEqual(['connecting'])

    await vi.advanceTimersByTimeAsync(1)
    expect(statuses).toEqual(['connecting', 'connected'])
  })

  it('RECEIPT 전에 끊기면 그 연결의 대기는 연결됨을 알리지 않는다', async () => {
    const { socket, statuses } = await connectToServer()

    socket.serverClose(1006)
    await vi.advanceTimersByTimeAsync(READY_TIMEOUT_MS)

    expect(statuses).not.toContain('connected')
    expect(statuses).toContain('disconnected')
  })
})
