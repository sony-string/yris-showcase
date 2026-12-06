import { http, HttpResponse } from 'msw'
import { onTestFinished, vi } from 'vitest'
import { fakeBrowser } from 'wxt/testing/fake-browser'
import { apiFetch } from '@/lib/api-fetch'
import type { PlayerChannel } from '@/lib/player-channel'
import { server } from '@/mocks/server'
import { flushMicrotasks } from '@/test/fake-chrome'
import { writeAccount, signedIn } from '@/test/render-panel'
import { startSyncController, TICK_MS } from '@/sync/engine/sync-controller'
import type { SyncStateFull, TitleEpisodes } from '@/sync/engine/schemas'
import { state, title } from '@/sync/engine/test-fixtures'
import type {
  Off,
  PanelVisibility,
  ReportBody,
  RoomContext,
  RoomEntry,
  RoomSnapshotEvent,
  RoomState,
  SyncSendResult,
  SyncTransport,
} from '@/sync/engine/types'

/**
 * 싱크 결선 I 시험의 가짜 포트 셋(SPEC-FDH-233-sync-engine §4 층 I). 서버·소켓·탭 없이 포트 신호를
 * 곧바로(동기로) 낸다. 가짜 `PlayerChannel`은 골격의 확정 전제(FDH-270 6c17a37·d25813f)를 흉내 낸다 —
 * 방마다 못 찾음을 기억하고, 늦게 구독한 쪽에는 못 찾음이면 마이크로태스크 뒤 `player/lost`를 1회 주며,
 * 탭의 `player/ready`·`player/state`로만 푼다. 시험 파일에서만 쓴다.
 */

type Listeners<T> = Map<string, Set<T>>

function add<T>(map: Listeners<T>, key: string, cb: T): Off {
  const set = map.get(key) ?? new Set<T>()
  set.add(cb)
  map.set(key, set)
  return () => {
    map.get(key)?.delete(cb)
  }
}

function each<T>(map: Listeners<T>, key: string, call: (cb: T) => void) {
  for (const cb of [...(map.get(key) ?? [])]) call(cb)
}

const count = (map: Listeners<unknown>, key: string) => map.get(key)?.size ?? 0

/** 연 방 목록 — 첫 방이 보이는 방이다. */
export function roomsOf(...roomIds: string[]): RoomEntry[] {
  return roomIds.map((roomId, index) => ({ roomId, visible: index === 0 }))
}

/** 보낸 SEND 하나. */
export interface SentFrame {
  roomId: string
  body: ReportBody
  requestId: string
}

/** ext-connection `RealtimeConnection` 중 싱크 몫(+ `newRequestId`)의 가짜. */
export class FakeTransport implements SyncTransport {
  readonly sent: SentFrame[] = []
  /** 다음 `send`의 결과. */
  sendResult: SyncSendResult = 'sent'
  reconnects = 0
  private rooms: RoomEntry[] = []
  private requestSeq = 0
  private eventSeq = 0
  private readonly roomsListeners = new Set<(rooms: RoomEntry[]) => void>()
  private readonly messages: Listeners<(body: unknown) => void> = new Map()
  private readonly snapshots: Listeners<(e: RoomSnapshotEvent) => void> =
    new Map()

  getRooms(): RoomEntry[] {
    return this.rooms
  }

  subscribeRooms(cb: (rooms: RoomEntry[]) => void): Off {
    this.roomsListeners.add(cb)
    return () => {
      this.roomsListeners.delete(cb)
    }
  }

  onMessage(roomId: string, _domain: 'sync', cb: (body: unknown) => void) {
    return add(this.messages, roomId, cb)
  }

  onRoomSnapshot(roomId: string, cb: (e: RoomSnapshotEvent) => void) {
    return add(this.snapshots, roomId, cb)
  }

  send(
    roomId: string,
    _domain: 'sync',
    body: ReportBody,
    requestId: string,
  ): SyncSendResult {
    this.sent.push({ roomId, body, requestId })
    return this.sendResult
  }

  reconnect(): void {
    this.reconnects += 1
  }

  /** Rq000001, Rq000002, … (영숫자 8자). */
  newRequestId(): string {
    this.requestSeq += 1
    return `Rq${String(this.requestSeq).padStart(6, '0')}`
  }

