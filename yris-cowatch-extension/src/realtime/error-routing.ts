/**
 * 목적지 모양과 `/user/queue/errors` 오류 나눠 주기(SPEC-FDH-234-ext-connection §3.3 · §3.5 · 계약 1-4).
 */

const ROOM_TOPIC = /^\/topic\/rooms\/([^/]+)\/([^/]+)$/
const ROOM_APP = /^\/app\/rooms\/([^/]+)\/([^/]+)$/

/** `/topic/rooms/{roomId}/{name}` 꼴이면 둘을 준다. 아니면 `null`. */
export function parseRoomTopic(
  destination: string,
): { roomId: string; name: string } | null {
  const match = ROOM_TOPIC.exec(destination)
  const [, roomId, name] = match ?? []
  return roomId && name ? { roomId, name } : null
}

/**
 * 스냅샷 `subscribe` 중 이 방의 `/topic/rooms/{그 방}/{이름}` 꼴만 순서대로 남긴다(§3.3).
 * 다른 방 목적지·개인 큐 같은 낯선 값은 구독하지 않는다(케이스 16).
 */
export function roomDestinations(roomId: string, subscribe: unknown): string[] {
  if (!Array.isArray(subscribe)) return []
  const result: string[] = []
  for (const value of subscribe) {
    if (typeof value !== 'string') continue
    if (parseRoomTopic(value)?.roomId !== roomId) continue
    if (!result.includes(value)) result.push(value)
  }
  return result
}

/** 오류 하나를 어디로 보낼지(§3.5 표). */
export type ErrorRoute =
  | { to: 'domain'; roomId: string; domain: 'sync' | 'chat' }
  | { to: 'rejoin'; roomId: string; destination: string }
  | { to: 'retry'; roomId: string; destination: string }
  | { to: 'gone'; roomId: string; reason: 'kicked' | 'ended' }
  | { to: 'fail'; roomId: string }
  | { to: 'log' }

/**
 * `isSubscribedRoom`: 이 연결이 지금 구독하는 방인가(구독할 방이고 닫힘으로 보지 않음).
 * 그 밖의 방 토픽 오류는 개발자 기록만 남긴다.
 */
export function routeError(
  problem: Record<string, unknown>,
  isSubscribedRoom: (roomId: string) => boolean,
): ErrorRoute {
  const destination =
    typeof problem.destination === 'string' ? problem.destination : null
  const type = typeof problem.type === 'string' ? problem.type : null
  if (destination === null) return { to: 'log' }

  const [, appRoomId, appName] = ROOM_APP.exec(destination) ?? []
  if (appRoomId) {
    if (appName === 'sync' || appName === 'chat')
      return { to: 'domain', roomId: appRoomId, domain: appName }
    return { to: 'log' }
  }

  const topic = parseRoomTopic(destination)
  if (!topic || !isSubscribedRoom(topic.roomId)) return { to: 'log' }
  const { roomId } = topic
  switch (type) {
    case 'not-a-member':
      return { to: 'rejoin', roomId, destination }
    case 'internal-error':
    case 'frame-rate-exceeded':
      return { to: 'retry', roomId, destination }
    case 'kicked':
      return { to: 'gone', roomId, reason: 'kicked' }
    case 'room-ended':
    case 'room-not-found':
      return { to: 'gone', roomId, reason: 'ended' }
    default:
      return { to: 'fail', roomId }
  }
}
