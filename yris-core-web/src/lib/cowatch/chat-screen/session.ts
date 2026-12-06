import { useEffect, useState, useSyncExternalStore } from 'react'
import { apiFetch } from '@/lib/cowatch/api-fetch'
import {
  getPanelRealtime,
  resetPanelRealtime,
} from '@/lib/cowatch/realtime/react'
import type { RealtimeConnection } from '@/lib/cowatch/realtime/types'
import { startRoomModule } from '@/lib/cowatch/room/room-state'
import { resetRoomRuntime } from '@/lib/cowatch/room/runtime'
import type { RoomSnapshot } from '@/schemas/room-snapshot'
import { useOpenRoomsStore } from '@/stores/open-rooms-store'
import { createSyncFeed, startSyncReception, type SyncFeed } from './sync-feed'

/**
 * 채팅 화면 세션(SPEC-FDH-344-chat-web §3.2) — 화면이 뜨면 연결을 만들고 → 방 상태 모듈을 시작하고 → 동기화
 * 상태 받기를 시작하고 → 로더가 넘긴 스냅샷을 열린 방 목록에 넣는다. 화면을 떠나면 반대 순서로 걷고 연결을
 * 닫는다. 연결은 그 방 하나만 구독한다(열린 방 목록에 그 방 하나뿐이다).
 */

export interface ChatSession {
  roomId: string
  connection: RealtimeConnection
  feed: SyncFeed
}

let current: ChatSession | null = null
const listeners = new Set<() => void>()

function publish(next: ChatSession | null): void {
  current = next
  listeners.forEach((listener) => listener())
}

export function startChatSession(
  roomId: string,
  snapshot: RoomSnapshot,
): () => void {
  const connection = getPanelRealtime()
  const stopRoomModule = startRoomModule(connection)
  const feed = createSyncFeed()
  const stopReception = startSyncReception({
    connection,
    roomId,
    feed,
    apiFetch,
  })
  const rooms = useOpenRoomsStore.getState()
  rooms.show(roomId)
  rooms.setSnapshot(roomId, snapshot)
  const session = { roomId, connection, feed }
  publish(session)

  return () => {
    if (current === session) publish(null)
    useOpenRoomsStore.getState().clear()
    stopReception()
    stopRoomModule()
    // 방 상태(종료·강퇴 표시 포함)를 비운다 — 다음 채팅 화면이 앞 방의 값을 이어 받지 않게.
    resetRoomRuntime()
    resetPanelRealtime()
  }
}

function subscribe(listener: () => void): () => void {
  listeners.add(listener)
  return () => listeners.delete(listener)
}

/**
 * 채팅 화면이 떠 있는 동안 세션을 둔다. 세션이 서기 전(첫 효과 전)은 `null`이다. StrictMode가 효과를 두 번
 * 돌려도 걷은 세션의 연결을 들고 있지 않게, 세션은 이 모듈이 내고 화면은 구독해서 읽는다.
 */
export function useChatSession(
  roomId: string,
  snapshot: RoomSnapshot,
): ChatSession | null {
  // 로더가 다시 돌아 같은 방의 새 스냅샷을 줘도 세션은 처음 것으로 한 번만 연다.
  const [initial] = useState(snapshot)
  useEffect(() => startChatSession(roomId, initial), [roomId, initial])
  const session = useSyncExternalStore(subscribe, () => current)
  return session?.roomId === roomId ? session : null
}
