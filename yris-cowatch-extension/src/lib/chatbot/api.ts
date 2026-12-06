import { infiniteQueryOptions, queryOptions } from '@tanstack/react-query'
import { apiFetch } from '@/lib/api-fetch'
import {
  chatConversationListSchema,
  chatConversationPageSchema,
  chatProblemSchema,
  cowatchTitleEpisodesSchema,
  episodeListSchema,
  readingHistorySchema,
  type ChatEpisodeRef,
  type ChatProblem,
} from '@/schemas/chatbot'
import type { Language } from '@/lib/i18n'

/**
 * 가이드 챗봇 API 소비부 (ARCH-FDH-12 §5.1 · ARCH-ext-chatbot §5.3) — 짝: `schemas/chatbot.ts`.
 * core-web `api/chat.ts` · `api/episodes.ts` · `api/reading-history.ts`(진행도 조회)를 옮긴 것이다.
 *
 * 챗봇 서버는 core API와 같은 오리진의 `/v1/chat/*`다. 조회는 재시도를 끈다 — 401은 `apiFetch`가
 * 복구하고, 그 밖의 실패는 챗봇 화면이 「다시 시도」로 드러낸다.
 *
 * 회원 · 비회원이 같은 경로를 부른다. 회원은 `Authorization`을, 비회원은 토큰 없이 방문자 번호 헤더만
 * 실어 방문자로 판정받는다(`apiFetch`가 정한다). 번호 헤더는 회원 요청에도 실린다 — 챗봇이 회원 요청마다
 * 그 번호의 비로그인 대화를 계정으로 옮긴다.
 *
 * 전송과 재연결은 TanStack Query를 거치지 않는다. 응답이 NDJSON 스트림이라 본문을 읽지 않은
 * `Response`를 돌려주고, 줄 읽기와 재연결은 `components/chatbot/use-chat-turn.ts`가 한다.
 */

/**
 * 서버가 준 오류를 들고 다니는 예외 — core-web `ApiError`에서 챗봇 화면이 쓰는 뜻만 지킨다
 * (SPEC-ext-chatbot-tab §3.2). 응답이 없는 실패(네트워크 · 요청 취소 · 로그인 아님)는 `status` 0이다.
 */
export class ChatApiError extends Error {
  readonly problem: ChatProblem
  readonly status: number

  constructor(problem: ChatProblem, status: number) {
    super(`${problem.type} (HTTP ${status})`)
    this.name = 'ChatApiError'
    this.problem = problem
    this.status = status
  }

  get type(): string {
    return this.problem.type
  }
}

export function isChatApiError(error: unknown): error is ChatApiError {
  return error instanceof ChatApiError
}

interface ChatRequestOptions {
  method?: 'GET' | 'POST'
  body?: unknown
  searchParams?: Record<string, string>
  signal?: AbortSignal
}

/** 오류 본문을 읽지 못해도 흐름을 끊지 않는다 — 상태 코드만으로도 화면의 갈래가 선다. */
async function readProblem(response: Response): Promise<ChatProblem> {
  try {
    const parsed = chatProblemSchema.safeParse(await response.json())
    if (parsed.success) return parsed.data
  } catch {
    // 본문이 JSON이 아니다.
  }
  return { type: 'about:blank' }
}

/**
 * 요청 한 번 — 익스텐션 공통 요청 함수 `apiFetch` 위에 얹는다(Bearer 부착 · 401이면 1회 다시 보냄).
 * 2xx면 **본문을 읽지 않은** 응답을, 아니면 {@link ChatApiError}를 낸다.
 */
async function send(
  target: 'core' | 'cowatch',
  path: string,
  options: ChatRequestOptions,
): Promise<Response> {
  const query = options.searchParams
    ? `?${new URLSearchParams(options.searchParams)}`
    : ''
  let response: Response
  try {
    response = await apiFetch(target, `${path}${query}`, {
      method: options.method ?? 'GET',
      signal: options.signal,
      ...(options.body === undefined
        ? {}
        : {
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify(options.body),
          }),
    })
  } catch {
    throw new ChatApiError({ type: 'network-error' }, 0)
  }
  if (!response.ok) {
    throw new ChatApiError(await readProblem(response), response.status)
  }
  return response
}

