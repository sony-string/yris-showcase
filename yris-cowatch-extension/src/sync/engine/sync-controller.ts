import type { apiFetch } from '@/lib/api-fetch'
import type { PlayerChannel } from '@/lib/player-channel'
import { createPlayerBridge } from '@/sync/engine/player-bridge'
import {
  receiveSyncBroadcast,
  receiveSyncResponse,
  receiveTitleResponse,
} from '@/sync/engine/receive'
import { registerSyncActions } from '@/sync/engine/sync-actions'
import { createSyncEngine } from '@/sync/engine/sync-engine'
import { useSyncViewStore } from '@/sync/engine/sync-view-store'
import type {
  Cmd,
  Ms,
  Off,
  PanelVisibility,
  RoomContext,
  RoomEntry,
  RoomFacts,
  RoomState,
  SyncEngine,
  SyncTransport,
} from '@/sync/engine/types'

/**
 * 싱크 결선(SPEC-FDH-233-sync-engine §3.1 `SyncController`).
 *
 * 연 방 목록(`subscribeRooms`)대로 방마다 엔진을 만들고 버린다. 포트 신호를 엔진 입력으로 옮기고 엔진이
 * 돌려준 명령을 실행한다. 패널 보임(`PanelVisibility`)이 바뀌면 모든 엔진에 `setPanelVisible`로 넣는다. 250ms 타이머 하나로 모든 엔진의 `tick`을 부르고, 지금 방의 화면 모델을
 * `useSyncViewStore`에 쓴다. 판단은 하지 않는다 — 판단 규칙은 엔진(ARCH §5.6)에 있다. 방장 보고는
 * 결과를 엔진에 넘기지 않는다(보고는 요청이 아니다, ARCH §5.1).
 */

/** 모든 엔진의 `tick` 간격(§3.1). */
export const TICK_MS = 250

export interface SyncControllerDeps {
  transport: SyncTransport
  room: RoomContext
  player: PlayerChannel
  /**
   * 골격 공통 요청 함수 — `get-sync`를 `GET /v1/rooms/{roomId}/sync`로, `get-title`을
   * `GET /v1/cowatch/titles/{cowatchTitleId}`로 부른다(§6).
   */
  apiFetch: typeof apiFetch
  /** 단조 시각(ms). 기본 `performance.now()`. */
  clock?: () => Ms
  /**
   * 패널 문서가 보이는가 — 바뀌면 모든 엔진에 `setPanelVisible`(통합 결정 2). 기본은 늘 보임(숨은 동안
   * 회차 열기를 미루지 않음). 실제 패널은 `panel-sync.ts`의 `panelVisibility`.
   */
  visibility?: PanelVisibility
}

const ALWAYS_VISIBLE: PanelVisibility = {
  isVisible: () => true,
  subscribe: () => () => undefined,
}

type ClosedReason = 'kicked' | 'ended'

interface RoomSlot {
  roomId: string
  engine: SyncEngine
  facts: RoomFacts
  /** `onRoomClosed`를 받았다. 판단·탭 명령이 멈췄고 탭 통로 구독을 풀었다. */
  closed: boolean
  /** 목록에서 빠졌지만 닫힘을 기다리며 지금 방으로 둔다(`holdUntilClosed`). */
  held: boolean
  disposed: boolean
  /** 탭 메시지·탭 준비 구독. 닫힐 때 먼저 푼다. */
  offPlayer: Off | null
  /** 연결·방 상태·동작 함수 구독. 엔진을 버릴 때 푼다. */
  offs: Off[]
}

/**
 * 방 상태 사본과 닫힘 이유(§3.4). 방 상태가 아직 없으면 방 상태 칸을 비운다 — 연결 값·방장 표시 null,
 * `amHost` 거짓, `hostVersion` 0, `hostOnline` 참, `hostAwaySince` null(§3.1).
 */
function factsOf(
  state: RoomState | null,
  closed: ClosedReason | null,
): RoomFacts {
  return {
    connection: state?.connection ?? null,
    amHost: state?.amHost ?? false,
    hostDisplay: state?.hostDisplay ?? null,
    hostVersion: state?.hostVersion ?? 0,
    hostOnline: state?.hostOnline ?? true,
    hostAwaySince: state?.hostAwaySince ?? null,
    closed,
  }
}

