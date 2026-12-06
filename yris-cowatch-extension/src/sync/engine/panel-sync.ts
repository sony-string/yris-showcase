import { useEffect } from 'react'
import { apiFetch } from '@/lib/api-fetch'
import { playerChannel } from '@/lib/player-channel'
import {
  getRoomState,
  onRoomClosed,
  subscribeRoomState,
} from '@/lib/room/room-state'
import { getPanelRealtime } from '@/realtime/react'
import { newRequestId } from '@/realtime/request-id'
import type { RealtimeConnection } from '@/realtime/types'
import {
  startSyncController,
  type SyncControllerDeps,
} from '@/sync/engine/sync-controller'
import type {
  Off,
  PanelVisibility,
  RoomContext,
  SyncTransport,
} from '@/sync/engine/types'

/**
 * 패널의 싱크 결선 — 포트 셋을 실제 모듈에서 고른다(SPEC-FDH-233-sync-engine §3.4 · §6 표).
 *
 * - `SyncTransport` = ext-connection `RealtimeConnection`의 여섯 함수 + `newRequestId()`
 * - `RoomContext` = ext-room `getRoomState`·`subscribeRoomState`·`onRoomClosed`
 * - `PlayerChannel` = 골격 `playerChannel`(탭 열기는 ext-handoff 백그라운드 처리기)
 * - `GET …/sync`·`GET /v1/cowatch/titles/{id}` = 골격 `apiFetch('cowatch', …)`(ARCH-FDH-234 §5.3, 계약 6-1)
 * - `PanelVisibility` = 패널 문서 `document.visibilityState`·`visibilitychange`(통합 결정 2)
 */

/**
 * 패널 문서가 보이는가. `hidden`만 숨음으로 보고 그 밖(`visible`·`prerender`)은 보임으로 본다.
 *
 * 패널은 자기 넷플릭스 탭에만 붙어 다른 탭으로 옮기면 숨는다(FDH-234 SD-22). 그때 사이드 패널 문서의
 * `visibilityState`가 `hidden`으로 바뀌고 `visibilitychange`가 오는지는 실제 크롬에서 재지 않았다(추정,
 * 사람 실측 필요). 바뀌지 않으면 늘 보임이라 지금처럼 회차를 바로 연다. 넷플릭스 전체화면에서 패널이
 * 가려질 때도 `hidden`이 되면 그동안 회차 열기가 미뤄진다(추정).
 */
export const panelVisibility: PanelVisibility = {
  isVisible: () => document.visibilityState !== 'hidden',
  subscribe(cb) {
    const onChange = () => cb(document.visibilityState !== 'hidden')
    document.addEventListener('visibilitychange', onChange)
    return () => document.removeEventListener('visibilitychange', onChange)
  },
}

/** `RealtimeConnection` 중 싱크가 쓰는 것. 이름·뜻은 ext-connection §3.2 그대로다. */
export function syncTransportOf(connection: RealtimeConnection): SyncTransport {
  return {
    getRooms: () => connection.getRooms(),
    subscribeRooms: (cb) => connection.subscribeRooms(cb),
    onMessage: (roomId, domain, cb) => connection.onMessage(roomId, domain, cb),
    onRoomSnapshot: (roomId, cb) => connection.onRoomSnapshot(roomId, cb),
    send: (roomId, domain, body, requestId) =>
      connection.send(roomId, domain, body, requestId),
    reconnect: () => connection.reconnect(),
    newRequestId,
  }
}

const panelRoomContext: RoomContext = {
  getRoomState,
  subscribeRoomState,
  onRoomClosed,
}

/** 연결 하나에 붙는 결선 의존성. 시험은 가짜 소켓을 단 연결을 넘긴다. */
export function panelSyncDeps(
  connection: RealtimeConnection,
): SyncControllerDeps {
  return {
    transport: syncTransportOf(connection),
    room: panelRoomContext,
    player: playerChannel,
    apiFetch,
    visibility: panelVisibility,
  }
}

/** 패널의 실시간 연결로 결선을 띄운다. 돌려준 함수로 걷는다. */
export function startPanelSync(): Off {
  return startSyncController(panelSyncDeps(getPanelRealtime()))
}

/**
 * 패널 시작 때 결선을 띄운다(§3.1). 입장 스냅샷(`watch`)은 지난 이벤트가 다시 오지 않으므로 방 목록
 * 알림보다 먼저 걸려야 한다. 연결 모듈은 `RealtimeProvider` 첫 렌더에 만들어지지만 그때 연 방 목록은
 * 비어 있고(방 고르기는 효과에서 비동기로 넣는다) 첫 `watch`는 소켓 왕복 뒤라, 패널 시작 효과에서
 * 걸면 첫 알림보다 앞선다. `usePanelStartup`의 맨 앞에서 부른다.
 */
export function usePanelSync(): void {
  useEffect(() => startPanelSync(), [])
}
