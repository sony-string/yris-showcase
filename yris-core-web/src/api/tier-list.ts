import { infiniteQueryOptions, queryOptions } from '@tanstack/react-query'
import type { AuthScope } from '@/api/anime'
import { shouldRetryCowatchQuery } from '@/api/cowatch-rooms'
import { apiRequest } from '@/lib/api-client'
import type { Language } from '@/lib/i18n'
import { visitorIdHeaders } from '@/lib/visitor-id'
import {
  tierBoardLikeSchema,
  tierBoardPageSchema,
  tierBoardRefSchema,
  tierBoardSnapshotSchema,
  tierBoardSettingsSchema,
  tierBoardTitleSchema,
  tierCommentPageSchema,
  tierCommentSchema,
  tierNewCommentsSchema,
  tierRepliesSchema,
  tierReplySchema,
  visitorNicknameSchema,
  type TierBoardSort,
  type TierReportReason,
} from '@/schemas/tier-list'

/**
 * 온라인 애니 티어표 요청 — 짝: `schemas/tier-list.ts`, 목: `mocks/tier-list.ts`
 * (SPEC-FDH-392-board-web §3 · SPEC-FDH-392-social-web §3).
 *
 * cowatch 요청은 모두 방문자 번호 사본을 싣는다(SD-2 — 계정 없는 티어표의 주인·좋아요·신고자 구분). 주인(LD-17)과
 * 댓글을 가리는 요청은 회원 토큰이 선택이다(`cowatchMember`). 응답이 언어와 무관해 쿼리 키에 `lang`이 없고, 비회원
 * 기본 이름만 언어별이다.
 */

const cowatch = { target: 'cowatch' } as const

/** 회원 토큰이 있으면 싣고, 없으면 헤더 없이 비회원으로 나간다. 같이보기 비회원 토큰은 서버가 403으로 거절해 싣지 않는다. */
const cowatchMember = {
  target: 'cowatch',
  auth: true,
  memberOnly: true,
} as const

export function tierBoardKey(boardId: string) {
  return ['tier-boards', 'detail', boardId] as const
}

export async function fetchTierBoards(
  sort: TierBoardSort,
  q: string,
  mine: boolean,
  cursor: string | null,
  signal?: AbortSignal,
) {
  const searchParams: Record<string, string> = { sort }
  if (q !== '') searchParams.q = q
  if (mine) searchParams.mine = 'true'
  if (cursor !== null) searchParams.cursor = cursor
  const body = await apiRequest('/v1/tier-boards', {
    ...(mine ? cowatchMember : cowatch),
    searchParams,
    headers: visitorIdHeaders(),
    signal,
  })
  return tierBoardPageSchema.parse(body)
}

export function tierBoardsInfiniteQueryOptions(
  sort: TierBoardSort,
  q: string,
  mine: boolean,
) {
  return infiniteQueryOptions({
    queryKey: ['tier-boards', 'list', { sort, q, mine }] as const,
    queryFn: ({ pageParam, signal }) =>
      fetchTierBoards(sort, q, mine, pageParam, signal),
    initialPageParam: null as string | null,
    getNextPageParam: (lastPage, _allPages, lastPageParam) =>
      lastPage.nextCursor === null || lastPage.nextCursor === lastPageParam
        ? undefined
        : lastPage.nextCursor,
    staleTime: 30_000,
    retry: shouldRetryCowatchQuery,
  })
}

export async function createTierBoard(title: string): Promise<string> {
  const body = await apiRequest('/v1/tier-boards', {
    ...cowatchMember,
    method: 'POST',
    body: { title },
    headers: visitorIdHeaders(),
  })
  return tierBoardRefSchema.parse(body).boardId
}

export async function fetchTierBoard(boardId: string, signal?: AbortSignal) {
  const body = await apiRequest(
    `/v1/tier-boards/${encodeURIComponent(boardId)}`,
    { ...cowatchMember, headers: visitorIdHeaders(), signal },
  )
  return tierBoardSnapshotSchema.parse(body)
}

/**
 * 스냅샷 — 다시 받기는 실시간 연결·epoch 변경·대기 초과 때만이다(SPEC-FDH-392-board-web §3). 창 포커스마다 받으면
 * 이벤트보다 늦은 스냅샷이 끼어든다(합칠 때 seq로 막지만 요청 자체가 쓸모없다).
 */
export function tierBoardQueryOptions(boardId: string) {
  return queryOptions({
    queryKey: tierBoardKey(boardId),
    queryFn: ({ signal }) => fetchTierBoard(boardId, signal),
    staleTime: Infinity,
    refetchOnWindowFocus: false,
    retry: shouldRetryCowatchQuery,
  })
}

export async function renameTierBoard(boardId: string, title: string) {
  const body = await apiRequest(
    `/v1/tier-boards/${encodeURIComponent(boardId)}`,
    {
      ...cowatchMember,
      method: 'PATCH',
      body: { title },
      headers: visitorIdHeaders(),
    },
  )
  return tierBoardTitleSchema.parse(body).title
}

export async function updateTierBoardSettings(
  boardId: string,
  change: { isPrivate?: boolean; isLocked?: boolean },
) {
  const body = await apiRequest(
    `/v1/tier-boards/${encodeURIComponent(boardId)}/settings`,
    {
      ...cowatchMember,
      method: 'PATCH',
      body: change,
      headers: visitorIdHeaders(),
    },
  )
  return tierBoardSettingsSchema.parse(body)
}

export async function setTierBoardLike(boardId: string, liked: boolean) {
  const body = await apiRequest(
    `/v1/tier-boards/${encodeURIComponent(boardId)}/like`,
    {
      ...cowatch,
      method: liked ? 'PUT' : 'DELETE',
      headers: visitorIdHeaders(),
    },
  )
  return tierBoardLikeSchema.parse(body)
}

