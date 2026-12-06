import {
  Client,
  TickerStrategy,
  Versions,
  type IFrame,
  type IMessage,
  type StompSubscription,
} from '@stomp/stompjs'
import {
  AccountUnavailableError,
  type onAccountChange,
  type subscribeAccount,
} from '@/lib/cowatch/account'
import type { apiFetch } from '@/lib/cowatch/api-fetch'
import type { getAccessToken } from '@/lib/cowatch/auth/get-access-token'
import { noTrackHeaders } from '@/lib/no-track'
import { VISITOR_HEADER } from '@/lib/cowatch/visitor-id'
import { hasIdentity, type AccountState } from '@/schemas/account'
import { roomSnapshotSchema, type RoomSnapshot } from '@/schemas/room-snapshot'
import type { OpenRoom, useOpenRoomsStore } from '@/stores/open-rooms-store'
import {
  classifyClose,
  jitterDelay,
  linearDelay,
  type StompErrorSeen,
} from '@/lib/cowatch/realtime/close-policy'
import {
  parseRoomTopic,
  roomDestinations,
  routeError,
} from '@/lib/cowatch/realtime/error-routing'
import {
  REQUEST_ID_PATTERN,
  newRequestId,
} from '@/lib/cowatch/realtime/request-id'
import type {
  Domain,
  Off,
  RealtimeConnection,
  RoomConnection,
  RoomEntry,
  RoomGoneEvent,
  RoomSnapshotEvent,
  StatusView,
} from '@/lib/cowatch/realtime/types'
import { WatchedSocket } from '@/lib/cowatch/realtime/watched-socket'

/**
 * 사이드 패널의 STOMP 연결 하나(SPEC-FDH-234-ext-connection · ARCH §3 · §5.8 · SD-22 · LD-14).
 *
 * 연 방 목록(골격 저장소)을 보고 스스로 구독·해제하고, 재접속·방 알림 전달·인원 수·보내기를
 * 싱크·채팅·방 관리에 준다. 방 상태(방장·강퇴·종료 화면)는 ext-room, 연결 상태 화면은 FDH-233
 * 싱크 바 몫이다.
 */

export interface RealtimeDeps {
  /** `env.ts` cowatch 주소. */
  cowatchBaseUrl: string
  /** 앱 버전(배포 태그) — CONNECT `x-client`에 싣는다. */
  clientVersion: string
  getAccessToken: typeof getAccessToken
  /** 방문자 번호(`lib/visitor-id.ts`) — CONNECT에 싣는다. reject하지 않는다. */
  getVisitorId: () => Promise<string | null>
  subscribeAccount: typeof subscribeAccount
  onAccountChange: typeof onAccountChange
  apiFetch: typeof apiFetch
  /** `getState().rooms`·`subscribe`·`getState().setViewerCount`만 쓴다. */
  openRooms: typeof useOpenRoomsStore
  webSocketFactory?: (url: string) => WebSocket
  random?: () => number
  /** 단조 시각(ms). 기본 `performance.now()`. */
  clock?: () => number
}

/** 방 목적지 RECEIPT를 이만큼 못 받으면 그래도 준비됨으로 본다(§2 「구독과 해제」). */
const READY_TIMEOUT_MS = 5000
/** 구독 거절(`internal-error`·`frame-rate-exceeded`) 뒤 다시 구독하는 최대 횟수(§3.5). */
const MAX_SUBSCRIBE_RETRIES = 2
/** 같은 이벤트를 한 번만 넘기려고 기억하는 `eventId` 수(§2). */
const RECENT_EVENT_IDS = 100
/** 클라이언트가 보내는 프레임 상한(계약 1-5). */
const MAX_FRAME_BYTES = 8192

const PERSONAL_ERRORS = '/user/queue/errors'
const PERSONAL_ROOM = '/user/queue/room'

type Timer = ReturnType<typeof setTimeout>

/** 방 하나의 메모리(§5). `joined` 아래는 지금 연결 안의 구독 상태다. */
interface RoomMemory {
  roomId: string
  /** 목록 줄의 스냅샷 — 객체가 바뀌면 처음 본 시각과 목적지를 새로 잡는다. */
  snapshotRef: RoomSnapshot | null
  firstSeenAt: number
  /** 마지막 스냅샷(목록·GET·재입장)의 이 방 목적지. */
  destinations: string[]
  /** `onRoomGone`을 냈다 — 줄이 빠질 때까지 다시 구독하지 않는다. */
  gone: boolean
  everReady: boolean
  watchDelivered: boolean
  /** 끊긴 사이 이벤트를 놓쳤다 — 다음 준비됨에 GET으로 다시 받는다. */
  needsRefetch: boolean
  /** 인원 수를 마지막으로 적용한 `at`(ms). */
  viewerAt: number | null

  joined: boolean
  phase: 'pending' | 'ready' | 'failed'
  subs: Map<string, StompSubscription>
  /** 목적지 → 기다리는 RECEIPT id. */
  outstanding: Map<string, string>
  /** 거절돼 다시 구독·재입장을 기다리는 목적지 — 이것이 남아 있으면 준비됨이 아니다. */
  blocked: Set<string>
  retries: Map<string, number>
  readyTimer: Timer | null
  retryTimers: Map<string, Timer>
  rejoin: { rejected: Set<string> } | null
  rejoinedSinceReady: boolean
  rejoined: { snapshot: RoomSnapshot; at: number } | null
  fetching: boolean
  fetchTimer: Timer | null
}

type RoomFetchOutcome =
  | { kind: 'ok'; snapshot: RoomSnapshot }
  | { kind: 'gone' }
  | { kind: 'retryable' }
  | { kind: 'failed' }

type JoinOutcome =
  | { kind: 'ok'; snapshot: RoomSnapshot }
  | { kind: 'kicked' }
  | { kind: 'ended' }
  | { kind: 'failed' }

