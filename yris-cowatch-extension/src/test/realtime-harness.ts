import { vi, type Mock } from 'vitest'
import type { apiFetch as apiFetchFn } from '@/lib/api-fetch'
import type {
  onAccountChange as onAccountChangeFn,
  subscribeAccount as subscribeAccountFn,
} from '@/lib/account'
import type { Account } from '@/schemas/account'
import type { RoomSnapshot } from '@/schemas/room-snapshot'
import { useOpenRoomsStore, type OpenRoom } from '@/stores/open-rooms-store'
import { createRealtimeConnection } from '@/realtime/connection'
import type { RealtimeConnection } from '@/realtime/types'

/**
 * 실시간 연결 단위 시험 틀(SPEC-FDH-234-ext-connection §4 층 U · §6 스텁).
 *
 * 가짜 소켓 + 가짜 시계(`vi.useFakeTimers`, 시각 0에서 시작) + `random` 주입 + 가짜 계정 신호·토큰 +
 * 골격의 연 방 목록 저장소(모듈 싱글턴, `setup.ts`가 테스트마다 되돌림). 서버 쪽은 STOMP 프레임을
 * 손으로 보낸다.
 */

export interface StompFrame {
  command: string
  headers: Record<string, string>
  body: string
}

const OPEN = 1
const CLOSING = 2
const CLOSED = 3

/** 클라이언트가 보낸 프레임 하나를 읽는다(STOMP 1.2 헤더 이스케이프를 푼다). */
export function parseStompFrame(raw: string): StompFrame {
  const end = raw.indexOf('\n\n')
  const head = raw.slice(0, end).split('\n')
  const command = head[0] ?? ''
  const headers: Record<string, string> = {}
  for (const line of head.slice(1)) {
    const colon = line.indexOf(':')
    const key = line.slice(0, colon)
    if (key in headers) continue
    headers[key] = line
      .slice(colon + 1)
      .replace(/\\c/g, ':')
      .replace(/\\n/g, '\n')
      .replace(/\\r/g, '\r')
      .replace(/\\\\/g, '\\')
  }
  const body = raw.slice(end + 2).replace(/\0$/, '')
  return { command, headers, body }
}

export function stompFrame(
  command: string,
  headers: Record<string, string>,
  body = '',
): string {
  const lines = [
    command,
    ...Object.entries(headers).map(([k, v]) => `${k}:${v}`),
  ]
  return `${lines.join('\n')}\n\n${body}\0`
}

/** 브라우저 WebSocket 대역. 서버 쪽 동작(`open`·`receive`·`serverClose`)을 시험이 부른다. */
export class FakeWebSocket {
  readyState = 0
  binaryType = 'blob'
  onopen: ((event: unknown) => void) | null = null
  onmessage: ((event: { data: string }) => void) | null = null
  onclose:
    | ((event: { code: number; reason: string; wasClean: boolean }) => void)
    | null = null
  onerror: ((event: unknown) => void) | null = null
  readonly sent: string[] = []
  closedByClient = false
  private readonly acked = new Set<string>()
  private messageSeq = 0

  constructor(
    readonly url: string,
    readonly protocols?: string | string[],
  ) {}

  send(data: unknown): void {
    if (this.readyState === 0) throw new Error('아직 열리지 않은 소켓')
    if (this.readyState !== OPEN) return
    this.sent.push(String(data))
  }

  /** 브라우저처럼 닫힘 이벤트는 비동기로 온다(코드 1005). */
  close(): void {
    if (this.readyState >= CLOSING) return
    this.closedByClient = true
    this.readyState = CLOSING
    queueMicrotask(() => this.emitClose(1005, ''))
  }

  get isClosed(): boolean {
    return this.readyState >= CLOSING
  }

  // ── 서버 쪽 ──

  open(): void {
    this.readyState = OPEN
    this.onopen?.({})
  }

  receive(data: string): void {
    if (this.readyState !== OPEN) return
    this.onmessage?.({ data })
  }

  serverClose(code: number, reason = ''): void {
    this.emitClose(code, reason)
  }

