import { infiniteQueryOptions, queryOptions } from '@tanstack/react-query'
import { apiRequest, apiStream } from '@/lib/api-client'
import { visitorIdHeaders } from '@/lib/visitor-id'
import {
  chatConversationListSchema,
  chatConversationPageSchema,
} from '@/schemas/chat'
import type { Language } from '@/lib/i18n'

/**
 * 가이드 챗봇 API 소비부 (ARCH-FDH-12 §5.1 · SPEC-FDH-12-fe-panel §3.2) — 짝: `schemas/chat.ts`,
 * 목: `mocks/chat.ts`.
 *
 * 챗봇 서버는 core API와 같은 오리진의 `/v1/chat/*`다. 조회는 재시도를 끈다 — 401은 래퍼가 복구하고,
 * 그 밖의 실패는 패널이 「다시 시도」로 드러낸다.
 *
 * 회원 · 방문자가 같은 경로를 부른다(LD-25) — AT가 있으면 `Authorization`이 실리고, 없으면 쿠키와
 * 방문자 번호 헤더로 방문자가 된다. 번호 헤더는 회원 요청에도 싣는다: 챗봇이 회원 요청마다 그 번호의
 * 비로그인 대화를 계정으로 옮긴다(LD-27).
 *
 * 전송과 재연결은 TanStack Query를 거치지 않는다. 응답이 NDJSON 스트림이라 본문을 읽지 않은
 * `Response`를 돌려주고, 줄 읽기와 재연결은 `components/chat/use-chat-turn.ts`가 한다.
 */

/** 대화 목록 한 쪽 — 최근순. 커서는 앞 쪽의 마지막 `conversationId`다. */
export async function fetchChatConversations(
  animeId: number,
  cursor: string | null,
  limit?: number,
) {
  const searchParams: Record<string, string> = {}
  if (cursor !== null) searchParams.cursor = cursor
  if (limit !== undefined) searchParams.limit = String(limit)
  const body = await apiRequest(`/v1/chat/conversation/${animeId}`, {
    auth: true,
    searchParams,
    headers: visitorIdHeaders(),
  })
  return chatConversationListSchema.parse(body)
}

/** 대화 목록 화면 — 아래로 이어 붙는다. */
export function chatConversationsQueryOptions(animeId: number) {
  return infiniteQueryOptions({
    queryKey: ['chat', 'conversations', animeId] as const,
    queryFn: ({ pageParam }) => fetchChatConversations(animeId, pageParam),
    initialPageParam: null as string | null,
    getNextPageParam: (lastPage) => lastPage.nextCursor,
    retry: false,
  })
}

/**
 * 패널을 열 때 이어 갈 대화 — 목록의 최신 1건(없으면 null, 빈 상태)과 방문자면 입력 가능 여부.
 *
 * 목록 화면과 키 접두를 같이 써서, 턴이 끝날 때의 목록 무효화가 이 조회에도 닿는다.
 */
export function latestChatConversationQueryOptions(animeId: number) {
  return queryOptions({
    queryKey: ['chat', 'conversations', animeId, 'latest'] as const,
    queryFn: async () => {
      const page = await fetchChatConversations(animeId, null, 1)
      return {
        conversation: page.conversations[0] ?? null,
        canAsk: page.usage?.canAsk ?? null,
      }
    },
    retry: false,
  })
}

/** 대화 로딩 한 쪽 — 최신 20턴부터, `cursor`(turnId)가 있으면 그보다 앞선 턴. */
export async function fetchChatConversation(
  conversationId: string,
  cursor: number | null,
) {
  const body = await apiRequest(`/v1/chat/${conversationId}`, {
    auth: true,
    searchParams: cursor === null ? undefined : { cursor: String(cursor) },
    headers: visitorIdHeaders(),
  })
  return chatConversationPageSchema.parse(body)
}

/** 대화 로딩 — 쪽마다 턴이 오래된 → 최신 순이고, 다음 쪽은 **더 오래된** 턴이다. */
export function chatConversationQueryOptions(conversationId: string) {
  return infiniteQueryOptions({
    queryKey: ['chat', 'conversation', conversationId] as const,
    queryFn: ({ pageParam }) =>
      fetchChatConversation(conversationId, pageParam),
    initialPageParam: null as number | null,
    getNextPageParam: (lastPage) => lastPage.nextCursor,
    retry: false,
  })
}

export type ChatBasisKind = 'view' | 'progress' | 'manual'

/** `send` · `newChat` 본문 — `requestId`가 멱등 키다(같은 값을 다시 보내면 같은 턴의 스트림이 온다). */
export interface ChatMessage {
  question: string
  lang: Language
  basis: { season: number; episode: number; kind: ChatBasisKind }
  requestId: string
}

/** 질문 전송 — 대화가 있으면 그 대화에, 없으면 새 대화로(생성 + 첫 질문 한 요청). */
export function sendChatMessage(
  target: { conversationId: string } | { animeId: number },
  message: ChatMessage,
  signal: AbortSignal,
): Promise<Response> {
  const path =
    'conversationId' in target
      ? `/v1/chat/${target.conversationId}/send`
      : `/v1/chat/newChat/${target.animeId}/send`
  return apiStream(path, {
    method: 'POST',
    body: message,
    signal,
    headers: visitorIdHeaders(),
  })
}

/** 재연결 — 그 턴의 이벤트를 `after`(받은 마지막 `seq`) 다음부터 받는다. */
export function reconnectChatTurn(
  conversationId: string,
  turnId: number,
  after: number,
  signal: AbortSignal,
): Promise<Response> {
  return apiStream(`/v1/chat/${conversationId}/turns/${turnId}/stream`, {
    searchParams: { after: String(after) },
    signal,
    headers: visitorIdHeaders(),
  })
}
