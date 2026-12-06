import { resetPanelUi } from '@/lib/room/panel-ui'
import type { RoomRealtime } from '@/lib/room/ports'
import type { Off } from '@/realtime/types'
import type { Member } from '@/schemas/room-events'
import type { RoomSnapshot } from '@/schemas/room-snapshot'
import {
  resetRoomStateStore,
  useRoomStateStore,
} from '@/stores/room-state-store'

/**
 * ext-room 모듈 안쪽 상태(SPEC-FDH-234-ext-room §5) — 공개 함수 밖에서는 쓰지 않는다.
 *
 * 저장소(Zustand)에 두지 않는 것만 여기 둔다: 받은 실시간 신호, 방마다의 구독·방장 틈 타이머·이름
 * 다시 받기, 닫힌 방 표시, `onRoomClosed` 구독자.
 */

/** 방장 변경 뒤 변화분을 내는 상한(계약 4-4). */
export const HOST_GAP_MS = 2_000

/** 이름 없는 줄을 본 뒤 방 정보를 다시 받기까지(SPEC §2 「참여자 목록」 · SD-30). */
export const NAME_REFETCH_MS = 5_000

export interface TrackedRoom {
  /** 실시간 구독 넷(알림·스냅샷·닫힘·연결 값). */
  offs: Off[]
  /** 연 방 목록 줄에서 마지막으로 본 스냅샷 — 바뀔 때만 적용한다. */
  lastSnapshot: RoomSnapshot | null
  hostGap: { hostVersion: number; timer: ReturnType<typeof setTimeout> } | null
  /** 이름 다시 받기(SD-30) — 기다리는 타이머와 다시 받기를 건 `userId`. */
  nameRefetch: {
    timer: ReturnType<typeof setTimeout> | null
    tried: Set<string>
  }
}

/** 연 방 목록에 들어온 방의 처음 기록. */
export function newTrackedRoom(offs: Off[]): TrackedRoom {
  return {
    offs,
    lastSnapshot: null,
    hostGap: null,
    nameRefetch: { timer: null, tried: new Set() },
  }
}

type ClosedListener = (reason: 'kicked' | 'ended') => void

export const runtime = {
  realtime: null as RoomRealtime | null,
  /** 로그인한 내 uid. 로그인이 아니면 `null`. */
  myUid: null as string | null,
  /** 연 방 목록에 있는 방. */
  tracked: new Map<string, TrackedRoom>(),
  /** 강퇴·종료로 닫은 방 — 목록에서 빠질 때까지 둔다. 계정이 바뀌어 방 상태를 지워도 남는다. */
  closed: new Set<string>(),
  closedListeners: new Map<string, Set<ClosedListener>>(),
  /** 마지막으로 본 보이는 방(목록 맨 앞 줄). */
  lastVisible: null as string | null,
  /**
   * 같은 사람의 회원 ↔ 비회원 바뀜으로 목록에서 빠질 방 — 떼기만 하고 짝은 지우지 않는다. 계정 바뀜 때
   * 채우고, 이어서 비워진 목록이 방을 뗄 때 하나씩 걷는다.
   */
  keepPairs: new Set<string>(),
  /** 떠 있는 모듈을 걷는 함수. */
  stop: null as Off | null,
}

export function clearHostGap(roomId: string): void {
  const room = runtime.tracked.get(roomId)
  if (!room?.hostGap) return
  clearTimeout(room.hostGap.timer)
  room.hostGap = null
}

/** `room.host-changed`를 적용했다 — 2초 안에 그 순번 이상을 적용하지 못하면 다시 받는다. */
export function startHostGap(roomId: string, hostVersion: number): void {
  const room = runtime.tracked.get(roomId)
  if (!room) return
  clearHostGap(roomId)
  const timer = setTimeout(() => {
    room.hostGap = null
    if (runtime.closed.has(roomId)) return
    runtime.realtime?.requestSnapshot(roomId)
  }, HOST_GAP_MS)
  room.hostGap = { hostVersion, timer }
}

/** 변화분·스냅샷을 적용했다 — 그 `hostVersion`이 기다리던 순번 이상이면 타이머를 걷는다. */
export function settleHostGap(roomId: string, hostVersion: number | null) {
  const gap = runtime.tracked.get(roomId)?.hostGap
  if (gap && hostVersion !== null && hostVersion >= gap.hostVersion) {
    clearHostGap(roomId)
  }
}

/** 기다리던 이름 다시 받기를 걷고 건 사람 기록을 지운다. */
export function clearNameRefetch(roomId: string): void {
  const refetch = runtime.tracked.get(roomId)?.nameRefetch
  if (!refetch) return
  if (refetch.timer !== null) clearTimeout(refetch.timer)
  refetch.timer = null
  refetch.tried.clear()
}

function unnamedIds(members: readonly Member[] | null | undefined) {
  return new Set(
    (members ?? [])
      .filter((member) => member.nickname === null)
      .map((member) => member.userId),
  )
}

/**
 * 스냅샷·변화분을 적용했다 — 목록에 이름 없는 줄이 있고 그 사람에게 다시 받기를 건 적이 없으면
 * 5초 뒤 한 번 다시 받는다(SD-30). 방마다 기다리는 다시 받기는 하나다. 이름이 채워졌거나 목록에서
 * 빠진 사람은 건 기록을 지운다.
 */
export function scheduleNameRefetch(roomId: string): void {
  const room = runtime.tracked.get(roomId)
  if (!room || runtime.closed.has(roomId)) return
  const members = useRoomStateStore.getState().rooms[roomId]?.members
  if (!members) return
  const refetch = room.nameRefetch
  const unnamed = unnamedIds(members)
  for (const userId of [...refetch.tried]) {
    if (!unnamed.has(userId)) refetch.tried.delete(userId)
  }
  if (refetch.timer !== null) return
  if (![...unnamed].some((userId) => !refetch.tried.has(userId))) return
  refetch.timer = setTimeout(() => {
    refetch.timer = null
    if (runtime.closed.has(roomId)) return
    const now = unnamedIds(useRoomStateStore.getState().rooms[roomId]?.members)
    if (now.size === 0) return
    for (const userId of now) refetch.tried.add(userId)
    runtime.realtime?.requestSnapshot(roomId)
  }, NAME_REFETCH_MS)
}

/** 시험용 — 떠 있는 모듈을 걷고 모듈 상태와 저장소를 처음으로 되돌린다. */
export function resetRoomRuntime(): void {
  runtime.stop?.()
  for (const roomId of runtime.tracked.keys()) {
    clearHostGap(roomId)
    clearNameRefetch(roomId)
  }
  runtime.realtime = null
  runtime.myUid = null
  runtime.tracked.clear()
  runtime.closed.clear()
  runtime.closedListeners.clear()
  runtime.lastVisible = null
  runtime.keepPairs.clear()
  runtime.stop = null
  resetRoomStateStore()
  resetPanelUi()
}
