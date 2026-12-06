import { env } from '@/lib/cowatch/env'

/**
 * 방 공유 링크 — 웹 방 화면 `<공유 주소>/cowatch/rooms/<방 ID>`(#52). 채팅 머리줄 「방 링크 복사」가 쓴다.
 * 링크만 만든다 — 비번방 비밀번호는 패널이 모르고 링크에 싣지 않는다.
 *
 * 웹: 확장 `lib/share-link.ts`의 사본이다. 웹 채팅 화면은 ⋯ 방 메뉴의 「방 링크 복사」가 쓴다.
 */
export function roomShareUrl(roomId: string): string {
  return `${env.shareBaseUrl}/cowatch/rooms/${encodeURIComponent(roomId)}`
}
