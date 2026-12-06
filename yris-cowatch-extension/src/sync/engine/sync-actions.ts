import type { SyncAction } from '@/sync/engine/types'

/**
 * 싱크 바가 부르는 동작 함수(SPEC-FDH-233-sync-engine §3.1·§3.5 `syncActions(roomId)`).
 *
 * 함수 이름은 `SyncAction`의 `a` 값과 같다. 함수는 부르는 순간 그 방에 등록된 받는 쪽을 찾아
 * `SyncAction` 하나를 넘긴다. 받는 쪽은 결선(SyncController)이 방마다 하나 등록하고, 엔진
 * `act(a, now)`와 돌려받은 명령 실행을 감싼다. 받는 쪽이 없으면 아무 일도 하지 않는다.
 * 싱크 바 컴포넌트 시험은 `registerSyncActions`로 가짜 받는 쪽을 넣는다(sync-bar §1 시험 층 C).
 */

export interface SyncActions {
  resync(): void
  openRoomEpisode(): void
  reconnect(): void
  nextEpisode(): void
}

/** 방 하나의 동작을 받는 쪽. */
export type SyncActionHandler = (action: SyncAction) => void

const handlers = new Map<string, SyncActionHandler>()
const actionsByRoom = new Map<string, SyncActions>()

/**
 * 그 방의 받는 쪽을 둔다. 같은 방에 다시 두면 새것이 이긴다. 돌려준 함수는 자기가 둔 것일
 * 때만 뺀다(늦게 부른 옛 해제가 새 받는 쪽을 지우지 않게).
 */
export function registerSyncActions(
  roomId: string,
  handler: SyncActionHandler,
): () => void {
  handlers.set(roomId, handler)
  return () => {
    if (handlers.get(roomId) === handler) handlers.delete(roomId)
  }
}

function dispatch(roomId: string, action: SyncAction): void {
  handlers.get(roomId)?.(action)
}

/** 그 방의 동작 묶음. 같은 방이면 같은 객체를 준다. */
export function syncActions(roomId: string): SyncActions {
  const cached = actionsByRoom.get(roomId)
  if (cached) return cached
  const actions: SyncActions = {
    resync: () => dispatch(roomId, { a: 'resync' }),
    openRoomEpisode: () => dispatch(roomId, { a: 'openRoomEpisode' }),
    reconnect: () => dispatch(roomId, { a: 'reconnect' }),
    nextEpisode: () => dispatch(roomId, { a: 'nextEpisode' }),
  }
  actionsByRoom.set(roomId, actions)
  return actions
}

/** 시험용 — 등록한 받는 쪽을 모두 뺀다. */
export function resetSyncActions(): void {
  handlers.clear()
}