  // ── 시험 쪽 ──

  /** 구독하는 방이 바뀌었다(ext-connection은 프레임을 보내기 전에 동기로 알린다). */
  setRooms(rooms: RoomEntry[]): void {
    this.rooms = rooms
    for (const cb of [...this.roomsListeners]) cb(rooms)
  }

  /** `/topic/rooms/{id}/sync`의 `sync.state` 봉투 하나(계약 4-4). */
  broadcast(roomId: string, payload: SyncStateFull): void {
    this.eventSeq += 1
    const envelope = {
      eventId: `e_${this.eventSeq}`,
      type: 'sync.state',
      roomId,
      at: '2026-10-01T12:00:00Z',
      payload,
    }
    each(this.messages, roomId, (cb) => cb(envelope))
  }

  snapshot(roomId: string, event: RoomSnapshotEvent): void {
    each(this.snapshots, roomId, (cb) => cb(event))
  }

  /** 그 방에 걸린 구독 수(방송·스냅샷). */
  subscriptionCount(roomId: string): number {
    return count(this.messages, roomId) + count(this.snapshots, roomId)
  }

  sentTo(roomId: string): SentFrame[] {
    return this.sent.filter((frame) => frame.roomId === roomId)
  }
}

/** 방 상태 기본값 — 연결 중, 시작 회차 5화(525), 방장 영표(버전 3, 접속 중). */
export function roomState(
  roomId: string,
  overrides: Partial<RoomState> = {},
): RoomState {
  return {
    roomId,
    hostUserId: 'U3',
    hostVersion: 3,
    hostDisplay: { nickname: '영표', nicknameCode: '000412' },
    amHost: false,
    ended: false,
    kicked: false,
    startEpisodeId: 525,
    connection: 'ready',
    hostOnline: true,
    hostAwaySince: null,
    closingAt: null,
    endReason: null,
    ...overrides,
  }
}

/** ext-room `getRoomState`·`subscribeRoomState`·`onRoomClosed`의 가짜. */
export class FakeRoomContext implements RoomContext {
  private readonly states = new Map<string, RoomState>()
  private readonly stateListeners: Listeners<(s: RoomState) => void> = new Map()
  private readonly closedListeners: Listeners<
    (reason: 'kicked' | 'ended') => void
  > = new Map()

  getRoomState(roomId: string): RoomState | null {
    return this.states.get(roomId) ?? null
  }

  subscribeRoomState(roomId: string, cb: (s: RoomState) => void): Off {
    return add(this.stateListeners, roomId, cb)
  }

  onRoomClosed(roomId: string, cb: (reason: 'kicked' | 'ended') => void) {
    return add(this.closedListeners, roomId, cb)
  }

  // ── 시험 쪽 ──

  /** 방 상태를 고치고(없으면 기본값 위에) 구독자를 부른다. */
  set(roomId: string, patch: Partial<RoomState> = {}): void {
    const next = { ...(this.states.get(roomId) ?? roomState(roomId)), ...patch }
    this.states.set(roomId, next)
    each(this.stateListeners, roomId, (cb) => cb(next))
  }

  /** ext-room `closeRoom` 2단계 — 닫힘 구독자를 부른다. */
  close(roomId: string, reason: 'kicked' | 'ended'): void {
    each(this.closedListeners, roomId, (cb) => cb(reason))
  }

  subscriptionCount(roomId: string): number {
    return (
      count(this.stateListeners, roomId) + count(this.closedListeners, roomId)
    )
  }
}

const PLAYER_LOST = { type: 'player/lost' } as const

/** 탭이 보내는 메시지 — 모양이 틀린 것도 보낼 수 있게 느슨하다. */
export type TabMessage = { type: string } & Record<string, unknown>

/** 골격 `playerChannel`의 가짜 — 확정 전제의 못 찾음 수명을 흉내 낸다. */
export class FakePlayerChannel implements PlayerChannel {
  readonly sent: { roomId: string; msg: { type: string } }[] = []
  readonly opened: { roomId: string; url: string }[] = []
  private readonly lost = new Set<string>()
  private readonly messages: Listeners<(msg: unknown) => void> = new Map()
  private readonly readies: Listeners<() => void> = new Map()

  send(roomId: string, msg: { type: string }): void {
    this.sent.push({ roomId, msg })
  }

