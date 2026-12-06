import { createContext, use } from 'react'
import type { SyncFeed } from '@/lib/cowatch/chat-screen/sync-feed'
import type { RoomSnapshot } from '@/schemas/cowatch'

/**
 * 채팅 화면 하나의 값 — 라우트가 방 컨텍스트(`ChatRoom`) 안에 한 번 두고, 채팅 화면 컴포넌트(띄운 창에 그려진
 * 것도 — 컨텍스트는 포털을 넘어 이어진다)와 재생 카드가 읽는다(SPEC-FDH-344-chat-web §3.2).
 */
export interface ChatScreenValue {
  roomId: string
  /** 로더가 받은 방 스냅샷(웹 스키마) — 방 제목·작품·범위·시작 시각. */
  room: RoomSnapshot
  feed: SyncFeed
  /** 회차가 바뀐 뒤 강조 중이면 그 <회차> 글자. */
  highlight: string | null
  /** 강조를 끝낸다 — 「<회차> 열기」를 누르면 부른다. */
  endHighlight(): void
  /** 복사한 연결의 `reconnect()`. */
  reconnect(): void
}

export const ChatScreenContext = createContext<ChatScreenValue | null>(null)

export function useChatScreen(): ChatScreenValue {
  const value = use(ChatScreenContext)
  if (!value) throw new Error('채팅 화면 안에서만 쓸 수 있습니다.')
  return value
}
