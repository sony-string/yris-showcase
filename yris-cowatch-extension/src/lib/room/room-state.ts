import { createElement, useMemo, useSyncExternalStore } from 'react'
import type { ReactNode } from 'react'
import { RoomBanner } from '@/components/room/RoomBanner'
import { onAccountChange, subscribeAccount } from '@/lib/account'
import {
  applyHostChanged,
  applySnapshot,
  applyViewerCount,
  patchState,
  removeMember,
  withMyUid,
} from '@/lib/room/apply'
import {
  closeRoom,
  detachAndForget,
  detachPlayer,
  onRoomClosed,
} from '@/lib/room/close-room'
import { closeMemberList, toggleMemberList } from '@/lib/room/panel-ui'
import type { RoomRealtime } from '@/lib/room/ports'
import {
  clearHostGap,
  clearNameRefetch,
  newTrackedRoom,
  runtime,
  scheduleNameRefetch,
  settleHostGap,
  startHostGap,
} from '@/lib/room/runtime'
import type { Off, RoomConnection } from '@/realtime/types'
import { hasIdentity } from '@/schemas/account'
import { roomEventSchema, roomStateSnapshotSchema } from '@/schemas/room-events'
import { useOpenRoomsStore } from '@/stores/open-rooms-store'
import { useRoomStateStore } from '@/stores/room-state-store'

/**
 * 패널 방 상태(SPEC-FDH-234-ext-room §2·§3.3 · ARCH §5.8 · SD-23).
 *
 * 방마다 방장·내가 방장인지·종료·강퇴·시작 회차·연결 값을 한 곳에서 든다. 싱크(FDH-233)와
 * 채팅(FDH-237)은 이 파일의 읽기 함수만 쓰고, 방 상태를 바꾸는 공개 함수는 `closeRoom` 하나다.
 */

/** 방장 닉네임과 식별 코드. 코드는 `#` 없는 6자리. */
export type HostDisplay = {
  nickname: string | null
  nicknameCode: string | null
}

/** 방 상태 — 바뀔 때마다 새 객체다. */
export type RoomState = {
  roomId: string
  hostUserId: string | null
  hostVersion: number
  hostDisplay: HostDisplay | null
  amHost: boolean
  ended: boolean
  kicked: boolean
  /** 스냅샷 `episodeRange.start.cowatchEpisodeId`. */
  startEpisodeId: number | null
  connection: RoomConnection | null
  /** 방장이 참여자 목록(접속 중)에 있음. 목록을 모르면 참(§3.3 방장 접속 칸, FDH-233 SD-31). */
  hostOnline: boolean
  /** 방장이 나간 변화분을 적용한 `performance.now()`. 모르면 `null`. */
  hostAwaySince: number | null
  /**
   * 곧 끝남 마감 시각 — 확장으로 보는 회원이 0명이라 방이 끝나기를 기다리는 동안만 있다. 비회원에게 곧 끝남
   * 안내를 보인다.
   */
  closingAt: string | null
  /** `room.ended`의 종료 사유 — 받은 적 없으면 null. */
  endReason: string | null
}

export { closeRoom, onRoomClosed }

const roomStore = () => useRoomStateStore.getState()

export function getRoomState(roomId: string): RoomState | null {
  return roomStore().rooms[roomId]?.state ?? null
}

/** 그 방 상태의 칸이 하나라도 바뀌면 한 번 부른다. 칸이 그대로면 부르지 않는다. */
export function subscribeRoomState(
  roomId: string,
  cb: (state: RoomState) => void,
): Off {
  let last = getRoomState(roomId)
  return useRoomStateStore.subscribe((store) => {
    const next = store.rooms[roomId]?.state ?? null
    if (next === last) return
    last = next
    if (next) cb(next)
  })
}

export function useRoomState(roomId: string): RoomState | null {
  return useSyncExternalStore(useRoomStateStore.subscribe, () =>
    getRoomState(roomId),
  )
}

/**
 * P01을 조립하는 쪽(ext-handoff `RoomScreen`)이 `RoomFrame`에 펼쳐 넣는 값. `banner`에는 P30 띠와
 * 목록 판이 들어가고, 방이 강퇴·종료로 닫히면 `onViewerCountClick`이 없다(인원 수는 글자만).
 */
export function useRoomFrameProps(roomId: string): {
  banner?: ReactNode
  onViewerCountClick?: () => void
} {
  const closed = useOpenRoomsStore(
    (store) =>
      store.rooms.find((room) => room.roomId === roomId)?.closed ?? null,
  )
  const state = useRoomState(roomId)
  const listOpen = useRoomStateStore((store) => store.listOpen)
  const isEnded = closed === 'ended' || state?.ended === true
  const isClosed = closed !== null || state?.kicked === true || isEnded
  const hasBanner = isEnded || (listOpen && !isClosed)

  return useMemo(
    () => ({
      ...(hasBanner ? { banner: createElement(RoomBanner, { roomId }) } : {}),
      ...(isClosed ? {} : { onViewerCountClick: toggleMemberList }),
    }),
    [hasBanner, isClosed, roomId],
  )
}

