import { env } from '@/lib/env'
import type { RoomRealtime } from '@/lib/room/ports'
import type {
  Domain,
  Off,
  RoomConnection,
  RoomGoneEvent,
  RoomSnapshotEvent,
} from '@/realtime/types'
import type { RoomSnapshot } from '@/schemas/room-snapshot'

/**
 * 통합 시험용 최소 STOMP 클라이언트(SPEC-FDH-234-ext-room §4 `I` 케이스) — 패널 밖 사람(방장·다른 참여자)이
 * cowatch-api `stub` 프로필에 붙어 받은 방 알림을 모은다. 패널 연결은 `getPanelRealtime()`이다. `*.itest.ts`(node)만 쓴다.
 *
 * 계약 1-4·1-5(PR #176판)의 CONNECT·개인 큐·방 목적지 구독과 4-4 봉투만 다룬다. 재접속·오류 나눠
 * 주기·eventId 거르기는 하지 않는다.
 */

/** 통합 시험이 `@/lib/env`를 stub 주소로 바꿔 둔다 — `apiFetch`와 같은 주소다. */
const stubBaseUrl = () => env.cowatchApiBaseUrl

type Listeners<T> = Map<string, Set<T>>

function add<T>(map: Listeners<T>, roomId: string, cb: T): Off {
  const set = map.get(roomId) ?? new Set<T>()
  set.add(cb)
  map.set(roomId, set)
  return () => {
    map.get(roomId)?.delete(cb)
  }
}

function each<T>(map: Listeners<T>, roomId: string, call: (cb: T) => void) {
  for (const cb of [...(map.get(roomId) ?? [])]) call(cb)
}

interface Frame {
  command: string
  headers: Record<string, string>
  body: string
}

function parseFrame(raw: string): Frame | null {
  const text = raw.replace(/^\n+/, '')
  if (text === '') return null
  const split = text.indexOf('\n\n')
  const head = split < 0 ? text : text.slice(0, split)
  const body = split < 0 ? '' : text.slice(split + 2)
  const [command = '', ...lines] = head.split('\n')
  const headers: Record<string, string> = {}
  for (const line of lines) {
    const colon = line.indexOf(':')
    if (colon > 0) headers[line.slice(0, colon)] = line.slice(colon + 1)
  }
  return { command, headers, body }
}

function frame(command: string, headers: Record<string, string>, body = '') {
  const lines = Object.entries(headers).map(([key, value]) => `${key}:${value}`)
  return `${command}\n${lines.join('\n')}\n\n${body}\0`
}

/** `POST /stub/tokens` — 고정 사용자 U1~U4의 AT. */
export async function stubToken(user: 'U1' | 'U2' | 'U3' | 'U4') {
  const response = await fetch(`${stubBaseUrl()}/stub/tokens`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ user }),
  })
  if (!response.ok) throw new Error(`stub 토큰 발급 실패 ${response.status}`)
  const { accessToken } = (await response.json()) as { accessToken: string }
  return accessToken
}

/** stub 서버에 Bearer로 JSON 요청을 보낸다. */
export async function stubRequest(
  token: string | null,
  method: string,
  path: string,
  body?: unknown,
): Promise<Response> {
  return fetch(`${stubBaseUrl()}${path}`, {
    method,
    headers: {
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
      ...(body === undefined ? {} : { 'Content-Type': 'application/json' }),
    },
    ...(body === undefined ? {} : { body: JSON.stringify(body) }),
  })
}

/** 한 사용자의 STOMP 연결 하나. */
export class StompStubClient implements RoomRealtime {
  /** CONNECTED `user-name` — 이 연결의 사용자 ID. */
  userId: string | null = null
  readonly requestSnapshotCalls: string[] = []
  /** 받은 방 알림 봉투(시험 확인용). */
  readonly received: { roomId: string; body: Record<string, unknown> }[] = []

  private socket: WebSocket | null = null
  private heartbeat: ReturnType<typeof setInterval> | null = null
  private receiptSeq = 0
  private readonly receipts = new Map<string, () => void>()
  private readonly messageListeners: Listeners<(body: unknown) => void> =
    new Map()
  private readonly snapshotListeners: Listeners<
    (e: RoomSnapshotEvent) => void
  > = new Map()
  private readonly goneListeners: Listeners<(e: RoomGoneEvent) => void> =
    new Map()
  private readonly connectionListeners: Listeners<
    (c: RoomConnection | null) => void
  > = new Map()
  private readonly connections = new Map<string, RoomConnection>()
  private readonly gone = new Set<string>()

  constructor(private readonly token: string) {}

