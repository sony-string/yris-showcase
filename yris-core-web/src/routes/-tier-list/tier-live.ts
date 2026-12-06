import type {
  Lane,
  TierBoardSnapshot,
  TierMoveEvent,
} from '@/schemas/tier-list'
import {
  applyMove,
  isOwnMove,
  mergePositions,
  positionsFromSnapshot,
  type PendingMove,
  type Positions,
} from './tier-board-state'

/**
 * 티어표 실시간 상태(SPEC-FDH-392-board-web §2 「실시간 반영」) — 리듀서라 시각은 액션이 싣는다.
 *
 * 스냅샷 조회 결과가 서버 데이터의 원천이고, 여기는 그 위에 겹치는 값(이벤트로 바뀐 배치·대기·드래그 표시·보는
 * 사람 수)만 든다. 액션이 스냅샷을 실어 오면 지금 배치에 먼저 합친다.
 */

/** 다른 사람 드래그 표시와 내 대기가 갱신 없이 남는 시간. */
export const LIVE_EXPIRY_MS = 5000

export type LiveStatus = 'connecting' | 'connected' | 'disconnected'

export interface DragMark {
  itemId: number
  by: string | null
  at: number
}

export interface LastMove {
  itemId: number
  lane: Lane
  by: string | null
  at: number
}

/** 다른 사람의 이동 — 화면 위 알림이 읽는다. seq가 이동마다 달라 같은 작품을 연달아 옮겨도 갈린다. */
export interface RemoteMove {
  itemId: number
  lane: Lane
  by: string | null
  seq: number
}

export interface LiveState {
  /** 마지막으로 합친 스냅샷 — 조회 캐시가 새 값을 주면 다시 합친다. */
  source: TierBoardSnapshot
  epoch: string
  positions: Positions
  pending: ReadonlyMap<number, PendingMove>
  /** 연결(sid)마다 하나. */
  drags: ReadonlyMap<string, DragMark>
  /** 첫 `viewers` 전에는 null — 화면은 스냅샷 값을 쓴다. */
  viewerCount: number | null
  status: LiveStatus
  lastMove: LastMove | null
  remoteMove: RemoteMove | null
  /** 다른 사람의 이동으로 자리가 바뀐 작품 — 미끄러뜨린다. seq가 같은 작품의 연속 이동을 가른다. */
  slide: { itemId: number; seq: number } | null
  /** 스냅샷을 다시 받을 때마다 하나 오른다(연결·epoch 변경·대기 초과). */
  resync: number
}

export type LiveAction = { snapshot?: TierBoardSnapshot } & (
  | { type: 'status'; status: LiveStatus }
  | { type: 'move'; event: TierMoveEvent; at: number }
  | {
      type: 'drag'
      sid: string
      itemId: number | null
      by: string | null
      at: number
    }
  | { type: 'viewers'; count: number }
  | { type: 'sent'; itemId: number; lane: Lane; key: string | null; at: number }
  | { type: 'rejected'; itemId: number }
  | { type: 'expire'; at: number }
)

export function initialLiveState(snapshot: TierBoardSnapshot): LiveState {
  return {
    source: snapshot,
    epoch: snapshot.epoch,
    positions: positionsFromSnapshot(snapshot),
    pending: new Map(),
    drags: new Map(),
    viewerCount: null,
    status: 'connecting',
    lastMove: null,
    remoteMove: null,
    slide: null,
    resync: 0,
  }
}

/** 스냅샷 합치기 — epoch가 바뀌었으면 대기도 버린다(서버가 상태를 새로 올렸다). */
export function ingestSnapshot(
  state: LiveState,
  snapshot: TierBoardSnapshot,
): LiveState {
  if (snapshot === state.source) return state
  const isNewEpoch = snapshot.epoch !== state.epoch
  return {
    ...state,
    source: snapshot,
    epoch: snapshot.epoch,
    positions: mergePositions(state.positions, state.epoch, snapshot),
    pending: isNewEpoch ? new Map() : state.pending,
  }
}

function without<K, V>(map: ReadonlyMap<K, V>, key: K): ReadonlyMap<K, V> {
  if (!map.has(key)) return map
  const next = new Map(map)
  next.delete(key)
  return next
}