/** 결선을 띄운다. 돌려준 함수로 모든 엔진과 구독·타이머를 걷고 화면 모델을 비운다. */
export function startSyncController(deps: SyncControllerDeps): Off {
  const { transport, room } = deps
  const clock = deps.clock ?? (() => performance.now())
  const visibility = deps.visibility ?? ALWAYS_VISIBLE
  const bridge = createPlayerBridge(deps.player)
  const slots = new Map<string, RoomSlot>()
  /** 지금 방 — 목록의 `visible` 방, 또는 목록에서 빠졌지만 아직 보이는 방(`holdUntilClosed`). */
  let currentId: string | null = null
  let timer: ReturnType<typeof setInterval> | null = null
  /** 마지막으로 받은 연 방 목록의 방 ID. */
  let listed = new Set<string>()

  // ── 화면 모델 ──

  function publish(): void {
    const slot = currentId === null ? undefined : slots.get(currentId)
    useSyncViewStore.getState().setView(slot ? slot.engine.view(clock()) : null)
  }

  // ── 엔진 입력과 명령 ──

  /** 엔진 입력 하나를 그 순간의 시각으로 돌리고, 나온 명령을 실행한 뒤 지금 방이면 화면 모델을 고친다. */
  function run(slot: RoomSlot, step: (now: Ms) => Cmd[]): void {
    if (slot.disposed) return
    execute(slot, step(clock()))
    if (slot.roomId === currentId && !slot.disposed) publish()
  }

  /** 방장 보고 하나. 결과는 엔진에 넘기지 않는다(§3.1). */
  function send(slot: RoomSlot, cmd: Extract<Cmd, { to: 'server' }>): void {
    try {
      transport.send(slot.roomId, 'sync', cmd.body, transport.newRequestId())
    } catch (error) {
      // 형식·크기 위반은 부르는 쪽 결함이다(ext-connection §2) — 경고만 남긴다.
      console.warn('[sync] 보고를 보내지 못했습니다', error)
    }
  }

  function execute(slot: RoomSlot, cmds: Cmd[]): void {
    for (const cmd of cmds) {
      if (slot.disposed) return
      switch (cmd.to) {
        case 'tab':
          bridge.send(slot.roomId, cmd.msg)
          break
        case 'open-tab':
          bridge.openTab(slot.roomId, cmd.url)
          break
        case 'link':
          transport.reconnect()
          break
        case 'rest':
          if (cmd.op === 'get-sync') void fetchState(slot)
          else void fetchTitle(slot, cmd.cowatchTitleId)
          break
        case 'server':
          send(slot, cmd)
          break
      }
    }
  }

  /**
   * `GET …/sync` 한 번. 200이 아니거나 실패하면 다시 부르지 않고 다음 방송을 기다린다(§2 「상태
   * 받기」). 닫힘(`room-ended`·`kicked` 등)은 ext-room `onRoomClosed`가 맡는다(§8).
   */
  async function fetchState(slot: RoomSlot): Promise<void> {
    let body: unknown
    try {
      const response = await deps.apiFetch(
        'cowatch',
        `/v1/rooms/${encodeURIComponent(slot.roomId)}/sync`,
      )
      if (!response.ok) return
      body = await response.json()
    } catch {
      return
    }
    run(slot, (now) => receiveSyncResponse(slot.engine, body, now))
  }

  /**
   * `GET /v1/cowatch/titles/{cowatchTitleId}` 한 번(계약 6-1 「확장 회차 이동」). 200이 아니거나
   * 실패하거나 검사에 맞지 않으면 엔진에 `onTitle(null)`.
   */
  async function fetchTitle(
    slot: RoomSlot,
    cowatchTitleId: number,
  ): Promise<void> {
    let body: unknown = null
    try {
      const response = await deps.apiFetch(
        'cowatch',
        `/v1/cowatch/titles/${encodeURIComponent(String(cowatchTitleId))}`,
      )
      if (response.ok) body = await response.json()
    } catch {
      body = null
    }
    run(slot, (now) => receiveTitleResponse(slot.engine, body, now))
  }

  // ── 방마다 엔진 ──

  function createSlot(roomId: string, current: boolean): void {
    const now = clock()
    const facts = factsOf(room.getRoomState(roomId), null)
    const created = createSyncEngine({
      facts,
      current,
      panelVisible: visibility.isVisible(),
      now,
    })
    const { engine } = created
    const slot: RoomSlot = {
      roomId,
      engine,
      facts,
      closed: false,
      held: false,
      disposed: false,
      offPlayer: null,
      offs: [],
    }
    slots.set(roomId, slot)
    // 엔진을 만든 바로 이 동기 흐름에서 탭 통로를 구독한다(골격의 늦은 구독자 lost 1회).
    slot.offPlayer = bridge.attach(roomId, engine, (step) => run(slot, step))
    slot.offs.push(
      transport.onMessage(roomId, 'sync', (body) =>
        run(slot, (at) => receiveSyncBroadcast(engine, body, at)),
      ),
      transport.onRoomSnapshot(roomId, (event) =>
        run(slot, (at) => engine.onSnapshot(event, at)),
      ),
      room.subscribeRoomState(roomId, (state) => {
        slot.facts = factsOf(state, slot.facts.closed)
        run(slot, (at) => engine.onRoom(slot.facts, at))
      }),
      room.onRoomClosed(roomId, (reason) => closeSlot(slot, reason)),
      registerSyncActions(roomId, (action) =>
        run(slot, (at) => engine.act(action, at)),
      ),
    )
    execute(slot, created.cmds)
    startTimer()
  }

  /** 강퇴·종료(§2 「방 종료·강퇴」) — 판단·탭 명령·방장 보고를 멈추고 탭 통로 구독을 푼다. */
  function closeSlot(slot: RoomSlot, reason: ClosedReason): void {
    if (slot.closed || slot.disposed) return
    slot.closed = true
    slot.facts = { ...slot.facts, closed: reason }
    run(slot, (now) => slot.engine.onRoom(slot.facts, now))
    slot.offPlayer?.()
    slot.offPlayer = null
  }

  function disposeSlot(slot: RoomSlot): void {
    slot.disposed = true
    slot.offPlayer?.()
    slot.offPlayer = null
    for (const off of slot.offs) off()
    slot.offs = []
    slots.delete(slot.roomId)
    if (currentId === slot.roomId) currentId = null
    if (slots.size === 0) stopTimer()
  }

  // ── 연 방 목록 ──

  /**
   * 지금 방이 목록에서 빠졌는데 보이는 방이 따로 없으면 바로 버리지 않는다. 강퇴·종료면 ext-connection이
   * 목록 알림을 ext-room `onRoomClosed`보다 먼저 내기 때문이다(닫힌 줄은 구독하지 않는다). 그 흐름이
   * 끝날 때까지 닫힘이 오지 않으면 버리고, 오면 다른 방이 보이는 방이 될 때까지 지금 방으로 둔다 —
   * 그동안 싱크 바가 그 방의 마지막 화면(방 종료 윗줄·시청 완료)을 그린다(sync-bar §2 「연결 상태와
   * 닫힌 방」).
   */
  function holdUntilClosed(slot: RoomSlot): void {
    if (slot.closed) return
    slot.held = true
    queueMicrotask(() => {
      if (slot.disposed || slot.closed || listed.has(slot.roomId)) return
      disposeSlot(slot)
      publish()
    })
  }

  function applyRooms(entries: RoomEntry[]): void {
    const visible = entries.find((entry) => entry.visible)?.roomId ?? null
    listed = new Set(entries.map((entry) => entry.roomId))

    for (const slot of [...slots.values()]) {
      if (listed.has(slot.roomId)) {
        // 기다리는 사이 골격이 그 방 통로를 잊고(구독자 지움) 다시 열었을 수 있다 — 새로 만든다.
        if (slot.held && !slot.closed) disposeSlot(slot)
        continue
      }
      if (slot.roomId === currentId && visible === null) holdUntilClosed(slot)
      else disposeSlot(slot)
    }

    const previous = currentId === null ? undefined : slots.get(currentId)
    const kept =
      previous !== undefined && !listed.has(previous.roomId) ? previous : null
    const nextId = visible ?? kept?.roomId ?? null
    currentId = nextId
    if (previous && previous.roomId !== nextId) {
      run(previous, (now) => previous.engine.setCurrent(false, now))
    }

    for (const entry of entries) {
      if (!slots.has(entry.roomId)) {
        createSlot(entry.roomId, entry.roomId === nextId)
      } else if (entry.roomId === nextId && previous?.roomId !== nextId) {
        const slot = slots.get(entry.roomId)
        if (slot) run(slot, (now) => slot.engine.setCurrent(true, now))
      }
    }
    publish()
  }

  // ── 타이머 ──

  function tickAll(): void {
    for (const slot of [...slots.values()]) {
      run(slot, (now) => slot.engine.tick(now))
    }
  }

  function startTimer(): void {
    timer ??= setInterval(tickAll, TICK_MS)
  }

  function stopTimer(): void {
    if (timer !== null) clearInterval(timer)
    timer = null
  }

  // ── 시작 ──

  // 처음 목록은 지금 값으로 한 번 맞추고 그 뒤는 바뀔 때마다 — 구독 함수는 구독 순간 값을 주지 않는다.
  const offRooms = transport.subscribeRooms(applyRooms)
  applyRooms(transport.getRooms())
  // 패널 보임은 패널 하나의 값이라 모든 엔진에 같이 넣는다. 엔진은 만들 때 그 순간 값을 받는다.
  const offVisibility = visibility.subscribe((visible) => {
    for (const slot of [...slots.values()]) {
      run(slot, (now) => slot.engine.setPanelVisible(visible, now))
    }
  })

  return () => {
    offRooms()
    offVisibility()
    for (const slot of [...slots.values()]) disposeSlot(slot)
    stopTimer()
    currentId = null
    useSyncViewStore.getState().setView(null)
  }
}
