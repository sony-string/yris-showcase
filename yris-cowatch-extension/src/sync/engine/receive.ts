import {
  parseSyncBroadcast,
  parseSyncStateFull,
  parseTabMessage,
  parseTitleEpisodes,
} from '@/sync/engine/schemas'
import type { Cmd, Ms, SyncEngine } from '@/sync/engine/types'

/**
 * 포트에서 받은 원값을 검사(§3.2·§3.4)한 뒤 엔진에 넘긴다. 검사에 실패한 값은 통째로 버리고 명령 0을
 * 준다. 결선(SyncController)이 포트 신호마다 부른다. 방 스냅샷 `sync`(위치 상태)는 엔진 `onSnapshot`이
 * 스스로 검사한다. `/user/queue/errors`의 싱크 오류는 받지 않는다(§3.1 — 보고는 요청이 아니다).
 */

/** `onMessage(roomId, 'sync')`의 봉투. 받은 순간 `now`가 그 상태의 받은 순간이다. */
export function receiveSyncBroadcast(
  engine: SyncEngine,
  body: unknown,
  now: Ms,
): Cmd[] {
  const payload = parseSyncBroadcast(body)
  return payload === null ? [] : engine.applyState(payload, 'broadcast', now)
}

/** `GET /v1/rooms/{roomId}/sync` 응답 본문(전체 상태). */
export function receiveSyncResponse(
  engine: SyncEngine,
  body: unknown,
  now: Ms,
): Cmd[] {
  const payload = parseSyncStateFull(body)
  return payload === null ? [] : engine.applyState(payload, 'rest', now)
}

/** `GET /v1/cowatch/titles/{id}` 응답 본문. 검사에 맞지 않으면 `onTitle(null)`. */
export function receiveTitleResponse(
  engine: SyncEngine,
  body: unknown,
  now: Ms,
): Cmd[] {
  return engine.onTitle(parseTitleEpisodes(body), now)
}

/** `PlayerChannel.onMessage`로 온 탭 메시지. `player/ready`는 `onReady`로만 온다. */
export function receiveTabMessage(
  engine: SyncEngine,
  message: unknown,
  now: Ms,
): Cmd[] {
  const parsed = parseTabMessage(message)
  return parsed === null ? [] : engine.onPlayer(parsed, now)
}