// ── 댓글 ──

export function tierCommentsKey(boardId: string, authScope: AuthScope) {
  return ['tier-comments', boardId, authScope] as const
}

async function fetchTierCommentPage(
  boardId: string,
  before: number | null,
  signal?: AbortSignal,
) {
  const body = await apiRequest(
    `/v1/tier-boards/${encodeURIComponent(boardId)}/comments`,
    {
      ...cowatchMember,
      searchParams: before === null ? {} : { before: String(before) },
      headers: visitorIdHeaders(),
      signal,
    },
  )
  return tierCommentPageSchema.parse(body)
}

/** 최상위 댓글 최신순 쪽 — 쪽 키는 서버가 준 `nextBefore`다. 로그인이 바뀌면 `mine`이 달라 키가 갈린다. */
export function tierCommentsInfiniteQueryOptions(
  boardId: string,
  authScope: AuthScope,
) {
  return infiniteQueryOptions({
    queryKey: tierCommentsKey(boardId, authScope),
    queryFn: ({ pageParam, signal }) =>
      fetchTierCommentPage(boardId, pageParam, signal),
    initialPageParam: null as number | null,
    getNextPageParam: (lastPage) => lastPage.nextBefore ?? undefined,
    staleTime: Infinity,
    refetchOnWindowFocus: false,
    retry: shouldRetryCowatchQuery,
  })
}

/** `after`보다 새 최상위 댓글(최신순 최대 50) — 「새 댓글 N개 불러오기」. */
export async function fetchNewTierComments(boardId: string, after: number) {
  const body = await apiRequest(
    `/v1/tier-boards/${encodeURIComponent(boardId)}/comments`,
    {
      ...cowatchMember,
      searchParams: { after: String(after) },
      headers: visitorIdHeaders(),
    },
  )
  return tierNewCommentsSchema.parse(body)
}

/** `after`보다 뒤의 답글(오래된순 최대 50) — `after`가 없으면 처음부터다(서버는 0 이하를 받지 않는다). */
export async function fetchTierReplies(
  commentId: number,
  after: number | null,
) {
  const body = await apiRequest(`/v1/tier-comments/${commentId}/replies`, {
    ...cowatchMember,
    searchParams: after === null ? {} : { after: String(after) },
    headers: visitorIdHeaders(),
  })
  return tierRepliesSchema.parse(body)
}

export interface TierCommentInput {
  parentId: number | null
  body: string
  /** 비회원만 — 회원이면 싣지 않는다. */
  guest?: { name: string; password: string }
}

export async function postTierComment(
  boardId: string,
  input: TierCommentInput,
) {
  const body: Record<string, unknown> = { body: input.body }
  if (input.parentId !== null) body.parentId = input.parentId
  if (input.guest) {
    body.guestName = input.guest.name
    body.password = input.guest.password
  }
  const response = await apiRequest(
    `/v1/tier-boards/${encodeURIComponent(boardId)}/comments`,
    {
      ...cowatchMember,
      method: 'POST',
      body,
      headers: visitorIdHeaders(),
    },
  )
  // 답글을 쓰면 답글 모양(답글 수·답글 목록 없음)이 올 수 있어 넓은 쪽으로 읽는다.
  return input.parentId === null
    ? tierCommentSchema.parse(response)
    : tierReplySchema.parse(response)
}

export async function deleteTierComment(commentId: number, password?: string) {
  await apiRequest(`/v1/tier-comments/${commentId}/deletion`, {
    ...cowatchMember,
    method: 'POST',
    body: password === undefined ? {} : { password },
    headers: visitorIdHeaders(),
  })
}

export async function reportTierComment(
  commentId: number,
  reason: TierReportReason,
  reasonText: string | null,
) {
  await apiRequest(`/v1/tier-comments/${commentId}/reports`, {
    ...cowatchMember,
    method: 'POST',
    body: reasonText === null ? { reason } : { reason, reasonText },
    headers: visitorIdHeaders(),
  })
}

export async function reportTierChat(
  boardId: string,
  messageId: string,
  reason: TierReportReason,
  reasonText: string | null,
) {
  await apiRequest(`/v1/tier-boards/${boardId}/chat/${messageId}/reports`, {
    ...cowatchMember,
    method: 'POST',
    body: reasonText === null ? { reason } : { reason, reasonText },
    headers: visitorIdHeaders(),
  })
}

// ── core-api 비회원 기본 이름 ──

/** core-api 공통 요청 언어 판정이 `Accept-Language` 다음으로 보는 화면 표시 언어 헤더. */
export const DISPLAY_LANGUAGE_HEADER = 'X-Yris-Display-Language'

/**
 * 비회원 기본 이름 하나 — 응답 헤더의 방문자 번호는 공용 요청 함수가 사본으로 적는다(SPEC-FDH-392-nickname-api).
 * 한 탭에서 한 번만 받는다.
 *
 * 이름의 언어는 서버가 브라우저가 붙인 `Accept-Language`로 먼저 정한다. 그 헤더가 없거나 깨졌을 때를 위해 화면 표시
 * 언어를 표시 언어 헤더와 `lang`에 함께 싣는다.
 */
export function visitorNicknameQueryOptions(lang: Language) {
  return queryOptions({
    queryKey: ['visitor-nickname', lang] as const,
    queryFn: async () =>
      visitorNicknameSchema.parse(
        await apiRequest('/v1/visitors/nicknames/random', {
          searchParams: { lang },
          headers: { [DISPLAY_LANGUAGE_HEADER]: lang },
        }),
      ).nickname,
    staleTime: Infinity,
    retry: false,
  })
}
