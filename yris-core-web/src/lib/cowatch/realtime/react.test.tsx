import { act, render, screen } from '@testing-library/react'
import { useEffect } from 'react'
import { afterEach, describe, expect, it } from 'vitest'
import {
  RealtimeProvider,
  useConnectionStatus,
  useRoomConnection,
  useVisibleRooms,
} from '@/lib/cowatch/realtime/react'
import type { RoomConnection } from '@/lib/cowatch/realtime/types'
import {
  createHarness,
  openRoom,
  setRooms,
  type Harness,
} from '@/test/cowatch/realtime-harness'

/** SPEC-FDH-234-ext-connection §4 — 방 연결 값 흐름과 훅(케이스 76·77). */

let h: Harness

afterEach(() => h.dispose())

const FLOW: RoomConnection[] = [
  'subscribing',
  'ready',
  'reconnecting',
  'ready',
  'stopped',
  'reconnecting',
  'ready',
  'closed',
]

/** 목록 [A] → RECEIPT → 1006 → 재접속 ready → 1008 → reconnect → ready → room.ended. */
async function runFlow(step: (action: () => Promise<void>) => Promise<void>) {
  await step(async () => {
    setRooms([openRoom('A')])
  })
  await step(async () => {
    const socket = await h.connect()
    socket.ackRoom('A')
    await h.tick()
  })
  await step(async () => {
    h.socket().serverClose(1006)
  })
  await step(async () => {
    await h.tick(3000)
    const socket = await h.connect()
    socket.ackRoom('A')
    await h.tick()
  })
  await step(async () => {
    h.socket().serverClose(1008)
  })
  await step(async () => {
    h.connection.reconnect()
  })
  await step(async () => {
    const socket = await h.connect()
    socket.ackRoom('A')
    await h.tick()
  })
  await step(async () => {
    h.socket().message('/topic/rooms/A/room', {
      eventId: 'e-end',
      type: 'room.ended',
      roomId: 'A',
      at: '2026-10-01T12:00:00Z',
      payload: { reason: 'EMPTY_TIMEOUT' },
    })
    await h.tick()
  })
}

function RoomValueProbe({ log }: { log: (RoomConnection | null)[] }) {
  const value = useRoomConnection('A')
  const status = useConnectionStatus()
  const rooms = useVisibleRooms()
  useEffect(() => {
    log.push(value)
  }, [log, value])
  return (
    <output aria-label="실시간">
      {`${value ?? 'null'} ${status.status} ${rooms.map((r) => r.roomId).join(',')}`}
    </output>
  )
}

describe('createRealtimeConnection', () => {
  it('방 연결 값은 흐름대로 바뀌고 바뀔 때마다 구독자를 1번 부른다 — #76', async () => {
    h = createHarness({ random: 0 })
    const values: (RoomConnection | null)[] = []
    h.connection.subscribeRoomConnection('A', (value) => values.push(value))

    await runFlow((action) => action())

    expect(values).toEqual(FLOW)
  })
})

describe('useRoomConnection', () => {
  it('훅이 그린 값이 방 연결 값 흐름과 같다 — #77', async () => {
    h = createHarness({ random: 0 })
    const rendered: (RoomConnection | null)[] = []
    render(
      <RealtimeProvider connection={h.connection}>
        <RoomValueProbe log={rendered} />
      </RealtimeProvider>,
    )

    await runFlow((action) => act(action))

    expect(rendered).toEqual([null, ...FLOW])
    expect(screen.getByRole('status', { name: '실시간' })).toHaveTextContent(
      'closed idle',
    )
  })

  it('useConnectionStatus와 useVisibleRooms가 연결 상태와 보이는 방을 그린다 — #77', async () => {
    h = createHarness()
    render(
      <RealtimeProvider connection={h.connection}>
        <RoomValueProbe log={[]} />
      </RealtimeProvider>,
    )

    await act(async () => {
      setRooms([openRoom('A'), openRoom('B')])
      const socket = await h.connect()
      socket.ackRoom('A')
      await h.tick()
    })

    expect(screen.getByRole('status', { name: '실시간' })).toHaveTextContent(
      'ready connected A,B',
    )
  })
})