  private emitClose(code: number, reason: string): void {
    if (this.readyState === CLOSED) return
    this.readyState = CLOSED
    this.onclose?.({ code, reason, wasClean: code === 1000 })
  }

  // ── 본 것 ──

  /** LF 하트비트를 뺀 클라이언트 프레임. */
  get frames(): StompFrame[] {
    return this.sent.filter((d) => d !== '\n').map(parseStompFrame)
  }

  get lfCount(): number {
    return this.sent.filter((d) => d === '\n').length
  }

  commands(command: string): StompFrame[] {
    return this.frames.filter((f) => f.command === command)
  }

  // ── STOMP 서버 응답 ──

  connected(userName = 'U1', heartBeat = '0,0'): void {
    this.receive(
      stompFrame('CONNECTED', {
        version: '1.2',
        'heart-beat': heartBeat,
        'user-name': userName,
      }),
    )
  }

  receipt(receiptId: string): void {
    this.acked.add(receiptId)
    this.receive(stompFrame('RECEIPT', { 'receipt-id': receiptId }))
  }

  /**
   * 그 방 목적지마다 마지막 SUBSCRIBE에 아직 답하지 않았으면 RECEIPT를 보낸다(거절된 옛 SUBSCRIBE는
   * 서버에 없다). `only`로 목적지 이름을 고른다.
   */
  ackRoom(roomId: string, only?: string[]): number {
    const latest = new Map<string, string | undefined>()
    for (const frame of this.commands('SUBSCRIBE')) {
      const destination = frame.headers.destination ?? ''
      if (destination.startsWith(`/topic/rooms/${roomId}/`))
        latest.set(destination, frame.headers.receipt)
    }
    let count = 0
    for (const [destination, receipt] of latest) {
      if (!receipt || this.acked.has(receipt)) continue
      const name = destination.split('/').pop() ?? ''
      if (only && !only.includes(name)) continue
      this.receipt(receipt)
      count += 1
    }
    return count
  }

  message(destination: string, body: unknown, subscription = destination) {
    this.messageSeq += 1
    this.receive(
      stompFrame(
        'MESSAGE',
        {
          destination,
          subscription,
          'message-id': `m-${this.messageSeq}`,
          'content-type': 'application/json',
        },
        typeof body === 'string' ? body : JSON.stringify(body),
      ),
    )
  }

  /** `/user/queue/errors`로 오는 구독·전송 오류(계약 1-3 STOMP 본문). */
  problem(body: Record<string, unknown>): void {
    this.message('/user/queue/errors', {
      title: '오류',
      status: 403,
      detail: null,
      requestId: null,
      ...body,
    })
  }

  error(body: string, message = 'error'): void {
    this.receive(stompFrame('ERROR', { message }, body))
  }

  heartbeat(): void {
    this.receive('\n')
  }
}

// ── 계정 신호 대역 ──────────────────────────────────────────────────────

export interface FakeAccount {
  subscribeAccount: typeof subscribeAccountFn
  onAccountChange: typeof onAccountChangeFn
  /** 백그라운드가 계정 상태를 쓴 것처럼 — 계정이 바뀌면 골격처럼 구독자를 부른 뒤 목록을 비운다. */
  set(account: Account): void
}

export function createFakeAccount(): FakeAccount {
  let current: Account | null = null
  let lastUid: string | null = null
  const listeners = new Set<(account: Account) => void>()
  const changeListeners = new Set<Parameters<typeof onAccountChangeFn>[0]>()
  return {
    subscribeAccount: (listener) => {
      listeners.add(listener)
      if (current) listener(current)
      return () => void listeners.delete(listener)
    },
    onAccountChange: (listener) => {
      changeListeners.add(listener)
      return () => void changeListeners.delete(listener)
    },
    set: (account) => {
      current = account
      // 계정 신호(lib/account.ts)처럼 회원·비회원 uid가 바뀌면 계정 바뀜이다.
      if (account.uid !== null) {
        const prev = lastUid
        lastUid = account.uid
        if (prev !== null && prev !== account.uid) {
          // 짝을 둘지는 연결이 읽지 않는다 — 방 고르기·방 상태 시험은 진짜 계정 신호를 쓴다.
          for (const listener of [...changeListeners])
            listener({ uid: account.uid }, { uid: prev }, { keepsPair: false })
          useOpenRoomsStore.getState().clear()
        }
      }
      for (const listener of [...listeners]) listener(account)
    },
  }
}