// ── 적용 ────────────────────────────────────────────────────────────────

function putState(roomId: string, patch: Parameters<typeof patchState>[1]) {
  const record = roomStore().rooms[roomId]
  if (!record) return
  const state = patchState(record.state, patch)
  if (state !== record.state)
    roomStore().putRecord(roomId, { ...record, state })
}

/** §5.1 — 입장 스냅샷(`setSnapshot`)과 `onRoomSnapshot`이 같은 규칙을 탄다. */
function handleSnapshot(roomId: string, raw: unknown): void {
  if (runtime.closed.has(roomId)) return
  const parsed = roomStateSnapshotSchema.safeParse(raw)
  if (!parsed.success) {
    console.warn('[ext-room] 모양이 틀린 방 스냅샷을 버린다', parsed.error)
    return
  }
  const snapshot = parsed.data
  const record = roomStore().rooms[roomId] ?? null
  roomStore().putRecord(
    roomId,
    applySnapshot(record, snapshot, {
      myUid: runtime.myUid,
      connection: runtime.realtime?.getRoomConnection(roomId) ?? null,
      now: performance.now(),
    }),
  )
  settleHostGap(roomId, snapshot.hostVersion)
  if (snapshot.status === 'ENDED') closeRoom(roomId, 'ended')
  scheduleNameRefetch(roomId)
}

/** §2 「방장」·「참여자 목록」 — 닫힘 신호는 `onRoomGone` 하나라 여기선 닫지 않는다. */
function handleRoomEvent(roomId: string, body: unknown): void {
  if (runtime.closed.has(roomId)) return
  const parsed = roomEventSchema.safeParse(body)
  if (!parsed.success) {
    console.warn('[ext-room] 모양이 틀린 방 알림을 버린다', parsed.error)
    return
  }
  const event = parsed.data
  const record = roomStore().rooms[roomId]
  switch (event.type) {
    case 'room.viewer-count': {
      if (!record) {
        runtime.realtime?.requestSnapshot(roomId)
        return
      }
      const result = applyViewerCount(
        record,
        event.payload,
        runtime.myUid,
        performance.now(),
      )
      if (result.kind === 'gap') runtime.realtime?.requestSnapshot(roomId)
      if (result.kind !== 'applied') return
      roomStore().putRecord(roomId, result.record)
      settleHostGap(roomId, event.payload.hostVersion)
      scheduleNameRefetch(roomId)
      return
    }
    case 'room.host-changed': {
      if (!record) return
      const next = applyHostChanged(record, event.payload, runtime.myUid)
      if (next === record) return
      roomStore().putRecord(roomId, next)
      startHostGap(roomId, event.payload.hostVersion)
      return
    }
    case 'room.member-kicked': {
      // 대상이 나면 ext-connection이 `onRoomGone`을 낸다.
      if (!record || event.payload.userId === runtime.myUid) return
      roomStore().putRecord(roomId, removeMember(record, event.payload.userId))
      return
    }
    case 'room.ended':
      // 닫기는 `onRoomGone`이 한다 — 연결은 이 알림을 먼저 나눠 주므로 사유를 여기서 남긴다.
      putState(roomId, { endReason: event.payload.reason, closingAt: null })
      return
    default:
      return
  }
}

// ── 연 방 목록 따라가기 ─────────────────────────────────────────────────

function attachRoom(roomId: string): void {
  runtime.closed.delete(roomId)
  const realtime = runtime.realtime
  const offs: Off[] = realtime
    ? [
        realtime.onMessage(roomId, 'room', (body) =>
          handleRoomEvent(roomId, body),
        ),
        realtime.onRoomSnapshot(roomId, (event) => {
          // 다시 받기 실패는 null로 온다 — 상태를 그대로 둔다.
          if (event.snapshot !== null) handleSnapshot(roomId, event.snapshot)
        }),
        realtime.onRoomGone(roomId, (event) => closeRoom(roomId, event.reason)),
        realtime.subscribeRoomConnection(roomId, (connection) =>
          putState(roomId, { connection }),
        ),
      ]
    : []
  runtime.tracked.set(roomId, newTrackedRoom(offs))
}

/**
 * 목록에서 빠짐(밀려남·`remove`·`clear`) — 닫히지 않은 방이면 떼고 짝을 지운다. 같은 사람의 회원 ↔ 비회원
 * 바뀜으로 빠지면 떼기만 하고 짝은 둔다(웹에서 다시 참여하면 같은 탭에 잇는다). 안내는 없다.
 */
function detachRoom(roomId: string): void {
  const tracked = runtime.tracked.get(roomId)
  clearHostGap(roomId)
  clearNameRefetch(roomId)
  for (const off of tracked?.offs ?? []) off()
  runtime.tracked.delete(roomId)
  if (!runtime.closed.has(roomId)) {
    if (runtime.keepPairs.delete(roomId)) detachPlayer(roomId)
    else detachAndForget(roomId)
  }
  runtime.closed.delete(roomId)
  roomStore().deleteRecord(roomId)
}