const textEncoder = new TextEncoder()

/** `cowatchBaseUrl`의 `https:`→`wss:`, `http:`→`ws:`, 경로 `/ws`(§3.3). */
export function toWebSocketUrl(cowatchBaseUrl: string): string {
  const url = new URL(cowatchBaseUrl)
  url.protocol = url.protocol === 'https:' ? 'wss:' : 'ws:'
  url.pathname = '/ws'
  url.search = ''
  url.hash = ''
  return url.toString()
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

/** JSON 해석. 실패하면 `undefined`. */
function parseJson(text: string): unknown {
  try {
    return JSON.parse(text) as unknown
  } catch {
    return undefined
  }
}

async function readProblemType(response: Response): Promise<string | null> {
  try {
    const body: unknown = await response.json()
    return isRecord(body) && typeof body.type === 'string' ? body.type : null
  } catch {
    return null
  }
}

async function readSnapshot(response: Response): Promise<RoomSnapshot | null> {
  try {
    const parsed = roomSnapshotSchema.safeParse(await response.json())
    if (parsed.success) return parsed.data
    console.warn('[realtime] 방 스냅샷 형식이 계약과 다릅니다', parsed.error)
    return null
  } catch (error) {
    console.warn('[realtime] 방 스냅샷을 읽지 못했습니다', error)
    return null
  }
}

function clearTimer(timer: Timer | null | undefined): void {
  if (timer != null) clearTimeout(timer)
}

function addTo<K, V>(map: Map<K, Set<V>>, key: K, value: V): Off {
  let set = map.get(key)
  if (!set) {
    set = new Set()
    map.set(key, set)
  }
  set.add(value)
  return () => {
    const current = map.get(key)
    current?.delete(value)
    if (current?.size === 0) map.delete(key)
  }
}

function callAll<T>(listeners: Iterable<(value: T) => void>, value: T): void {
  for (const listener of [...listeners]) {
    try {
      listener(value)
    } catch (error) {
      console.error('[realtime] 구독자가 예외를 던졌습니다', error)
    }
  }
}

function sameEntries(a: RoomEntry[], b: RoomEntry[]): boolean {
  return (
    a.length === b.length &&
    a.every(
      (entry, i) =>
        entry.roomId === b[i]?.roomId && entry.visible === b[i]?.visible,
    )
  )
}

function syncOf(snapshot: RoomSnapshot | null): unknown {
  return snapshot?.sync ?? null
}

export function createRealtimeConnection(
  deps: RealtimeDeps,
): RealtimeConnection {
  const clock = deps.clock ?? (() => performance.now())
  const random = deps.random ?? Math.random
  const openWebSocket =
    deps.webSocketFactory ??
    ((url: string) => new WebSocket(url, ['v12.stomp']))
  const webSocketUrl = toWebSocketUrl(deps.cowatchBaseUrl)

  // ── 상태 ──────────────────────────────────────────────────────────────
  let disposed = false
  let accountState: AccountState | null = null
  /** 회원·비회원 uid. `unreachable`은 바꾸지 않는다. `null`이면 아무것도 구독하지 않는다. */
  let uid: string | null = null

  let view: StatusView = {
    status: 'idle',
    stopReason: null,
    since: clock(),
    userId: null,
  }
  /** 시도·연결마다 바뀐다. 옛 Client·응답·타이머는 이 값으로 걸러 버린다. */
  let epoch = 0
  let client: Client | null = null
  let socket: WatchedSocket | null = null
  let retryTimer: Timer | null = null
  /** 토큰을 받거나 소켓이 CONNECTED 전인 시도가 있다. */
  let attemptInFlight = false
  let lastToken: string | null = null
  let rejectedToken: string | null = null
  let unauthenticatedStreak = 0
  let errorSeen: StompErrorSeen | null = null

  const rooms = new Map<string, RoomMemory>()
  let entries: RoomEntry[] = []
  const recentEventIds: string[] = []
  const recentEventIdSet = new Set<string>()
  const endedRooms = new Set<string>()

  const statusListeners = new Set<(s: StatusView) => void>()
  const roomsListeners = new Set<(rooms: RoomEntry[]) => void>()
  const roomValueListeners = new Map<
    string,
    Set<(c: RoomConnection | null) => void>
  >()
  const lastValues = new Map<string, RoomConnection | null>()
  const messageHandlers = new Map<string, Set<(body: unknown) => void>>()
  const errorHandlers = new Map<
    string,
    Set<(problem: Record<string, unknown>) => void>
  >()
  const snapshotHandlers = new Map<
    string,
    Set<(e: RoomSnapshotEvent) => void>
  >()
  const goneHandlers = new Map<string, Set<(e: RoomGoneEvent) => void>>()

  // ── 목록·방 값 ─────────────────────────────────────────────────────────

  function storeRooms(): OpenRoom[] {
    return deps.openRooms.getState().rooms
  }

  function newMemory(roomId: string): RoomMemory {
    return {
      roomId,
      snapshotRef: null,
      firstSeenAt: clock(),
      destinations: [],
      gone: false,
      everReady: false,
      watchDelivered: false,
      needsRefetch: false,
      viewerAt: null,
      joined: false,
      phase: 'pending',
      subs: new Map(),
      outstanding: new Map(),
      blocked: new Set(),
      retries: new Map(),
      readyTimer: null,
      retryTimers: new Map(),
      rejoin: null,
      rejoinedSinceReady: false,
      rejoined: null,
      fetching: false,
      fetchTimer: null,
    }
  }

  /** 구독할 방 = `closed`가 `null`이고 스냅샷이 있으며 이 모듈이 닫힘으로 보지 않은 줄(§2). */
  function isSubscribable(row: OpenRoom): boolean {
    return (
      row.closed === null &&
      row.snapshot !== null &&
      !rooms.get(row.roomId)?.gone
    )
  }

  /** 이 연결이 지금 구독하는 방(오류 나눠 주기의 「구독할 방」). */
  function liveRoom(roomId: string): RoomMemory | null {
    const mem = rooms.get(roomId)
    if (!mem || !mem.joined || mem.gone) return null
    const row = storeRooms().find((r) => r.roomId === roomId)
    return row && isSubscribable(row) ? mem : null
  }

  function computeValue(roomId: string): RoomConnection | null {
    if (uid === null) return null
    const row = storeRooms().find((r) => r.roomId === roomId)
    if (!row) return null
    const mem = rooms.get(roomId)
    if (row.closed !== null || mem?.gone) return 'closed'
    if (row.snapshot === null || !mem) return 'subscribing'
    const waiting: RoomConnection = mem.everReady
      ? 'reconnecting'
      : 'subscribing'
    if (view.status === 'stopped') return 'stopped'
    if (view.status !== 'connected' || !mem.joined) return waiting
    if (mem.phase === 'ready') return 'ready'
    if (mem.phase === 'failed') return 'failed'
    return waiting
  }

  /** 방 연결 값이 바뀐 방의 구독자만 부른다(케이스 76 「바뀔 때마다 1회」). */
  function refreshValues(): void {
    const ids = new Set<string>([
      ...lastValues.keys(),
      ...roomValueListeners.keys(),
      ...storeRooms().map((row) => row.roomId),
    ])
    for (const roomId of ids) {
      const value = computeValue(roomId)
      if ((lastValues.get(roomId) ?? null) === value) continue
      if (value === null) lastValues.delete(roomId)
      else lastValues.set(roomId, value)
      callAll(roomValueListeners.get(roomId) ?? [], value)
    }
  }

  function publishEntries(next: RoomEntry[]): void {
    if (sameEntries(entries, next)) return
    entries = next
    callAll(roomsListeners, entries)
  }

  function setStatus(
    status: StatusView['status'],
    stopReason: StatusView['stopReason'] = null,
    userId: string | null = status === 'idle' ? null : view.userId,
  ): void {
    if (
      view.status === status &&
      view.stopReason === stopReason &&
      view.userId === userId
    )
      return
    view = {
      status,
      stopReason,
      since: view.status === status ? view.since : clock(),
      userId,
    }
    callAll(statusListeners, view)
  }

  // ── 목록 따라가기 ───────────────────────────────────────────────────────

  let syncing = false
  let syncAgain = false

  /** 계정·목록·방 닫힘이 바뀌면 부른다. 처리 안에서 다시 불리면 끝난 뒤 한 번 더 돈다. */
  function sync(): void {
    if (disposed) return
    if (syncing) {
      syncAgain = true
      return
    }
    syncing = true
    try {
      do {
        syncAgain = false
        syncOnce()
      } while (syncAgain)
    } finally {
      syncing = false
    }
  }

  function syncOnce(): void {
    const rows = uid === null ? [] : storeRooms()
    const present = new Set(rows.map((row) => row.roomId))
    const leaving = [...rooms.values()].filter(
      (mem) => !present.has(mem.roomId),
    )
    for (const row of rows) {
      let mem = rooms.get(row.roomId)
      if (!mem) {
        mem = newMemory(row.roomId)
        rooms.set(row.roomId, mem)
      }
      if (row.snapshot !== mem.snapshotRef) {
        mem.snapshotRef = row.snapshot
        if (row.snapshot) {
          mem.firstSeenAt = clock()
          mem.destinations = roomDestinations(
            row.roomId,
            row.snapshot.subscribe,
          )
        }
      }
    }

    // 프레임을 보내기 전에 보이는 방 신호부터(§2 「보이는 방 신호」).
    const front = rows[0]?.roomId
    const targets = rows.filter(isSubscribable)
    publishEntries(
      targets.map((row) => ({
        roomId: row.roomId,
        visible: row.roomId === front,
      })),
    )

    // 빠진 방을 먼저 풀고 새 방을 구독한다(서버의 방 5개 상한, 계약 1-4).
    const targetIds = new Set(targets.map((row) => row.roomId))
    for (const mem of leaving) {
      releaseRoom(mem)
      rooms.delete(mem.roomId)
      endedRooms.delete(mem.roomId)
    }
    for (const mem of rooms.values()) {
      if (mem.joined && !targetIds.has(mem.roomId)) releaseRoom(mem)
    }

    if (targets.length === 0) {
      if (view.status !== 'idle') stopToIdle()
    } else if (view.status === 'idle') {
      if (accountState !== null && hasIdentity(accountState))
        startAttempt('connecting')
    } else if (view.status === 'connected') {
      for (const row of targets) {
        const mem = rooms.get(row.roomId)
        if (mem && !mem.joined) takeIn(mem)
      }
    }
    refreshValues()
  }

  // ── 연결 수명 ─────────────────────────────────────────────────────────

  function clearRetryTimer(): void {
    clearTimer(retryTimer)
    retryTimer = null
  }

  function resetRoomConnection(mem: RoomMemory): void {
    mem.joined = false
    mem.phase = 'pending'
    mem.subs.clear()
    mem.outstanding.clear()
    mem.blocked.clear()
    mem.retries.clear()
    clearTimer(mem.readyTimer)
    mem.readyTimer = null
    for (const timer of mem.retryTimers.values()) clearTimer(timer)
    mem.retryTimers.clear()
    mem.rejoin = null
    mem.rejoinedSinceReady = false
    mem.rejoined = null
    mem.fetching = false
    clearTimer(mem.fetchTimer)
    mem.fetchTimer = null
  }

  /** 연결을 잃었다(서버가 닫음·이 모듈이 닫음). 옛 시도의 콜백·응답은 이제 무시된다. */
  function dropConnection(): void {
    epoch += 1
    client = null
    socket = null
    attemptInFlight = false
    errorSeen = null
    for (const mem of rooms.values()) {
      if (mem.joined) mem.needsRefetch = true
      resetRoomConnection(mem)
    }
  }

  /** 이 모듈이 소켓을 닫는다 — §3.4 표를 타지 않는다. 연결됐으면 DISCONNECT를 보낸다. */
  function closeSocket(): void {
    const oldClient = client
    const oldSocket = socket
    clearRetryTimer()
    dropConnection()
    if (oldClient) {
      // 연결됐으면 DISCONNECT를 보내고(dispose), 서버 RECEIPT를 기다리지 않고 바로 닫는다.
      void oldClient.deactivate()
      oldSocket?.close()
    }
  }

  function stopToIdle(): void {
    closeSocket()
    unauthenticatedStreak = 0
    rejectedToken = null
    setStatus('idle')
  }

  function scheduleAttempt(delayMs: number): void {
    clearRetryTimer()
    setStatus('reconnecting')
    retryTimer = setTimeout(() => {
      retryTimer = null
      startAttempt('reconnecting')
      refreshValues()
    }, delayMs)
  }

  /** 시도 하나 — AT를 받고 새 `Client`로 CONNECT를 보낸다(§2 「CONNECT와 하트비트」). */
  function startAttempt(status: 'connecting' | 'reconnecting'): void {
    clearRetryTimer()
    epoch += 1
    const attempt = epoch
    attemptInFlight = true
    setStatus(status)
    const rejected = rejectedToken
    const tokenRequest = rejected
      ? deps.getAccessToken({ rejected })
      : deps.getAccessToken()
    // 번호 읽기 실패는 연결 실패가 아니다 — 번호 없이 CONNECT를 보낸다.
    const visitorRequest = deps.getVisitorId().catch(() => null)
    Promise.all([tokenRequest, visitorRequest]).then(
      ([token, visitorId]) => {
        if (attempt !== epoch || disposed) return
        rejectedToken = null
        openSocket(token, visitorId, attempt)
      },
      (error: unknown) => {
        if (attempt !== epoch || disposed) return
        attemptInFlight = false
        if (
          error instanceof AccountUnavailableError &&
          error.state !== 'unreachable'
        ) {
          // 토큰을 받다 로그아웃·재동의 필요를 알았다 — 로그아웃과 같이 정리한다.
          accountState = error.state
          signOut()
          return
        }
        if (!(error instanceof AccountUnavailableError))
          console.warn('[realtime] 토큰을 받지 못했습니다', error)
        scheduleAttempt(linearDelay(random))
        refreshValues()
      },
    )
  }

  function openSocket(
    token: string,
    visitorId: string | null,
    attempt: number,
  ): void {
    lastToken = token
    errorSeen = null
    const stomp = new Client({
      webSocketFactory: () => {
        const watched = new WatchedSocket(openWebSocket(webSocketUrl), clock)
        if (attempt === epoch) socket = watched
        return watched
      },
      // 헤더 이름은 서버가 대소문자를 가려 읽으므로 상수 그대로 싣는다. 값이 없으면 칸을 넣지 않는다.
      connectHeaders: {
        Authorization: `Bearer ${token}`,
        // 웹은 `web/` 접두다 — 서버가 출처를 이용 기록에 적는다(SPEC-FDH-344-chat-web §3.1, 확장은 `extension/`).
        'x-client': `web/${deps.clientVersion}`,
        ...(visitorId ? { [VISITOR_HEADER]: visitorId } : {}),
        ...noTrackHeaders(),
      },
      stompVersions: new Versions([Versions.V1_2]),
      reconnectDelay: 0,
      heartbeatIncoming: 10000,
      heartbeatOutgoing: 10000,
      heartbeatToleranceMultiplier: 2,
      // 하트비트 타이머를 Web Worker에서 돌린다 — 탭이 뒤에 숨으면 브라우저가 페이지 타이머를 늦춰 서버가
      // 연결을 끊을 수 있다(SPEC-FDH-344-chat-web §2 「실시간 연결」, 웹에는 확장 CSP가 없다).
      heartbeatStrategy: TickerStrategy.Worker,
      discardWebsocketOnCommFailure: true,
      connectionTimeout: 10000,
      onConnect: (frame) => {
        if (attempt === epoch) handleConnected(frame)
      },
      onStompError: (frame) => {
        if (attempt === epoch) errorSeen = { type: errorTypeOf(frame) }
      },
      onWebSocketClose: (event?: { code?: number }) => {
        if (attempt === epoch) handleServerClose(event?.code ?? 1006)
      },
    })
    client = stomp
    stomp.activate()
  }

  function errorTypeOf(frame: IFrame): string | null {
    const body = parseJson(frame.body)
    return isRecord(body) && typeof body.type === 'string' ? body.type : null
  }

  function handleConnected(frame: IFrame): void {
    attemptInFlight = false
    const userName = frame.headers['user-name'] ?? null
    if (uid === null || userName !== uid) {
      console.warn(
        '[realtime] CONNECTED user-name이 계정 uid와 달라 연결을 멈춥니다',
        { userName, uid },
      )
      closeSocket()
      setStatus('stopped', 'client-error')
      refreshValues()
      return
    }
    unauthenticatedStreak = 0
    setStatus('connected', null, userName)
    const stomp = client
    if (!stomp) return
    stomp.subscribe(PERSONAL_ERRORS, handleErrorsFrame, {
      id: PERSONAL_ERRORS,
    })
    stomp.subscribe(PERSONAL_ROOM, handlePersonalRoomFrame, {
      id: PERSONAL_ROOM,
    })
    for (const row of storeRooms()) {
      const mem = rooms.get(row.roomId)
      if (mem && isSubscribable(row) && !mem.joined) takeIn(mem)
    }
    refreshValues()
  }

  /** 이 모듈이 닫지 않은 소켓이 닫혔다 — §3.4 표로 다음 시도를 정한다. */
  function handleServerClose(code: number): void {
    const decision = classifyClose(code, errorSeen)
    dropConnection()
    switch (decision.kind) {
      case 'stop':
        unauthenticatedStreak = 0
        setStatus('stopped', decision.reason)
        break
      case 'unauthenticated':
        unauthenticatedStreak += 1
        rejectedToken = lastToken
        scheduleAttempt(unauthenticatedStreak === 1 ? 0 : linearDelay(random))
        break
      case 'retry':
        unauthenticatedStreak = 0
        scheduleAttempt(
          decision.delay === 'jitter'
            ? jitterDelay(random)
            : linearDelay(random),
        )
        break
    }
    refreshValues()
  }

  function forgetEvents(): void {
    recentEventIds.length = 0
    recentEventIdSet.clear()
    endedRooms.clear()
  }

  /** 로그아웃류 — 소켓을 닫고 방마다의 메모리를 지운다. */
  function signOut(): void {
    uid = null
    forgetEvents()
    sync()
  }

  // ── 구독 ──────────────────────────────────────────────────────────────

  function takeIn(mem: RoomMemory): void {
    mem.joined = true
    mem.phase = 'pending'
    if (mem.destinations.length === 0) startRejoin(mem, null)
    else subscribeDestinations(mem, mem.destinations)
  }

  function releaseRoom(mem: RoomMemory): void {
    if (client?.connected) {
      for (const subscription of mem.subs.values()) subscription.unsubscribe()
    }
    resetRoomConnection(mem)
  }

  function isCurrent(mem: RoomMemory, attempt: number): boolean {
    return attempt === epoch && rooms.get(mem.roomId) === mem && !mem.gone
  }

  function subscribeDestinations(
    mem: RoomMemory,
    destinations: string[],
  ): void {
    const stomp = client
    if (!stomp?.connected) return
    const attempt = epoch
    for (const destination of destinations) {
      const receipt = `r-${newRequestId()}`
      stomp.watchForReceipt(receipt, () => {
        if (isCurrent(mem, attempt)) handleReceipt(mem, destination, receipt)
      })
      const subscription = stomp.subscribe(
        destination,
        (message) => handleRoomFrame(mem.roomId, destination, message),
        { id: destination, receipt },
      )
      mem.subs.set(destination, subscription)
      mem.outstanding.set(destination, receipt)
      mem.blocked.delete(destination)
    }
    clearTimer(mem.readyTimer)
    mem.readyTimer = setTimeout(() => {
      mem.readyTimer = null
      if (!isCurrent(mem, attempt) || !canBeReady(mem)) return
      becomeReady(mem)
    }, READY_TIMEOUT_MS)
  }

  function canBeReady(mem: RoomMemory): boolean {
    return (
      mem.joined &&
      !mem.gone &&
      mem.phase === 'pending' &&
      mem.blocked.size === 0 &&
      mem.rejoin === null
    )
  }

  function handleReceipt(
    mem: RoomMemory,
    destination: string,
    receipt: string,
  ): void {
    // 늦은 RECEIPT(준비됨 뒤·다시 구독한 뒤)는 무시한다.
    if (mem.outstanding.get(destination) !== receipt) return
    mem.outstanding.delete(destination)
    if (mem.outstanding.size === 0 && canBeReady(mem)) becomeReady(mem)
  }

  function becomeReady(mem: RoomMemory): void {
    clearTimer(mem.readyTimer)
    mem.readyTimer = null
    mem.outstanding.clear()
    mem.retries.clear()
    mem.rejoinedSinceReady = false
    mem.phase = 'ready'
    mem.everReady = true
    refreshValues()

    if (mem.rejoined) {
      const { snapshot, at } = mem.rejoined
      mem.rejoined = null
      mem.watchDelivered = true
      mem.needsRefetch = false
      deliverSnapshot(mem, 'rejoined', snapshot, at)
    } else if (mem.needsRefetch) {
      mem.watchDelivered = true
      // 진행 중 GET은 이 구독 전에 보낸 것이다 — `needsRefetch`를 남겨 두면 그 GET이 끝난 뒤 다시 받는다.
      if (!mem.fetching) {
        mem.needsRefetch = false
        fetchSnapshot(mem, 'resubscribed')
      }
    } else if (!mem.watchDelivered) {
      mem.watchDelivered = true
      callAll(snapshotHandlers.get(mem.roomId) ?? [], {
        reason: 'watch',
        snapshot: mem.snapshotRef,
        sync: syncOf(mem.snapshotRef),
        receivedAtMs: mem.firstSeenAt,
      })
    }
  }

  function failRoom(mem: RoomMemory, why: string): void {
    console.warn(`[realtime] ${mem.roomId} 방 구독 실패 — ${why}`)
    clearTimer(mem.readyTimer)
    mem.readyTimer = null
    for (const timer of mem.retryTimers.values()) clearTimer(timer)
    mem.retryTimers.clear()
    mem.outstanding.clear()
    mem.blocked.clear()
    mem.retries.clear()
    mem.rejoin = null
    mem.rejoinedSinceReady = false
    mem.rejoined = null
    if (mem.watchDelivered) mem.needsRefetch = true
    mem.phase = 'failed'
  }

  /** `internal-error`·`frame-rate-exceeded` — 3~5초 뒤 그 목적지만, 최대 2번(§3.5). */
  function retryDestination(mem: RoomMemory, destination: string): void {
    const count = (mem.retries.get(destination) ?? 0) + 1
    mem.retries.set(destination, count)
    if (count > MAX_SUBSCRIBE_RETRIES) {
      failRoom(mem, `${destination} 구독이 ${count}번 거절됨`)
      return
    }
    mem.outstanding.delete(destination)
    mem.blocked.add(destination)
    // 연결은 그대로여도 그 목적지의 이벤트를 놓쳤다 — 다시 준비되면 GET 뒤 resubscribed(§2, 케이스 84).
    if (mem.watchDelivered) mem.needsRefetch = true
    if (mem.phase === 'ready') mem.phase = 'pending'
    const attempt = epoch
    clearTimer(mem.retryTimers.get(destination))
    mem.retryTimers.set(
      destination,
      setTimeout(() => {
        mem.retryTimers.delete(destination)
        if (!isCurrent(mem, attempt) || mem.phase === 'failed') return
        subscribeDestinations(mem, [destination])
        refreshValues()
      }, linearDelay(random)),
    )
  }

  // ── 재입장·다시 받기 ────────────────────────────────────────────────────

  async function joinRoom(roomId: string): Promise<JoinOutcome> {
    let response: Response
    try {
      response = await deps.apiFetch(
        'cowatch',
        `/v1/rooms/${encodeURIComponent(roomId)}/join`,
        {
          method: 'POST',
          body: '{}',
          headers: { 'Content-Type': 'application/json' },
        },
      )
    } catch (error) {
      console.warn('[realtime] 재입장 요청이 실패했습니다', error)
      return { kind: 'failed' }
    }
    if (response.ok) {
      const snapshot = await readSnapshot(response)
      return snapshot ? { kind: 'ok', snapshot } : { kind: 'failed' }
    }
    const type = await readProblemType(response)
    if (type === 'kicked') return { kind: 'kicked' }
    if (type === 'room-ended' || type === 'room-not-found')
      return { kind: 'ended' }
    return { kind: 'failed' }
  }

  /** 구독이 `not-a-member`로 거절됐다 — 멱등 입장을 한 번 보내고 거절된 목적지를 다시 구독한다. */
  function startRejoin(mem: RoomMemory, destination: string | null): void {
    if (destination) {
      mem.outstanding.delete(destination)
      mem.blocked.add(destination)
    }
    if (mem.rejoin) {
      // 같은 방 목적지 여럿에서 온 같은 거절은 한 번만 처리한다.
      if (destination) mem.rejoin.rejected.add(destination)
      return
    }
    if (mem.rejoinedSinceReady) {
      failRoom(mem, '재입장 뒤에도 not-a-member')
      return
    }
    mem.rejoin = { rejected: new Set(destination ? [destination] : []) }
    if (mem.phase === 'ready') mem.phase = 'pending'
    clearTimer(mem.readyTimer)
    mem.readyTimer = null
    const attempt = epoch
    void joinRoom(mem.roomId).then((outcome) => {
      if (!isCurrent(mem, attempt) || !mem.rejoin) return
      const rejected = mem.rejoin.rejected
      mem.rejoin = null
      switch (outcome.kind) {
        case 'ok':
          resubscribeAfterJoin(mem, outcome.snapshot, rejected)
          break
        case 'kicked':
          roomGone(mem, 'kicked', 'rejoin')
          break
        case 'ended':
          roomGone(mem, 'ended', 'rejoin')
          break
        case 'failed':
          failRoom(mem, '재입장 실패')
          break
      }
      refreshValues()
    })
  }

  function resubscribeAfterJoin(
    mem: RoomMemory,
    snapshot: RoomSnapshot,
    rejected: Set<string>,
  ): void {
    mem.rejoinedSinceReady = true
    mem.rejoined = { snapshot, at: clock() }
    mem.destinations = roomDestinations(mem.roomId, snapshot.subscribe)
    for (const destination of rejected) mem.blocked.delete(destination)
    const again = mem.destinations.filter(
      (destination) => rejected.has(destination) || !mem.subs.has(destination),
    )
    if (again.length > 0) {
      subscribeDestinations(mem, again)
      return
    }
    if (mem.subs.size === 0) {
      failRoom(mem, '재입장 응답에 구독할 목적지가 없음')
      return
    }
    if (mem.outstanding.size === 0 && canBeReady(mem)) becomeReady(mem)
  }

  async function fetchRoom(roomId: string): Promise<RoomFetchOutcome> {
    let response: Response
    try {
      response = await deps.apiFetch(
        'cowatch',
        `/v1/rooms/${encodeURIComponent(roomId)}`,
      )
    } catch (error) {
      if (error instanceof AccountUnavailableError) return { kind: 'failed' }
      return { kind: 'retryable' }
    }
    if (response.ok) {
      const snapshot = await readSnapshot(response)
      if (!snapshot) return { kind: 'failed' }
      return snapshot.status === 'ENDED'
        ? { kind: 'gone' }
        : { kind: 'ok', snapshot }
    }
    if (
      response.status === 404 &&
      (await readProblemType(response)) === 'room-not-found'
    )
      return { kind: 'gone' }
    if (response.status >= 500) return { kind: 'retryable' }
    return { kind: 'failed' }
  }

  /** `GET /v1/rooms/{id}` 한 번 — 네트워크 오류·5xx면 3~5초 뒤 한 번 더(§2 「방 정보 다시 받기」). */
  function fetchSnapshot(
    mem: RoomMemory,
    reason: 'resubscribed' | 'requested',
  ): void {
    if (mem.fetching) return
    mem.fetching = true
    const attempt = epoch
    const run = async (round: number): Promise<void> => {
      const outcome = await fetchRoom(mem.roomId)
      // 응답 전에 소켓이 다시 끊겼으면 버린다.
      if (!isCurrent(mem, attempt)) return
      if (outcome.kind === 'retryable' && round === 1) {
        mem.fetchTimer = setTimeout(() => {
          mem.fetchTimer = null
          if (isCurrent(mem, attempt)) void run(2)
        }, linearDelay(random))
        return
      }
      mem.fetching = false
      if (outcome.kind === 'gone') {
        roomGone(mem, 'ended', 'refetch')
        return
      }
      const snapshot = outcome.kind === 'ok' ? outcome.snapshot : null
      if (snapshot)
        mem.destinations = roomDestinations(mem.roomId, snapshot.subscribe)
      // 이 GET 도중 재구독이 준비됐다 — 넘기기 전에 다시 받아, 이 응답보다 새 resubscribed가 뒤에 온다.
      if (mem.needsRefetch && mem.phase === 'ready') {
        mem.needsRefetch = false
        fetchSnapshot(mem, 'resubscribed')
      }
      deliverSnapshot(mem, reason, snapshot, clock())
    }
    void run(1)
  }

  /** 다시 받은 스냅샷을 넘긴다 — 인원 수를 고치고 그 방의 적용한 `at`을 지운다(§2 「인원 수」). */
  function deliverSnapshot(
    mem: RoomMemory,
    reason: 'resubscribed' | 'rejoined' | 'requested',
    snapshot: RoomSnapshot | null,
    receivedAtMs: number,
  ): void {
    if (snapshot) {
      mem.viewerAt = null
      deps.openRooms.getState().setViewerCount(mem.roomId, snapshot.viewerCount)
    }
    callAll(snapshotHandlers.get(mem.roomId) ?? [], {
      reason,
      snapshot,
      sync: syncOf(snapshot),
      receivedAtMs,
    })
  }

  /** 강퇴·종료로 방을 닫는다 — 구독을 풀고 `closed`로 둔 뒤 `onRoomGone`을 한 번 낸다. */
  function roomGone(
    mem: RoomMemory,
    reason: RoomGoneEvent['reason'],
    source: RoomGoneEvent['source'],
  ): void {
    if (mem.gone) return
    mem.gone = true
    sync()
    callAll(goneHandlers.get(mem.roomId) ?? [], { reason, source })
  }

  // ── 받기 ──────────────────────────────────────────────────────────────

  function myUserId(): string | null {
    return view.userId ?? uid
  }

  function emitMessage(roomId: string, domain: Domain, body: unknown): void {
    callAll(messageHandlers.get(`${roomId}\n${domain}`) ?? [], body)
  }

  function rememberEvent(eventId: string): boolean {
    if (recentEventIdSet.has(eventId)) return false
    recentEventIdSet.add(eventId)
    recentEventIds.push(eventId)
    if (recentEventIds.length > RECENT_EVENT_IDS) {
      const oldest = recentEventIds.shift()
      if (oldest !== undefined) recentEventIdSet.delete(oldest)
    }
    return true
  }

  function closeFromEvent(roomId: string, reason: 'kicked' | 'ended'): void {
    const mem = rooms.get(roomId)
    const row = storeRooms().find((r) => r.roomId === roomId)
    if (mem && row && isSubscribable(row)) roomGone(mem, reason, 'event')
  }

  function applyViewerCount(
    roomId: string,
    envelope: Record<string, unknown>,
  ): void {
    const mem = rooms.get(roomId)
    const payload = envelope.payload
    if (!mem || !isRecord(payload) || typeof payload.viewerCount !== 'number')
      return
    const at =
      typeof envelope.at === 'string' ? Date.parse(envelope.at) : Number.NaN
    if (Number.isNaN(at)) {
      console.warn('[realtime] room.viewer-count의 at을 읽지 못했습니다')
      return
    }
    // 늦게 온 옛 값은 버린다(계약 4-4 — viewerCount는 at이 늦은 값).
    if (mem.viewerAt !== null && at <= mem.viewerAt) return
    mem.viewerAt = at
    deps.openRooms.getState().setViewerCount(roomId, payload.viewerCount)
  }

  function handleRoomEnvelope(roomId: string, envelope: unknown): void {
    if (!isRecord(envelope)) {
      console.warn('[realtime] 방 알림이 봉투 모양이 아닙니다', envelope)
      return
    }
    if (typeof envelope.eventId === 'string') {
      if (!rememberEvent(envelope.eventId)) return
    }
    const type = envelope.type
    if (type === 'room.ended') {
      // 방 토픽과 /user/queue/room 두 길의 eventId는 다를 수 있어 roomId로 거른다.
      if (endedRooms.has(roomId)) return
      endedRooms.add(roomId)
      emitMessage(roomId, 'room', envelope)
      closeFromEvent(roomId, 'ended')
      return
    }
    emitMessage(roomId, 'room', envelope)
    const payload = envelope.payload
    const kickedMe =
      type === 'you-were-kicked' ||
      (type === 'room.member-kicked' &&
        isRecord(payload) &&
        payload.userId === myUserId())
    if (kickedMe) closeFromEvent(roomId, 'kicked')
    else if (type === 'room.viewer-count') applyViewerCount(roomId, envelope)
  }

  function handleRoomFrame(
    roomId: string,
    destination: string,
    message: IMessage,
  ): void {
    const name = parseRoomTopic(destination)?.name
    const body = parseJson(message.body)
    if (body === undefined) {
      console.warn(`[realtime] ${destination} 메시지를 해석하지 못했습니다`)
      return
    }
    if (name === 'room') handleRoomEnvelope(roomId, body)
    else if (name === 'sync' || name === 'chat') emitMessage(roomId, name, body)
    else console.warn(`[realtime] 모르는 방 목적지 ${destination}`)
    refreshValues()
  }

  function handlePersonalRoomFrame(message: IMessage): void {
    const body = parseJson(message.body)
    if (!isRecord(body) || typeof body.roomId !== 'string') {
      console.warn('[realtime] /user/queue/room 메시지를 해석하지 못했습니다')
      return
    }
    handleRoomEnvelope(body.roomId, body)
    refreshValues()
  }

  function handleErrorsFrame(message: IMessage): void {
    const problem = parseJson(message.body)
    if (!isRecord(problem)) {
      console.warn('[realtime] /user/queue/errors 메시지를 해석하지 못했습니다')
      return
    }
    const route = routeError(problem, (roomId) => liveRoom(roomId) !== null)
    if (route.to === 'log') {
      console.warn('[realtime] 받는 쪽이 없는 오류', problem)
      return
    }
    if (route.to === 'domain') {
      callAll(
        errorHandlers.get(`${route.roomId}\n${route.domain}`) ?? [],
        problem,
      )
      return
    }
    const mem = liveRoom(route.roomId)
    if (!mem) return
    if (route.to === 'gone') {
      roomGone(mem, route.reason, 'subscribe')
      return
    }
    // 이미 실패로 둔 방은 같은 거절을 다시 처리하지 않는다.
    if (mem.phase === 'failed') return
    if (route.to === 'rejoin') startRejoin(mem, route.destination)
    else if (route.to === 'retry') retryDestination(mem, route.destination)
    else failRoom(mem, `구독 거절 ${String(problem.type)}`)
    refreshValues()
  }

  // ── 보내기 ────────────────────────────────────────────────────────────

  function send(
    roomId: string,
    domain: 'sync' | 'chat',
    body: object,
    requestId: string,
  ): 'sent' | 'not-connected' | 'room-not-ready' {
    if (!REQUEST_ID_PATTERN.test(requestId))
      throw new Error(`requestId 형식이 아닙니다: ${requestId}`)
    const destination = `/app/rooms/${roomId}/${domain}`
    const text = JSON.stringify(body)
    const frame = `SEND\ndestination:${destination}\nx-request-id:${requestId}\ncontent-type:application/json\n\n${text}\0`
    const size = textEncoder.encode(frame).length
    if (size > MAX_FRAME_BYTES)
      throw new Error(
        `SEND 프레임이 ${size}바이트로 ${MAX_FRAME_BYTES}바이트를 넘습니다`,
      )

    const stomp = client
    if (view.status !== 'connected' || !stomp?.connected) return 'not-connected'
    const mem = liveRoom(roomId)
    if (!mem || mem.phase !== 'ready') return 'room-not-ready'
    stomp.publish({
      destination,
      headers: {
        'x-request-id': requestId,
        'content-type': 'application/json',
      },
      body: text,
      skipContentLengthHeader: true,
    })
    return 'sent'
  }

  // ── 다시 연결 ─────────────────────────────────────────────────────────

  function reconnect(): void {
    if (disposed) return
    switch (view.status) {
      case 'stopped':
        startAttempt('connecting')
        break
      case 'reconnecting':
        if (retryTimer !== null || attemptInFlight) {
          closeSocket()
          startAttempt('reconnecting')
        }
        break
      case 'connected':
        for (const row of storeRooms()) {
          const mem = liveRoom(row.roomId)
          if (mem?.phase !== 'failed') continue
          mem.phase = 'pending'
          if (mem.destinations.length === 0) startRejoin(mem, null)
          else subscribeDestinations(mem, mem.destinations)
        }
        break
      default:
        break
    }
    refreshValues()
  }

  function requestSnapshot(roomId: string): void {
    if (view.status !== 'connected') return
    const mem = liveRoom(roomId)
    if (!mem || mem.phase !== 'ready' || mem.fetching) return
    fetchSnapshot(mem, 'requested')
  }

  // ── 구독 붙이기 ───────────────────────────────────────────────────────

  const offRooms = deps.openRooms.subscribe(() => sync())
  const offAccountChange = deps.onAccountChange(() => signOut())
  const offAccount = deps.subscribeAccount((account) => {
    accountState = account.state
    if (hasIdentity(account.state)) {
      // 계정 바뀜은 onAccountChange가 먼저 오지만, 혹시 빠져도 옛 계정 연결을 쓰지 않는다.
      if (uid !== null && uid !== account.uid) signOut()
      uid = account.uid
      sync()
    } else if (account.state === 'unreachable') {
      // 연결 실패 신호 — 열린 연결은 그대로 둔다.
      refreshValues()
    } else {
      signOut()
    }
  })

  return {
    reconnect,
    getStatus: () => view,
    subscribeStatus: (cb) => {
      statusListeners.add(cb)
      return () => statusListeners.delete(cb)
    },
    getRoomConnection: (roomId) => computeValue(roomId),
    subscribeRoomConnection: (roomId, cb) => {
      if (!lastValues.has(roomId)) {
        const value = computeValue(roomId)
        if (value !== null) lastValues.set(roomId, value)
      }
      return addTo(roomValueListeners, roomId, cb)
    },
    getRooms: () => entries,
    subscribeRooms: (cb) => {
      roomsListeners.add(cb)
      return () => roomsListeners.delete(cb)
    },
    onMessage: (roomId, domain, cb) =>
      addTo(messageHandlers, `${roomId}\n${domain}`, cb),
    onError: (roomId, domain, cb) =>
      addTo(errorHandlers, `${roomId}\n${domain}`, cb),
    onRoomSnapshot: (roomId, cb) => addTo(snapshotHandlers, roomId, cb),
    onRoomGone: (roomId, cb) => addTo(goneHandlers, roomId, cb),
    requestSnapshot,
    send,
    dispose: () => {
      if (disposed) return
      disposed = true
      offRooms()
      offAccountChange()
      offAccount()
      closeSocket()
      for (const mem of rooms.values()) resetRoomConnection(mem)
      rooms.clear()
      statusListeners.clear()
      roomsListeners.clear()
      roomValueListeners.clear()
      messageHandlers.clear()
      errorHandlers.clear()
      snapshotHandlers.clear()
      goneHandlers.clear()
    },
  }
}