export const signedIn = (uid = 'U1'): Account => ({ state: 'signed-in', uid })
export const guest = (uid = 'G1'): Account => ({ state: 'guest', uid })
export const SIGNED_OUT: Account = { state: 'signed-out', uid: null }
export const RECONSENT: Account = { state: 'reconsent-required', uid: null }
export const UNREACHABLE: Account = { state: 'unreachable', uid: null }

// ── 방 ────────────────────────────────────────────────────────────────

export const destinationsOf = (roomId: string): string[] => [
  `/topic/rooms/${roomId}/room`,
  `/topic/rooms/${roomId}/sync`,
  `/topic/rooms/${roomId}/chat`,
]

/** 계약 4-1 모양의 스냅샷 — 기본 방장 U1·인원 4·`subscribe` 셋(room·sync·chat). */
export function snapshotOf(
  roomId: string,
  extra: Record<string, unknown> = {},
): RoomSnapshot {
  return {
    roomId,
    title: `방 ${roomId}`,
    status: 'LIVE',
    host: { userId: 'U1', nickname: '민우', nicknameCode: '001233' },
    hostVersion: 1,
    viewerCount: 4,
    scheduledStartsAt: null,
    sync: { playing: false, positionMs: 0, syncVersion: 1 },
    subscribe: destinationsOf(roomId),
    ...extra,
  }
}

export function openRoom(
  roomId: string,
  overrides: Partial<OpenRoom> = {},
): OpenRoom {
  const snapshot =
    overrides.snapshot === undefined ? snapshotOf(roomId) : overrides.snapshot
  return {
    roomId,
    snapshot,
    viewerCount: snapshot?.viewerCount ?? null,
    closed: null,
    ...overrides,
  }
}

export function setRooms(rooms: OpenRoom[]): void {
  useOpenRoomsStore.setState({ rooms })
}

export function jsonResponse(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  })
}

export function problemResponse(status: number, type: string): Response {
  return jsonResponse(status, { type, title: type, status })
}

export interface Deferred<T> {
  promise: Promise<T>
  resolve(value: T): void
  reject(error: unknown): void
}

export function deferred<T>(): Deferred<T> {
  let resolve!: (value: T) => void
  let reject!: (error: unknown) => void
  const promise = new Promise<T>((res, rej) => {
    resolve = res
    reject = rej
  })
  return { promise, resolve, reject }
}

// ── 묶음 ──────────────────────────────────────────────────────────────

type ApiFetch = typeof apiFetchFn
type ApiHandler = (
  path: string,
  init: Parameters<ApiFetch>[2],
) => Response | Promise<Response>

export interface Harness {
  connection: RealtimeConnection
  account: FakeAccount
  sockets: FakeWebSocket[]
  getAccessToken: Mock<(options?: { rejected?: string }) => Promise<string>>
  /** 방문자 번호 — 기본은 번호 없음(`null`). */
  getVisitorId: Mock<() => Promise<string | null>>
  apiFetch: Mock<ApiFetch>
  warn: Mock<(...args: unknown[]) => void>
  /** 다음 `random()` 값. */
  random: { value: number }
  /** `GET /v1/rooms/{id}`·`POST …/join` 응답을 바꾼다. 기본은 200 스냅샷. */
  onApi(handler: ApiHandler): void
  /** 마지막으로 만든 소켓. */
  socket(): FakeWebSocket
  tick(ms?: number): Promise<void>
  /** 마지막 소켓을 열고 CONNECTED를 보낸다. */
  connect(userName?: string, heartBeat?: string): Promise<FakeWebSocket>
  /** `GET /v1/rooms/{roomId}` 호출 수. */
  gets(roomId: string): number
  joins(roomId: string): number
  dispose(): void
}