  onMessage(roomId: string, cb: (msg: unknown) => void): Off {
    const off = add(this.messages, roomId, cb)
    if (this.lost.has(roomId)) {
      queueMicrotask(() => {
        const stillSubscribed = this.messages.get(roomId)?.has(cb)
        if (stillSubscribed && this.lost.has(roomId)) cb(PLAYER_LOST)
      })
    }
    return off
  }

  onReady(roomId: string, cb: () => void): Off {
    return add(this.readies, roomId, cb)
  }

  openTab(roomId: string, url: string): void {
    this.opened.push({ roomId, url })
  }

  // ── 탭 쪽 ──

  /** 이어진 탭이 보낸다. lost는 못 찾음으로 기억하고 ready·state는 푼다. */
  tabSends(roomId: string, msg: TabMessage): void {
    if (msg.type === PLAYER_LOST.type) this.lost.add(roomId)
    else if (msg.type === 'player/ready' || msg.type === 'player/state') {
      this.lost.delete(roomId)
    }
    if (msg.type === 'player/ready') each(this.readies, roomId, (cb) => cb())
    else each(this.messages, roomId, (cb) => cb(msg))
  }

  /** 통로가 끊김·짝 탭 없음 — 못 찾음으로 들어갈 때만 이미 받던 구독자에게 lost 1회. */
  drop(roomId: string): void {
    if (this.lost.has(roomId)) return
    this.lost.add(roomId)
    each(this.messages, roomId, (cb) => cb(PLAYER_LOST))
  }

  /** 연 방 목록에서 빠진 방 — 골격 `forget`처럼 그 방 구독자를 지운다. */
  forget(roomId: string): void {
    this.messages.delete(roomId)
    this.readies.delete(roomId)
    this.lost.delete(roomId)
  }

  /** 그 방 탭 메시지·탭 준비 구독 수. */
  subscriberCount(roomId: string): number {
    return count(this.messages, roomId) + count(this.readies, roomId)
  }

  sentTo(roomId: string): { type: string }[] {
    return this.sent
      .filter((entry) => entry.roomId === roomId)
      .map((entry) => entry.msg)
  }
}

/** 패널 문서 보임(`document.visibilityState`)의 가짜. 처음엔 보인다. */
export class FakeVisibility implements PanelVisibility {
  private visible = true
  private readonly listeners = new Set<(visible: boolean) => void>()

  isVisible(): boolean {
    return this.visible
  }

  subscribe(cb: (visible: boolean) => void): Off {
    this.listeners.add(cb)
    return () => {
      this.listeners.delete(cb)
    }
  }

  /** 패널이 숨거나 다시 보인다(`visibilitychange`). 같은 값이면 알리지 않는다. */
  set(visible: boolean): void {
    if (visible === this.visible) return
    this.visible = visible
    for (const cb of [...this.listeners]) cb(visible)
  }

  subscriberCount(): number {
    return this.listeners.size
  }
}

/** 탭 명령 중 잠금 값만 차례로. */
export function lockValues(msgs: { type: string }[]): boolean[] {
  return msgs.flatMap((msg) =>
    msg.type === 'player/lock' && 'on' in msg ? [msg.on === true] : [],
  )
}

/** 방 하나의 `GET …/sync` 답 — 전체 상태(200 본문) 또는 응답을 만드는 함수. */
export type SyncAnswer = SyncStateFull | (() => Response | Promise<Response>)
/** 작품 하나의 `GET /v1/cowatch/titles/{id}` 답. */
export type TitleAnswer = TitleEpisodes | (() => Response | Promise<Response>)

export interface Wiring {
  transport: FakeTransport
  room: FakeRoomContext
  player: FakePlayerChannel
  /** 패널 문서 보임. 처음엔 보인다. */
  visibility: FakeVisibility
  /** 결선이 읽는 단조 시각. */
  time: { now: number }
  /** 엔진이 낸 `GET /v1/rooms/{roomId}/sync`의 방 ID(차례로). */
  syncGets: string[]
  /** 엔진이 낸 `GET /v1/cowatch/titles/{id}`의 작품 ID(차례로). */
  titleGets: number[]
  /** 그 방 `GET …/sync`가 이제부터 답할 것. 두지 않은 방은 `state()`(5화 v PLAYING 12:04)로 답한다. */
  serveSync(roomId: string, answer: SyncAnswer): void
  /** 그 작품 조회가 이제부터 답할 것. 두지 않으면 `title()`(1~12화)로 답한다. */
  serveTitle(answer: TitleAnswer): void
  /** 낸 `GET …/sync`가 모두 답을 받아 결선(엔진)까지 닿을 때까지 기다린다. */
  settle(): Promise<void>
  /** 250ms 틱 단위로 시각과 타이머를 함께 민다. */
  advance(ms: number): void
  stop: Off
}