/** 한 번 훑기 — 목록 쪽 부기를 먼저 고치고, 다른 저장소를 바꾸는 일은 돌려준다. */
function syncPass(): (() => void)[] {
  const effects: (() => void)[] = []
  const rooms = useOpenRoomsStore.getState().rooms
  const roomIds = new Set(rooms.map((room) => room.roomId))

  for (const roomId of [...runtime.tracked.keys()]) {
    if (!roomIds.has(roomId)) detachRoom(roomId)
  }
  for (const room of rooms) {
    if (!runtime.tracked.has(room.roomId)) attachRoom(room.roomId)
    const tracked = runtime.tracked.get(room.roomId)
    if (tracked && room.snapshot && room.snapshot !== tracked.lastSnapshot) {
      tracked.lastSnapshot = room.snapshot
      const snapshot = room.snapshot
      effects.push(() => handleSnapshot(room.roomId, snapshot))
    }
  }

  const visible = rooms[0]?.roomId ?? null
  if (visible !== runtime.lastVisible) {
    const previous = runtime.lastVisible
    runtime.lastVisible = visible
    effects.push(closeMemberList)
    // 닫힌 채 보이던 방이 가려지면 뺀다. P29·P30은 보이는 방에만 그린다(SD-22).
    const previousRow = rooms.find((room) => room.roomId === previous)
    if (previous !== null && previousRow?.closed) {
      effects.push(() => useOpenRoomsStore.getState().remove(previous))
    }
  }
  return effects
}

let syncing = false
let syncAgain = false

/** 연 방 목록이 바뀔 때마다 — 고치는 중에 또 바뀌면 끝난 뒤 한 번 더 훑는다. */
function syncRooms(): void {
  if (syncing) {
    syncAgain = true
    return
  }
  syncing = true
  try {
    do {
      syncAgain = false
      for (const effect of syncPass()) effect()
    } while (syncAgain)
  } finally {
    syncing = false
  }
}

/**
 * 요청 중이 아닌 확인 창이 열린 채 `amHost`가 거짓이 되거나 대상이 목록에서 빠지거나 방이
 * 닫히면 요청 없이 닫는다(§2 「내보내기」).
 */
function reconcileKickDialog(): void {
  const { kickDialog, rooms } = roomStore()
  if (kickDialog === null || kickDialog.status === 'pending') return
  const record = rooms[kickDialog.roomId]
  const isStillKickable =
    record !== undefined &&
    record.state.amHost &&
    !runtime.closed.has(kickDialog.roomId) &&
    (record.members ?? []).some((member) => member.userId === kickDialog.userId)
  if (!isStillKickable) roomStore().setKickDialog(null)
}

/** 패널 시작 때 1회. 돌려준 함수로 구독을 모두 걷는다. */
export function startRoomModule(realtime: RoomRealtime): Off {
  runtime.stop?.()
  runtime.realtime = realtime

  const offAccount = subscribeAccount((account) => {
    // 재발급 일시 실패는 방장 여부를 바꾸지 않는다 — 직전 uid로 계속 계산한다(§2 · 케이스 74·75).
    if (account.state === 'unreachable') return
    const myUid = hasIdentity(account.state) ? account.uid : null
    if (myUid === runtime.myUid) return
    runtime.myUid = myUid
    for (const [roomId, record] of Object.entries(roomStore().rooms)) {
      roomStore().putRecord(roomId, withMyUid(record, myUid))
    }
  })
  // 다른 계정 — 방 상태와 목록을 지운다. 연 방 목록은 골격이 이어서 비운다. 같은 사람의 회원 ↔ 비회원
  // 바뀜이면 그때 빠질 방들의 짝을 남긴다.
  const offAccountChange = onAccountChange((_next, _prev, { keepsPair }) => {
    runtime.keepPairs = keepsPair ? new Set(runtime.tracked.keys()) : new Set()
    for (const [roomId, tracked] of runtime.tracked) {
      clearHostGap(roomId)
      clearNameRefetch(roomId)
      tracked.lastSnapshot = null
    }
    closeMemberList()
    roomStore().clearRecords()
  })
  const offRooms = useOpenRoomsStore.subscribe((state, previous) => {
    if (state.rooms !== previous.rooms) syncRooms()
  })
  const offDialog = useRoomStateStore.subscribe((state, previous) => {
    if (
      state.rooms !== previous.rooms ||
      state.kickDialog !== previous.kickDialog
    ) {
      reconcileKickDialog()
    }
  })
  syncRooms()

  const stop = () => {
    offAccount()
    offAccountChange()
    offRooms()
    offDialog()
    for (const [roomId, tracked] of runtime.tracked) {
      clearHostGap(roomId)
      clearNameRefetch(roomId)
      for (const off of tracked.offs) off()
    }
    runtime.tracked.clear()
    runtime.lastVisible = null
    runtime.realtime = null
    if (runtime.stop === stop) runtime.stop = null
  }
  runtime.stop = stop
  return stop
}
