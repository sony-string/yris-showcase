/* eslint-disable react-refresh/only-export-components -- SPEC §3.1이 Provider와 훅 넷을 이 파일 하나에 둔다. 확장 패널은 즉석 갱신을 쓰지 않는다. */
import {
  createContext,
  use,
  useCallback,
  useSyncExternalStore,
  type ReactNode,
} from 'react'
import { onAccountChange, subscribeAccount } from '@/lib/cowatch/account'
import { apiFetch } from '@/lib/cowatch/api-fetch'
import { getAccessToken } from '@/lib/cowatch/auth/get-access-token'
import { env } from '@/lib/cowatch/env'
import { getVisitorId } from '@/lib/cowatch/visitor-id'
import { useOpenRoomsStore } from '@/stores/open-rooms-store'
import { createRealtimeConnection } from '@/lib/cowatch/realtime/connection'
import type {
  RealtimeConnection,
  RoomConnection,
  RoomEntry,
  StatusView,
} from '@/lib/cowatch/realtime/types'

/**
 * 실시간 연결의 React 쪽 끝(SPEC-FDH-234-ext-connection §3.1 · §3.2).
 *
 * 채팅 화면 하나에 연결 하나다(웹은 채팅 화면이 떠 있는 동안만 두고, 라우트를 떠나면 채팅 화면 세션이
 * `resetPanelRealtime`으로 닫는다 — SPEC-FDH-344-chat-web §3.2). StrictMode가 효과를 두 번 돌려도
 * 연결이 둘이 되지 않게 모듈에 하나만 만든다. 화면은 훅 넷으로만 읽고, Zustand·Query로 옮긴 사본을
 * 읽지 않는다.
 */

const RealtimeContext = createContext<RealtimeConnection | null>(null)

let panelConnection: RealtimeConnection | null = null

/** 채팅 화면의 연결 — 처음 부를 때 웹 값으로 만든다(SPEC-FDH-344-chat-web §3.1). */
export function getPanelRealtime(): RealtimeConnection {
  panelConnection ??= createRealtimeConnection({
    // 주소가 비어 있으면(목 dev) 같은 오리진이다.
    cowatchBaseUrl: env.cowatchApiBaseUrl || window.location.origin,
    clientVersion: __YRIS_APP_VERSION__,
    getAccessToken,
    getVisitorId,
    subscribeAccount,
    onAccountChange,
    apiFetch,
    openRooms: useOpenRoomsStore,
  })
  return panelConnection
}

/** 연결을 닫고 다음에 부를 때 새로 만들게 한다 — 채팅 화면을 떠날 때와 시험이 부른다. */
export function resetPanelRealtime(): void {
  panelConnection?.dispose()
  panelConnection = null
}

interface RealtimeProviderProps {
  children: ReactNode
  /** 시험이 가짜 소켓을 단 연결을 넣는다. 없으면 패널 연결. */
  connection?: RealtimeConnection
}

/** 채팅 화면 라우트 컴포넌트가 감싼다. */
export function RealtimeProvider({
  children,
  connection,
}: RealtimeProviderProps) {
  const value = connection ?? getPanelRealtime()
  return <RealtimeContext value={value}>{children}</RealtimeContext>
}

export function useRealtime(): RealtimeConnection {
  const connection = use(RealtimeContext)
  if (!connection)
    throw new Error('useRealtime은 RealtimeProvider 안에서만 쓸 수 있습니다.')
  return connection
}

/** 연결 전체 상태 — 233 싱크 바의 연결 화면. */
export function useConnectionStatus(): StatusView {
  const connection = useRealtime()
  return useSyncExternalStore(connection.subscribeStatus, connection.getStatus)
}

/** 방 하나의 연결 값(§3.6). 목록에 없는 방은 `null`. */
export function useRoomConnection(roomId: string): RoomConnection | null {
  const connection = useRealtime()
  const subscribe = useCallback(
    (onChange: () => void) =>
      connection.subscribeRoomConnection(roomId, onChange),
    [connection, roomId],
  )
  return useSyncExternalStore(subscribe, () =>
    connection.getRoomConnection(roomId),
  )
}

/** 구독하는 방과 보이는 방 — 233 싱크 판단. */
export function useVisibleRooms(): RoomEntry[] {
  const connection = useRealtime()
  return useSyncExternalStore(connection.subscribeRooms, connection.getRooms)
}
