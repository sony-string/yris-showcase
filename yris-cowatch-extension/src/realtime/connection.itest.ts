import { execFileSync, spawn } from 'node:child_process'
import { openSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import type { apiFetch as apiFetchFn } from '@/lib/api-fetch'
import { roomSnapshotSchema } from '@/schemas/room-snapshot'
import {
  resetOpenRoomsStore,
  useOpenRoomsStore,
} from '@/stores/open-rooms-store'
import { createRealtimeConnection } from '@/realtime/connection'
import { newRequestId } from '@/realtime/request-id'
import type {
  RealtimeConnection,
  RoomGoneEvent,
  RoomSnapshotEvent,
} from '@/realtime/types'
import { createFakeAccount } from '@/test/realtime-harness'

/**
 * SPEC-FDH-234-ext-connection §4 층 I — cowatch-api `stub` 프로필(계약 9-1)에 진짜 WebSocket으로 붙는다
 * (케이스 78~80). `npm run test:integration`. 고정 데이터는 계약 8-1·`StubFixtures`.
 *
 * 서버를 내렸다 올리는 케이스(79·80의 재배포)는 `COWATCH_API_DIR`이 있을 때만 돈다 — 그 체크아웃에서
 * `./gradlew bootTestRun`을 다시 띄운다(macOS `lsof`로 듣는 프로세스를 찾는다).
 */

const BASE = process.env.COWATCH_STUB_URL ?? 'http://localhost:18082'
const API_DIR = process.env.COWATCH_API_DIR
const PORT = new URL(BASE).port || '80'
const DOCKER_BIN = '/Applications/Docker.app/Contents/Resources/bin'

const USERS = {
  U1: '00000000-0000-7000-8000-000000000001',
  U2: '00000000-0000-7000-8000-000000000002',
} as const
type User = keyof typeof USERS
const R1 = 'r_00000000000070008000000000000101'
const R2 = 'r_00000000000070008000000000000102'

const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms))

async function waitFor(
  check: () => boolean | Promise<boolean>,
  timeoutMs: number,
  label: string,
): Promise<void> {
  const deadline = Date.now() + timeoutMs
  while (Date.now() < deadline) {
    try {
      if (await check()) return
    } catch {
      // 서버가 아직 안 떴으면 다시 본다.
    }
    await sleep(100)
  }
  throw new Error(`${timeoutMs}ms 안에 ${label}이(가) 되지 않았습니다`)
}

function post(path: string, body?: unknown): Promise<Response> {
  return fetch(`${BASE}${path}`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: body === undefined ? undefined : JSON.stringify(body),
  })
}

const tokens = new Map<User, string>()

async function tokenOf(user: User, rejected?: string): Promise<string> {
  const cached = tokens.get(user)
  if (cached && cached !== rejected) return cached
  const response = await post('/stub/tokens', { user })
  const { accessToken } = (await response.json()) as { accessToken: string }
  tokens.set(user, accessToken)
  return accessToken
}

async function serverUp(): Promise<boolean> {
  const response = await post('/stub/tokens', { user: 'U1' })
  return response.ok
}

function listenerPid(): number | null {
  try {
    const out = execFileSync('lsof', ['-ti', `tcp:${PORT}`, '-sTCP:LISTEN'])
    const pid = Number(out.toString().trim().split('\n')[0])
    return Number.isFinite(pid) && pid > 0 ? pid : null
  } catch {
    return null
  }
}

async function stopServer(signal: 'SIGTERM' | 'SIGKILL'): Promise<void> {
  const pid = listenerPid()
  if (pid === null) throw new Error(`${PORT}에서 듣는 서버가 없습니다`)
  process.kill(pid, signal)
  await waitFor(() => listenerPid() === null, 90_000, '서버 내려감')
}

async function startServer(): Promise<void> {
  if (!API_DIR) throw new Error('COWATCH_API_DIR이 없습니다')
  const log = openSync(join(tmpdir(), `cowatch-stub-${PORT}.log`), 'a')
  spawn(
    './gradlew',
    [
      'bootTestRun',
      '--console=plain',
      `--args=--spring.profiles.active=stub --server.port=${PORT}`,
    ],
    {
      cwd: API_DIR,
      detached: true,
      stdio: ['ignore', log, log],
      env: { ...process.env, PATH: `${DOCKER_BIN}:${process.env.PATH ?? ''}` },
    },
  ).unref()
  await waitFor(serverUp, 180_000, '서버 기동')
}

interface SocketRecord {
  createdAt: number
  closeCode: number | null
  closedAt: number | null
  received: string[]
}

interface Live {
  connection: RealtimeConnection
  sockets: SocketRecord[]
  snapshots: Map<string, RoomSnapshotEvent[]>
  gone: Map<string, RoomGoneEvent[]>
  roomMessages: Map<string, unknown[]>
}

let live: Live | null = null