/**
 * 응답을 읽을 때까지 센다 — 결선은 `apiFetch` 뒤 200이면 본문을 읽고서 엔진에 넣는다(실패·200 아님은
 * 그 자리에서 끝). 센 값이 0이 되면 그 뒤 마이크로태스크에서 엔진 입력이 끝난다.
 */
function countedFetch(pending: { count: number }): typeof apiFetch {
  return async (...args) => {
    pending.count += 1
    let reading = false
    try {
      const response = await apiFetch(...args)
      if (!response.ok) return response
      const read = response.json.bind(response)
      reading = true
      response.json = async () => {
        try {
          return (await read()) as unknown
        } finally {
          pending.count -= 1
        }
      }
      return response
    } finally {
      if (!reading) pending.count -= 1
    }
  }
}

/**
 * 가짜 포트 셋으로 결선을 띄운다. 250ms 타이머만 가짜로 돌리고(MSW·마이크로태스크는 진짜), `get-sync`는
 * 골격 `apiFetch`가 MSW로 부른다 — 입장·재연결·더 큰 버전 스냅샷마다 엔진이 한 번 부르므로(SD-17) 방마다
 * 답을 둔다. 테스트가 끝나면 결선을 걷고 진짜 타이머로 돌린다.
 */
export function startWiring(): Wiring {
  vi.useFakeTimers({ toFake: ['setInterval', 'clearInterval'] })
  const transport = new FakeTransport()
  const room = new FakeRoomContext()
  const player = new FakePlayerChannel()
  const visibility = new FakeVisibility()
  const time = { now: 0 }
  const syncGets: string[] = []
  const titleGets: number[] = []
  const answers = new Map<string, SyncAnswer>()
  let titleAnswer: TitleAnswer = title()
  const pending = { count: 0 }
  server.use(
    http.get('*/v1/rooms/:roomId/sync', ({ params }) => {
      const roomId = String(params.roomId)
      syncGets.push(roomId)
      const answer = answers.get(roomId) ?? state()
      return typeof answer === 'function' ? answer() : HttpResponse.json(answer)
    }),
    http.get('*/v1/cowatch/titles/:titleId', ({ params }) => {
      titleGets.push(Number(params.titleId))
      return typeof titleAnswer === 'function'
        ? titleAnswer()
        : HttpResponse.json(titleAnswer)
    }),
  )
  const stop = startSyncController({
    transport,
    room,
    player,
    apiFetch: countedFetch(pending),
    clock: () => time.now,
    visibility,
  })
  onTestFinished(() => {
    stop()
    vi.useRealTimers()
  })
  return {
    transport,
    room,
    player,
    visibility,
    time,
    syncGets,
    titleGets,
    serveSync(roomId, answer) {
      answers.set(roomId, answer)
    },
    serveTitle(answer) {
      titleAnswer = answer
    },
    async settle() {
      await vi.waitFor(() => {
        if (pending.count > 0) throw new Error('GET …/sync 응답을 기다립니다')
      })
      await flushMicrotasks()
    },
    advance(ms) {
      for (let left = ms; left > 0; left -= TICK_MS) {
        const step = Math.min(TICK_MS, left)
        time.now += step
        vi.advanceTimersByTime(step)
      }
    },
    stop,
  }
}

/** `apiFetch`가 쓰는 계정·토큰(백그라운드 `auth/get-token` 처리기 흉내). */
export async function serveAccessToken(): Promise<void> {
  await writeAccount(signedIn('U3'))
  fakeBrowser.runtime.onMessage.addListener(
    (message: { type?: string }, _sender, sendResponse) => {
      if (message.type !== 'auth/get-token') return undefined
      sendResponse({ accessToken: 'AT' })
      return true
    },
  )
}
