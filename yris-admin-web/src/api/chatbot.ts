import { infiniteQueryOptions, queryOptions } from '@tanstack/react-query'
import { apiRequest } from '@/lib/fetch-client'
import {
  chatbotConversationDetailSchema,
  chatbotConversationPageSchema,
  chatbotTurnDetailSchema,
  chatbotTurnPageSchema,
} from '@/schemas/chatbot'
import type { TurnResult } from '@/schemas/chatbot'

/**
 * 챗봇 기록 조회 4종 (ARCH-FDH-356 §5 · SPEC-FDH-356-admin-web §3 요청).
 *
 * 넷 다 저절로 다시 받지 않는다(`factListQueryOptions` 선례) — 받은 묶음을 전부 차례로 다시 받는
 * 일이 없게 오래됐다고 보지 않고, 실패해도 곧바로 한 번 더 보내지 않는다(다시 시도 단추가 있다).
 * 최신 턴은 기간 프리셋을 다시 눌러(새 키) 본다. 쪽 크기는 보내지 않는다(서버 기본 50).
 */

/** 목록 필터 — 생략한 칸은 서버가 전체로 읽는다. `from`·`to`는 주소 값 그대로(+09:00)다. */
export interface ChatbotListFilter {
  animeId?: number
  ownerId?: string
  /** 턴 목록에만 싣는다. */
  result?: TurnResult
  from?: string
  to?: string
}

function listPath(
  path: string,
  filter: ChatbotListFilter,
  cursor: string | null,
) {
  const params = new URLSearchParams()
  for (const [key, value] of Object.entries(filter)) {
    if (value !== undefined) params.set(key, String(value))
  }
  if (cursor !== null) params.set('cursor', cursor)
  const query = params.toString()
  return `${path}${query.length > 0 ? `?${query}` : ''}`
}

/** 필터를 키에 실을 모양으로 — 생략한 칸이 키에 `undefined`로 남지 않게 뺀다. */
function filterKeyOf(filter: ChatbotListFilter) {
  return Object.fromEntries(
    Object.entries(filter).filter(([, value]) => value !== undefined),
  ) as ChatbotListFilter
}

const NO_AUTO_REFETCH = {
  staleTime: Infinity,
  refetchOnWindowFocus: false,
  retry: 0,
} as const

export function chatbotTurnsQueryOptions(filter: ChatbotListFilter) {
  return infiniteQueryOptions({
    queryKey: ['chatbot', 'turns', filterKeyOf(filter)] as const,
    queryFn: ({ pageParam, signal }) =>
      apiRequest(listPath('/v1/chatbot/turns', filter, pageParam), {
        schema: chatbotTurnPageSchema,
        signal,
      }),
    initialPageParam: null as string | null,
    getNextPageParam: (page) => page.nextCursor,
    ...NO_AUTO_REFETCH,
  })
}

/** 대화 목록 — 처리 결과는 싣지 않는다(턴 탭만의 필터). */
export function chatbotConversationsQueryOptions(
  turnFilter: ChatbotListFilter,
) {
  const filter = { ...turnFilter, result: undefined }
  return infiniteQueryOptions({
    queryKey: ['chatbot', 'conversations', filterKeyOf(filter)] as const,
    queryFn: ({ pageParam, signal }) =>
      apiRequest(listPath('/v1/chatbot/conversations', filter, pageParam), {
        schema: chatbotConversationPageSchema,
        signal,
      }),
    initialPageParam: null as string | null,
    getNextPageParam: (page) => page.nextCursor,
    ...NO_AUTO_REFETCH,
  })
}

/** 턴 상세 — 목록 펼침과 대화 카드가 같은 키를 쓴다(§5). 펼칠 때만 읽는다. */
export function chatbotTurnQueryOptions(turnId: number) {
  return queryOptions({
    queryKey: ['chatbot', 'turn', turnId] as const,
    queryFn: ({ signal }) =>
      apiRequest(`/v1/chatbot/turns/${turnId}`, {
        schema: chatbotTurnDetailSchema,
        signal,
      }),
    ...NO_AUTO_REFETCH,
  })
}

export function chatbotConversationQueryOptions(conversationId: string) {
  return queryOptions({
    queryKey: ['chatbot', 'conversation', conversationId] as const,
    queryFn: ({ signal }) =>
      apiRequest(
        `/v1/chatbot/conversations/${encodeURIComponent(conversationId)}`,
        { schema: chatbotConversationDetailSchema, signal },
      ),
    ...NO_AUTO_REFETCH,
  })
}