function handleMove(
  state: LiveState,
  event: TierMoveEvent,
  at: number,
): LiveState {
  if (event.epoch !== state.epoch) return { ...state, resync: state.resync + 1 }
  const sent = state.pending.get(event.itemId)
  const isOwn = sent !== undefined && isOwnMove(sent, event)
  const pending = isOwn ? without(state.pending, event.itemId) : state.pending
  const positions = applyMove(state.positions, event)
  // 이미 반영된 이동(다시 받은 스냅샷에 들어 있던 내 이동 등)이어도 내 대기는 걷는다.
  if (positions === state.positions) {
    return pending === state.pending ? state : { ...state, pending }
  }
  const drags = new Map(
    [...state.drags].filter(([, mark]) => mark.itemId !== event.itemId),
  )
  return {
    ...state,
    positions,
    pending,
    drags,
    lastMove: {
      itemId: event.itemId,
      lane: event.tier,
      by: event.by ?? null,
      at,
    },
    remoteMove: isOwn
      ? state.remoteMove
      : {
          itemId: event.itemId,
          lane: event.tier,
          by: event.by ?? null,
          seq: event.seq,
        },
    slide: isOwn ? state.slide : { itemId: event.itemId, seq: event.seq },
  }
}

function expire(state: LiveState, at: number): LiveState {
  const isFresh = (since: number) => at - since < LIVE_EXPIRY_MS
  const drags = new Map([...state.drags].filter(([, m]) => isFresh(m.at)))
  const pending = new Map(
    [...state.pending].filter(([, p]) => isFresh(p.sentAt)),
  )
  const hasExpiredPending = pending.size !== state.pending.size
  return {
    ...state,
    drags: drags.size === state.drags.size ? state.drags : drags,
    pending: hasExpiredPending ? pending : state.pending,
    // 응답이 없던 이동은 서버에 반영됐을 수도 있다 — 되돌리기만 하지 않고 스냅샷을 다시 받는다.
    resync: hasExpiredPending ? state.resync + 1 : state.resync,
  }
}

export function liveReducer(current: LiveState, action: LiveAction): LiveState {
  const state =
    action.snapshot === undefined
      ? current
      : ingestSnapshot(current, action.snapshot)
  switch (action.type) {
    case 'status':
      return {
        ...state,
        status: action.status,
        // 연결(재연결 포함)될 때마다 스냅샷부터 다시 받는다 — 끊긴 사이의 이동을 놓쳤을 수 있다.
        resync: action.status === 'connected' ? state.resync + 1 : state.resync,
      }
    case 'move':
      return handleMove(state, action.event, action.at)
    case 'drag': {
      const drags = new Map(state.drags)
      if (action.itemId === null) drags.delete(action.sid)
      else
        drags.set(action.sid, {
          itemId: action.itemId,
          by: action.by,
          at: action.at,
        })
      return { ...state, drags }
    }
    case 'viewers':
      return { ...state, viewerCount: action.count }
    case 'sent': {
      const pending = new Map(state.pending)
      pending.set(action.itemId, {
        lane: action.lane,
        key: action.key,
        sentAt: action.at,
      })
      return { ...state, pending }
    }
    case 'rejected':
      return { ...state, pending: without(state.pending, action.itemId) }
    case 'expire':
      return expire(state, action.at)
  }
}

/** 다음에 무언가 만료되는 시각 — 없으면 null. */
export function nextExpiryAt(state: LiveState): number | null {
  const times = [
    ...[...state.drags.values()].map((mark) => mark.at),
    ...[...state.pending.values()].map((move) => move.sentAt),
  ]
  return times.length === 0 ? null : Math.min(...times) + LIVE_EXPIRY_MS
}

/** 작품마다 지금 끌고 있는 다른 사람의 이름(가장 최근 표시). */
export function dragMarksByItem(
  state: LiveState,
): ReadonlyMap<number, string | null> {
  const marks = new Map<number, DragMark>()
  for (const mark of state.drags.values()) {
    const known = marks.get(mark.itemId)
    if (known === undefined || known.at <= mark.at) marks.set(mark.itemId, mark)
  }
  return new Map([...marks].map(([itemId, mark]) => [itemId, mark.by]))
}
