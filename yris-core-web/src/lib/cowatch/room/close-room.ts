import { emptyRecord, patchState } from '@/lib/cowatch/room/apply'
import { closeMemberList } from '@/lib/cowatch/room/panel-ui'
import {
  clearHostGap,
  clearNameRefetch,
  runtime,
} from '@/lib/cowatch/room/runtime'
import type { Off } from '@/lib/cowatch/realtime/types'
import { useOpenRoomsStore } from '@/stores/open-rooms-store'
import { useRoomStateStore } from '@/stores/room-state-store'

/**
 * 방 닫기(SPEC-FDH-234-ext-room §5.2 · LD-14) — 강퇴·종료·패널 입장 거절이 모두 이 한 길을 탄다.
 * 방 상태를 바꾸는 공개 함수는 이것 하나다(SD-23).
 *
 * 웹에는 넷플릭스 탭과 백그라운드가 없어 확장의 떼기·짝 지우기(`detachAndForget` — `player/detach`·
 * `room/forget`)를 뺐다(SPEC-FDH-344-chat-web §3.1).
 */

/** 그 방이 닫히면 한 번 부른다(233 싱크가 그 방 탭 명령을 멈춘다). */
export function onRoomClosed(
  roomId: string,
  cb: (reason: 'kicked' | 'ended') => void,
): Off {
  const listeners = runtime.closedListeners.get(roomId) ?? new Set()
  listeners.add(cb)
  runtime.closedListeners.set(roomId, listeners)
  return () => {
    runtime.closedListeners.get(roomId)?.delete(cb)
  }
}

/** §5.2 순서로 방을 닫는다. 이미 닫힌 방이면 아무것도 하지 않는다. */
export function closeRoom(roomId: string, reason: 'kicked' | 'ended'): void {
  if (runtime.closed.has(roomId)) return
  runtime.closed.add(roomId)
  clearHostGap(roomId)
  clearNameRefetch(roomId)

  // 1. 방 상태 — 스냅샷 전이면 방 ID·연결 값만 채운 상태를 만든다.
  const roomStore = useRoomStateStore.getState()
  const record =
    roomStore.rooms[roomId] ??
    emptyRecord(roomId, runtime.realtime?.getRoomConnection(roomId) ?? null)
  const closedPatch = reason === 'kicked' ? { kicked: true } : { ended: true }
  roomStore.putRecord(roomId, {
    ...record,
    state: patchState(record.state, closedPatch),
  })

  // 2. 닫힘 구독자
  for (const cb of [...(runtime.closedListeners.get(roomId) ?? [])]) {
    cb(reason)
  }

  // 5. 보이는 방이면 닫힘 표시(P29·P30), 아니면 안내 없이 뺀다(LD-14).
  const openRooms = useOpenRoomsStore.getState()
  const row = openRooms.rooms.find((room) => room.roomId === roomId)
  const visible = openRooms.rooms[0]?.roomId === roomId
  if (row) {
    // 스냅샷 없이 끝난 보이는 방은 P30을 그릴 틀이 없다 — 빼고 안내는 ext-handoff가 한다.
    const keepAsClosed = visible && !(reason === 'ended' && !row.snapshot)
    if (keepAsClosed) openRooms.markClosed(roomId, reason)
    else openRooms.remove(roomId)
  }

  // 6. 보이는 방이면 열린 판·확인 창을 닫는다.
  if (visible) closeMemberList()
}