  async connect(): Promise<void> {
    const url = `${stubBaseUrl().replace(/^http/, 'ws')}/ws`
    // Node(undici) WebSocket — 통합 설정이 node 환경이라 jsdom Event와 섞이지 않는다.
    const socket = new WebSocket(url, ['v12.stomp'])
    this.socket = socket
    await new Promise<void>((resolve, reject) => {
      socket.onerror = () => reject(new Error('stub /ws 연결 실패'))
      socket.onopen = () => {
        socket.send(
          frame('CONNECT', {
            'accept-version': '1.2',
            Authorization: `Bearer ${this.token}`,
            'heart-beat': '10000,10000',
            'x-client': 'extension/integration-test',
          }),
        )
      }
      socket.onmessage = (event) => {
        for (const raw of String(event.data).split('\0')) {
          const parsed = parseFrame(raw)
          if (!parsed) continue
          if (parsed.command === 'CONNECTED') {
            this.userId = parsed.headers['user-name'] ?? null
            resolve()
          } else if (parsed.command === 'ERROR') {
            reject(new Error(`STOMP ERROR ${parsed.headers.message ?? ''}`))
          } else {
            this.handleFrame(parsed)
          }
        }
      }
    })
    this.heartbeat = setInterval(() => socket.send('\n'), 5_000)
    for (const destination of ['/user/queue/errors', '/user/queue/room']) {
      socket.send(frame('SUBSCRIBE', { id: destination, destination }))
    }
  }

  /** 스냅샷 `subscribe`의 방 목적지를 모두 구독하고 RECEIPT를 기다린다. */
  async subscribeRoom(roomId: string, destinations: readonly string[]) {
    this.setConnection(roomId, 'subscribing')
    await Promise.all(
      destinations.map(
        (destination) =>
          new Promise<void>((resolve) => {
            const receipt = `r-${++this.receiptSeq}`
            this.receipts.set(receipt, resolve)
            this.socket?.send(
              frame('SUBSCRIBE', { id: destination, destination, receipt }),
            )
          }),
      ),
    )
    this.setConnection(roomId, 'ready')
  }

  close(): void {
    if (this.heartbeat) clearInterval(this.heartbeat)
    this.socket?.close()
    this.socket = null
  }

  private setConnection(roomId: string, connection: RoomConnection) {
    this.connections.set(roomId, connection)
    each(this.connectionListeners, roomId, (cb) => cb(connection))
  }

  private emitGone(roomId: string, event: RoomGoneEvent) {
    if (this.gone.has(roomId)) return
    this.gone.add(roomId)
    this.setConnection(roomId, 'closed')
    each(this.goneListeners, roomId, (cb) => cb(event))
  }

  private handleFrame({ command, headers, body }: Frame) {
    if (command === 'RECEIPT') {
      const id = headers['receipt-id'] ?? ''
      this.receipts.get(id)?.()
      this.receipts.delete(id)
      return
    }
    if (command !== 'MESSAGE') return
    const destination = headers.destination ?? ''
    if (destination === '/user/queue/errors') return
    let parsed: Record<string, unknown>
    try {
      parsed = JSON.parse(body) as Record<string, unknown>
    } catch {
      return
    }
    const fromTopic = /^\/topic\/rooms\/([^/]+)\/room$/.exec(destination)
    const roomId = fromTopic?.[1] ?? String(parsed.roomId ?? '')
    if (!fromTopic && destination !== '/user/queue/room') return
    this.received.push({ roomId, body: parsed })
    each(this.messageListeners, roomId, (cb) => cb(parsed))

    const payload = (parsed.payload ?? {}) as Record<string, unknown>
    if (parsed.type === 'you-were-kicked') {
      this.emitGone(roomId, { reason: 'kicked', source: 'event' })
    } else if (
      parsed.type === 'room.member-kicked' &&
      payload.userId === this.userId
    ) {
      this.emitGone(roomId, { reason: 'kicked', source: 'event' })
    } else if (parsed.type === 'room.ended') {
      this.emitGone(roomId, { reason: 'ended', source: 'event' })
    }
  }

  // ── RoomRealtime ──

  onMessage(roomId: string, domain: Domain, cb: (body: unknown) => void): Off {
    if (domain !== 'room') return () => {}
    return add(this.messageListeners, roomId, cb)
  }

  onRoomSnapshot(roomId: string, cb: (e: RoomSnapshotEvent) => void): Off {
    return add(this.snapshotListeners, roomId, cb)
  }

  onRoomGone(roomId: string, cb: (e: RoomGoneEvent) => void): Off {
    return add(this.goneListeners, roomId, cb)
  }

  getRoomConnection(roomId: string): RoomConnection | null {
    return this.connections.get(roomId) ?? null
  }

  subscribeRoomConnection(
    roomId: string,
    cb: (c: RoomConnection | null) => void,
  ): Off {
    return add(this.connectionListeners, roomId, cb)
  }

  /** ext-connection §2 「방 정보 다시 받기」의 최소판 — GET 한 번, 끝난 방이면 닫힘. */
  requestSnapshot(roomId: string): void {
    this.requestSnapshotCalls.push(roomId)
    void stubRequest(this.token, 'GET', `/v1/rooms/${roomId}`).then(
      async (response) => {
        const snapshot = response.ok
          ? ((await response.json()) as RoomSnapshot)
          : null
        if (response.status === 404 || snapshot?.status === 'ENDED') {
          this.emitGone(roomId, { reason: 'ended', source: 'refetch' })
          return
        }
        const event: RoomSnapshotEvent = {
          reason: 'requested',
          snapshot,
          sync: (snapshot as { sync?: unknown } | null)?.sync ?? null,
          receivedAtMs: performance.now(),
        }
        each(this.snapshotListeners, roomId, (cb) => cb(event))
      },
    )
  }
}
