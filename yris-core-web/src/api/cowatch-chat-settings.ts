import { apiRequest } from '@/lib/api-client'

/**
 * 채팅 방 설정 저장(SPEC-FDH-237-join-ui §3.4) — 방 만들기에서 「입장 알림」을 끈 채 만든 직후에만 부른다. 응답은
 * 쓰지 않는다. 짝: `mocks/handlers.ts` `…/chat-settings`. 방 안 「방 설정」 스위치는 채팅 화면 사본
 * (`lib/cowatch/chat/room-setting.ts`)이 따로 부른다.
 */
export async function updateChatSettings(
  roomId: string,
  joinNotice: boolean,
): Promise<void> {
  await apiRequest(`/v1/rooms/${encodeURIComponent(roomId)}/chat-settings`, {
    method: 'PUT',
    auth: true,
    target: 'cowatch',
    body: { joinNotice },
  })
}
