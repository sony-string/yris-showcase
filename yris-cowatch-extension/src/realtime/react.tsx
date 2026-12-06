/* eslint-disable react-refresh/only-export-components -- SPEC §3.1이 Provider와 훅 넷을 이 파일 하나에 둔다. 확장 패널은 즉석 갱신을 쓰지 않는다. */
import {
  createContext,
  use,
  useCallback,
  useSyncExternalStore,
  type ReactNode,
} from 'react'
import { browser } from 'wxt/browser'
import { onAccountChange, subscribeAccount } from '@/lib/account'
import { apiFetch } from '@/lib/api-fetch'
import { getAccessToken } from '@/lib/auth/get-access-token'
import { env } from '@/lib/env'
import { getVisitorId } from '@/lib/visitor-id'
import { useOpenRoomsStore } from '@/stores/open-rooms-store'
import { createRealtimeConnection } from '@/realtime/connection'
import type {
  RealtimeConnection,
  RoomConnection,
  RoomEntry,
  StatusView,
} from '@/realtime/types'

/**
 * 실시간 연결의 React 쪽 끝(SPEC-FDH-234-ext-connection §3.1 · §3.2).
 *
 * 패널 하나에 연결 하나다. 패널 문서가 살아 있는 동안 두고 닫지 않는다 — StrictMode가 효과를 두 번
 * 돌려도 연결이 둘이 되지 않게 모듈에 하나만 만든다. 화면은 훅 넷으로만 읽고, Zustand·Query로
 * 옮긴 사본을 읽지 않는다.
 */

const RealtimeContext = createContext<RealtimeConnection | null>(null)

let panelConnection: RealtimeConnection | null = null

/** 패널의 연결 — 처음 부를 때 골격 함수들로 만든다(ext-shell §3.3). */
export function getPanelRealtime(): RealtimeConnection {
  panelConnection ??= createRealtimeConnection({
    cowatchBaseUrl: env.cowatchApiBaseUrl,
    // CONNECT를 보낼 때 읽는다 — 시험의 fakeBrowser는 getManifest가 없다.
    get clientVersion() {
      return browser.runtime.getManifest().version
    },
    getAccessToken,
    getVisitorId,
    subscribeAccount,
    onAccountChange,
    apiFetch,
    openRooms: useOpenRoomsStore,
  })
  return panelConnection
}

/** 시험용 — 패널 연결을 닫고 다음 테스트가 새로 만들게 한다. */
export function resetPanelRealtime(): void {
  panelConnection?.dispose()
  panelConnection = null
}

interface RealtimeProviderProps {
  children: ReactNode
  /** 시험이 가짜 소켓을 단 연결을 넣는다. 없으면 패널 연결. */
  connection?: RealtimeConnection
}

/** `PanelShell` 본문을 감싼다. */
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
