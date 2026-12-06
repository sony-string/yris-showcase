import { browser } from 'wxt/browser'
import { playerChannel } from '@/lib/player-channel'
import { emptyRecord, patchState } from '@/lib/room/apply'
import { closeMemberList } from '@/lib/room/panel-ui'
import { clearHostGap, clearNameRefetch, runtime } from '@/lib/room/runtime'
import type { Off } from '@/realtime/types'
import { useOpenRoomsStore } from '@/stores/open-rooms-store'
import { useRoomStateStore } from '@/stores/room-state-store'

/**
 * 방 닫기(SPEC-FDH-234-ext-room §5.2 · LD-14) — 강퇴·종료·패널 입장 거절이 모두 이 한 길을 탄다.
 * 방 상태를 바꾸는 공개 함수는 이것 하나다(SD-23).
 */

/** 떼기 — 그 방 탭의 잠금·명령·회차 바꾸기 막기를 끈다(ARCH §5.6). */
const PLAYER_DETACH = { type: 'player/detach' } as const

/** ARCH §5.5 `room/forget {roomId}`. 스키마·처리기의 정본은 ext-handoff(`schemas/messages.ts`). */
interface RoomForgetMessage {
  type: 'room/forget'
  roomId: string
}

/** 그 방 탭과의 통로를 뗀다(잠금·명령 끄기). 통로가 없어도 다음으로 간다. */
export function detachPlayer(roomId: string): void {
  try {
    playerChannel.send(roomId, PLAYER_DETACH)
  } catch {
    // 통로가 없어도 닫기는 이어 간다(§5.2).
  }
}

/** 그 방 탭과의 통로를 떼고 백그라운드 방 짝을 지운다. 실패해도(통로·처리기 없음) 다음으로 간다. */
export function detachAndForget(roomId: string): void {
  detachPlayer(roomId)
  const message: RoomForgetMessage = { type: 'room/forget', roomId }
  try {
    void Promise.resolve(browser.runtime.sendMessage(message)).catch(() => {})
  } catch {
    // 받는 쪽이 없으면 크롬이 던진다 — 응답은 기다리지 않는다.
  }
}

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

  // 3·4. 떼기와 짝 지우기
  detachAndForget(roomId)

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