function startLive(user: User): Live {
  const account = createFakeAccount()
  account.set({ state: 'signed-in', uid: USERS[user] })
  const sockets: SocketRecord[] = []
  const apiFetch: typeof apiFetchFn = async (_target, path, init = {}) => {
    const headers: Record<string, string> = {
      Authorization: `Bearer ${await tokenOf(user)}`,
    }
    const contentType = init.headers?.['Content-Type']
    if (contentType) headers['Content-Type'] = contentType
    return fetch(`${BASE}${path}`, { ...init, headers })
  }
  const connection = createRealtimeConnection({
    cowatchBaseUrl: BASE,
    clientVersion: '0.1.0',
    getAccessToken: (options) => tokenOf(user, options?.rejected),
    getVisitorId: async () => null,
    subscribeAccount: account.subscribeAccount,
    onAccountChange: account.onAccountChange,
    apiFetch,
    openRooms: useOpenRoomsStore,
    webSocketFactory: (url) => {
      const socket = new WebSocket(url, ['v12.stomp'])
      const record: SocketRecord = {
        createdAt: performance.now(),
        closeCode: null,
        closedAt: null,
        received: [],
      }
      socket.addEventListener('message', (event) => {
        record.received.push(
          typeof event.data === 'string'
            ? event.data
            : new TextDecoder().decode(event.data as ArrayBuffer),
        )
      })
      socket.addEventListener('close', (event) => {
        record.closeCode = event.code
        record.closedAt = performance.now()
      })
      sockets.push(record)
      return socket
    },
  })
  return {
    connection,
    sockets,
    snapshots: new Map(),
    gone: new Map(),
    roomMessages: new Map(),
  }
}

/** 각 방을 GET으로 받아 연 방 목록에 넣는다(ext-handoff가 할 일). 방 이벤트도 모은다. */
async function openRooms(target: Live, user: User, roomIds: string[]) {
  const rows = []
  for (const roomId of roomIds) {
    const response = await fetch(`${BASE}/v1/rooms/${roomId}`, {
      headers: { Authorization: `Bearer ${await tokenOf(user)}` },
    })
    expect(response.status).toBe(200)
    const snapshot = roomSnapshotSchema.parse(await response.json())
    rows.push({
      roomId,
      snapshot,
      viewerCount: snapshot.viewerCount,
      closed: null,
    })
    target.snapshots.set(roomId, [])
    target.gone.set(roomId, [])
    target.roomMessages.set(roomId, [])
    target.connection.onRoomSnapshot(roomId, (e) =>
      target.snapshots.get(roomId)?.push(e),
    )
    target.connection.onRoomGone(roomId, (e) =>
      target.gone.get(roomId)?.push(e),
    )
    target.connection.onMessage(roomId, 'room', (body) =>
      target.roomMessages.get(roomId)?.push(body),
    )
  }
  useOpenRoomsStore.setState({ rooms: rows })
}

function receiptsOf(record: SocketRecord | undefined): number {
  return (
    record?.received.filter((frame) => frame.startsWith('RECEIPT')).length ?? 0
  )
}

async function ready(target: Live, ...roomIds: string[]) {
  await waitFor(
    () =>
      roomIds.every(
        (id) => target.connection.getRoomConnection(id) === 'ready',
      ),
    15_000,
    `${roomIds.join('·')} ready`,
  )
}

beforeEach(async () => {
  await waitFor(serverUp, 30_000, 'stub 서버')
  // 고정 방은 빈 방 60초 규칙으로 끝날 수 있다 — 처음 상태로 되돌린다(계약 9-1).
  await post('/stub/reset')
})

afterEach(() => {
  live?.connection.dispose()
  live = null
  resetOpenRoomsStore()
})