export function createHarness(
  options: {
    account?: Account | null
    random?: number
    cowatchBaseUrl?: string
    /** `webSocketFactory`를 넘기지 않고 전역 `WebSocket`을 가짜로 바꾼다(기본 팩토리 시험). */
    globalWebSocket?: boolean
  } = {},
): Harness {
  vi.useFakeTimers({ now: 0 })
  const sockets: FakeWebSocket[] = []
  if (options.globalWebSocket) {
    vi.stubGlobal(
      'WebSocket',
      class extends FakeWebSocket {
        constructor(url: string, protocols?: string | string[]) {
          super(url, protocols)
          sockets.push(this)
        }
      },
    )
  }
  const account = createFakeAccount()
  const random = { value: options.random ?? 0 }
  let tokenSeq = 0
  const getAccessToken = vi.fn<
    (options?: { rejected?: string }) => Promise<string>
  >(async () => {
    tokenSeq += 1
    return `AT${tokenSeq}`
  })
  const getVisitorId = vi.fn<() => Promise<string | null>>(async () => null)
  let handler: ApiHandler = (path) => {
    const roomId = /^\/v1\/rooms\/([^/]+)/.exec(path)?.[1] ?? ''
    return jsonResponse(200, snapshotOf(decodeURIComponent(roomId)))
  }
  const apiFetch = vi.fn<ApiFetch>(async (_target, path, init) =>
    handler(path, init),
  )
  const warn = vi
    .spyOn(console, 'warn')
    .mockImplementation(() => {}) as unknown as Mock<
    (...args: unknown[]) => void
  >

  if (options.account !== null) account.set(options.account ?? signedIn())

  const connection = createRealtimeConnection({
    cowatchBaseUrl: options.cowatchBaseUrl ?? 'http://localhost:8082',
    clientVersion: '0.1.0',
    getAccessToken,
    getVisitorId,
    subscribeAccount: account.subscribeAccount,
    onAccountChange: account.onAccountChange,
    apiFetch,
    openRooms: useOpenRoomsStore,
    ...(options.globalWebSocket
      ? {}
      : {
          webSocketFactory: (url: string) => {
            const fake = new FakeWebSocket(url, ['v12.stomp'])
            sockets.push(fake)
            return fake as unknown as WebSocket
          },
        }),
    random: () => random.value,
    clock: () => Date.now(),
  })

  const tick = (ms = 0) => vi.advanceTimersByTimeAsync(ms).then(() => {})

  const callsTo = (pattern: RegExp) =>
    apiFetch.mock.calls.filter(([, path]) => pattern.test(path)).length

  return {
    connection,
    account,
    sockets,
    getAccessToken,
    getVisitorId,
    apiFetch,
    warn,
    random,
    onApi: (next) => {
      handler = next
    },
    socket: () => {
      const last = sockets.at(-1)
      if (!last) throw new Error('아직 소켓이 없습니다')
      return last
    },
    tick,
    connect: async (userName = 'U1', heartBeat = '0,0') => {
      await tick()
      const last = sockets.at(-1)
      if (!last) throw new Error('아직 소켓이 없습니다')
      last.open()
      last.connected(userName, heartBeat)
      await tick()
      return last
    },
    gets: (roomId) => callsTo(new RegExp(`^/v1/rooms/${roomId}$`)),
    joins: (roomId) => callsTo(new RegExp(`^/v1/rooms/${roomId}/join$`)),
    dispose: () => {
      connection.dispose()
      warn.mockRestore()
      vi.unstubAllGlobals()
      vi.useRealTimers()
    },
  }
}

/** 목적지 셋 순서(room·sync·chat)로 방의 SUBSCRIBE·UNSUBSCRIBE를 센다. */
export function framesFor(
  socket: FakeWebSocket,
  command: 'SUBSCRIBE' | 'UNSUBSCRIBE',
  roomId: string,
): StompFrame[] {
  return socket
    .commands(command)
    .filter((f) =>
      (command === 'SUBSCRIBE'
        ? f.headers.destination
        : f.headers.id
      )?.startsWith(`/topic/rooms/${roomId}/`),
    )
}