/** JSON 조회 한 번. 2xx가 아니면 {@link ChatApiError}를 던진다. */
async function chatRequest(
  path: string,
  options: Pick<ChatRequestOptions, 'searchParams'> & {
    target?: 'core' | 'cowatch'
  } = {},
): Promise<unknown> {
  const response = await send(options.target ?? 'core', path, options)
  return (await response.json()) as unknown
}

/** 스트림 응답용 요청 — 본문을 읽지 않고 돌려준다. 줄 단위로 읽는 것은 `lib/chatbot/ndjson.ts`다. */
function chatStream(
  path: string,
  options: ChatRequestOptions,
): Promise<Response> {
  return send('core', path, options)
}

/** 대화 목록 한 쪽 — 최근순. 커서는 앞 쪽의 마지막 `conversationId`다. */
export async function fetchChatConversations(
  animeId: number,
  cursor: string | null,
  limit?: number,
) {
  const searchParams: Record<string, string> = {}
  if (cursor !== null) searchParams.cursor = cursor
  if (limit !== undefined) searchParams.limit = String(limit)
  const body = await chatRequest(`/v1/chat/conversation/${animeId}`, {
    searchParams,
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
  const body = await chatRequest(`/v1/chat/${conversationId}`, {
    searchParams: cursor === null ? undefined : { cursor: String(cursor) },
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
  return chatStream(path, { method: 'POST', body: message, signal })
}

/** 재연결 — 그 턴의 이벤트를 `after`(받은 마지막 `seq`) 다음부터 받는다. */
export function reconnectChatTurn(
  conversationId: string,
  turnId: number,
  after: number,
  signal: AbortSignal,
): Promise<Response> {
  return chatStream(`/v1/chat/${conversationId}/turns/${turnId}/stream`, {
    searchParams: { after: String(after) },
    signal,
  })
}

/**
 * 회차 목록 조회 (SPEC-FDH-26-episode-dialog ED-d·ED-f) — 「회차 변경」 대화 상자와 지금 보는 가이드
 * 회차 판정(`lib/chatbot/watching.ts`)이 같은 조회를 쓴다.
 *
 * `lang`은 queryKey 첫 가변 세그먼트(D-45 4항 — 언어 스코프 무효화의 prefix 매칭).
 */
export async function fetchEpisodes(animeId: number, lang: Language) {
  const body = await chatRequest(`/v1/anime/${animeId}/episodes`, {
    searchParams: { lang },
  })
  return episodeListSchema.parse(body)
}

export function episodesQueryOptions(animeId: number, lang: Language) {
  return queryOptions({
    queryKey: ['episodes', lang, animeId] as const,
    queryFn: () => fetchEpisodes(animeId, lang),
  })
}

/**
 * 작품의 진행도 한 건 — 가이드 챗봇 「회차 변경」 모달의 「내가 본 곳까지」가 읽는다
 * (SPEC-FDH-12-fe-panel §3.2 · SD-11: 패널은 진행도를 읽기만 한다). 선언한 적이 없으면 null이다.
 */
export async function fetchProgress(
  animeId: number,
): Promise<ChatEpisodeRef | null> {
  const body = await chatRequest('/v1/users/me/reading-history')
  const item = readingHistorySchema
    .parse(body)
    .items.find((entry) => entry.animeId === animeId)
  if (!item?.progress) return null
  return { season: item.progress.season, episode: item.progress.episode }
}

/**
 * 모달이 열릴 때마다 다시 읽는다(`staleTime: 0`) — 웹 가이드의 「여기까지 봤어요!」로 방금 바꾼 진행도가
 * 캐시에 가려지면 「내가 본 곳까지」가 옛 회차를 고른다.
 */
export function progressQueryOptions(animeId: number) {
  return queryOptions({
    queryKey: ['reading-history', 'progress', animeId] as const,
    queryFn: () => fetchProgress(animeId),
    staleTime: 0,
  })
}

/** 같이보기 작품의 회차 목록(계약 6-1) — 지금 보는 가이드 회차 판정의 입력이다(ARCH-ext-chatbot §5.2). */
export function cowatchTitleQueryOptions(cowatchTitleId: number) {
  return queryOptions({
    queryKey: ['cowatch-title', cowatchTitleId] as const,
    queryFn: async () =>
      cowatchTitleEpisodesSchema.parse(
        await chatRequest(`/v1/cowatch/titles/${cowatchTitleId}`, {
          target: 'cowatch',
        }),
      ),
  })
}