describe('createRealtimeConnection', () => {
  it('stub 서버에 CONNECT·개인 큐·R1 셋 RECEIPT로 준비되고 채팅 SEND 에코를 받는다 — #78', async () => {
    const current = (live = startLive('U1'))
    await openRooms(current, 'U1', [R1])

    await ready(current, R1)

    expect(current.connection.getStatus()).toMatchObject({
      status: 'connected',
      userId: USERS.U1,
    })
    expect(receiptsOf(current.sockets[0])).toBe(3)
    expect(current.snapshots.get(R1)?.map((e) => e.reason)).toEqual(['watch'])
    const chat: unknown[] = []
    current.connection.onMessage(R1, 'chat', (body) => chat.push(body))
    const requestId = newRequestId()
    expect(
      current.connection.send(R1, 'chat', { text: '통합 시험' }, requestId),
    ).toBe('sent')
    await waitFor(
      () =>
        chat.some(
          (batch) =>
            Array.isArray(batch) &&
            batch.some(
              (item: { c?: string; b?: string }) =>
                item.c === requestId && item.b === '통합 시험',
            ),
        ),
      10_000,
      '채팅 에코',
    )
  })

  it('한 연결 두 방에서 R1 강퇴는 you-were-kicked로 R1만 닫고 연결과 R2는 그대로다 — #80', async () => {
    const current = (live = startLive('U2'))
    await openRooms(current, 'U2', [R1, R2])
    await ready(current, R1, R2)

    const kicked = await post(`/stub/rooms/${R1}/kick`, { userId: USERS.U2 })
    expect(kicked.status).toBe(200)

    // 같은 강퇴의 두 알림(방 토픽 room.member-kicked·개인 큐 you-were-kicked)은 도착 순서가
    // 정해져 있지 않다. 어느 쪽이 먼저 R1을 닫아도 you-were-kicked가 올 때까지 기다린다(SPEC 케이스 53·54).
    const kickNoticeCount = () =>
      current.roomMessages
        .get(R1)
        ?.filter((m) => (m as { type?: string }).type === 'you-were-kicked')
        .length ?? 0
    await waitFor(
      () => (current.gone.get(R1)?.length ?? 0) > 0 && kickNoticeCount() > 0,
      10_000,
      'R1 강퇴',
    )
    await sleep(1000)
    expect(current.gone.get(R1)).toEqual([
      { reason: 'kicked', source: 'event' },
    ])
    expect(kickNoticeCount()).toBe(1)
    expect(current.connection.getStatus().status).toBe('connected')
    expect(current.connection.getRoomConnection(R2)).toBe('ready')
    expect(current.sockets).toHaveLength(1)
  })

  it('한 연결 두 방에서 R1 종료는 room.ended로 R1만 닫고 연결과 R2는 그대로다 — #80', async () => {
    const current = (live = startLive('U2'))
    await openRooms(current, 'U2', [R1, R2])
    await ready(current, R1, R2)

    const ended = await post(`/stub/rooms/${R1}/end`, {
      reason: 'EMPTY_TIMEOUT',
    })
    expect(ended.status).toBe(200)

    await waitFor(
      () => (current.gone.get(R1)?.length ?? 0) > 0,
      10_000,
      'R1 종료',
    )
    expect(current.gone.get(R1)).toEqual([{ reason: 'ended', source: 'event' }])
    expect(
      current.roomMessages
        .get(R1)
        ?.filter((m) => (m as { type?: string }).type === 'room.ended'),
    ).toHaveLength(1)
    await sleep(1000)
    expect(current.connection.getStatus().status).toBe('connected')
    expect(current.connection.getRoomConnection(R2)).toBe('ready')
    expect(current.sockets).toHaveLength(1)
  })

  it.runIf(API_DIR)(
    '서버 재배포의 1012를 받으면 0~2초 안에 다시 붙고 서버가 돌아오면 두 방이 다시 준비된다 — #80',
    async () => {
      const current = (live = startLive('U2'))
      await openRooms(current, 'U2', [R1, R2])
      await ready(current, R1, R2)

      await stopServer('SIGTERM')

      const first = current.sockets[0]
      expect(first?.closeCode).toBe(1012)
      await waitFor(() => current.sockets.length >= 2, 5_000, '다음 시도')
      const second = current.sockets[1]
      const delay = (second?.createdAt ?? 0) - (first?.closedAt ?? 0)
      expect(delay).toBeGreaterThanOrEqual(0)
      expect(delay).toBeLessThan(2_000 + 300)

      await startServer()
      await ready(current, R1, R2)
      expect(current.connection.getStatus().status).toBe('connected')
    },
  )

  it.runIf(API_DIR)(
    '서버가 죽으면 1006 뒤 3~5초 간격으로 다시 시도하고 다시 뜨면 재구독과 resubscribed GET을 한다 — #79',
    async () => {
      const current = (live = startLive('U1'))
      await openRooms(current, 'U1', [R1])
      await ready(current, R1)

      await stopServer('SIGKILL')
      await waitFor(
        () => current.sockets[0]?.closeCode !== null,
        10_000,
        '소켓 닫힘',
      )
      expect(current.sockets[0]?.closeCode).toBe(1006)
      expect(current.connection.getStatus().status).toBe('reconnecting')
      await waitFor(() => current.sockets.length >= 4, 20_000, '시도 셋')
      const attempts = current.sockets.map((s) => s.createdAt)
      const firstGap = (attempts[1] ?? 0) - (current.sockets[0]?.closedAt ?? 0)
      const gaps = [
        firstGap,
        ...attempts.slice(2).map((at, i) => at - (attempts[i + 1] ?? 0)),
      ]
      for (const gap of gaps) {
        expect(gap).toBeGreaterThanOrEqual(3_000)
        // 거절된 연결이 닫히기까지의 시간만큼 늦을 수 있다.
        expect(gap).toBeLessThan(5_000 + 500)
      }

      await startServer()
      await ready(current, R1)
      await waitFor(
        () =>
          current.snapshots
            .get(R1)
            ?.some((e) => e.reason === 'resubscribed' && e.snapshot) ?? false,
        15_000,
        'resubscribed 스냅샷',
      )
      expect(current.snapshots.get(R1)?.map((e) => e.reason)).toEqual([
        'watch',
        'resubscribed',
      ])
    },
  )
})
