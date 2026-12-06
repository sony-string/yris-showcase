import { infiniteQueryOptions, queryOptions } from '@tanstack/react-query'
import { apiRequest, apiSend } from '@/lib/fetch-client'
import {
  createdTierItemSchema,
  tierBoardPageSchema,
  tierBoardSchema,
  tierChatReportPageSchema,
  tierCommentPageSchema,
  tierItemPageSchema,
  tierPosterUploadSchema,
  tierReportPageSchema,
  tierTmdbPostersSchema,
} from '@/schemas/tier-list'
import type {
  TierCommentStatus,
  TierItemPage,
  TierItemStatus,
  TierReportStatus,
} from '@/schemas/tier-list'

/**
 * 온라인 애니 티어표 어드민 API 16개 (짝: `schemas/tier-list.ts` · ARCH-FDH-392 §5 「REST — admin-api」).
 *
 * 명령은 함수를 직접 부르고, 끝나면 부른 쪽이 `TIER_LIST_KEY` 접두를 통째로 무효로 한다 — 댓글 삭제가 신고
 * 묶음을, 신고 처리가 댓글 목록을, 티어표 제목 바꾸기가 댓글·신고의 티어표 이름을 바꾸므로 따로 무효로 하면
 * 하나씩 빠뜨린다.
 */

const BASE = '/v1/tier-list'

export const TIER_LIST_KEY = ['tier-list'] as const

/** 한 쪽에 받는 수 — 작품 풀 이어 받기와 댓글·신고 「더 보기」가 같이 쓴다. */
export const TIER_PAGE_SIZE = 50

function fetchTierItemPage(page: number, signal?: AbortSignal) {
  return apiRequest(`${BASE}/items?page=${page}&size=${TIER_PAGE_SIZE}`, {
    schema: tierItemPageSchema,
    signal,
  })
}

/**
 * 작품 풀 전부 — 순서 저장이 DELETED 아닌 작품 전부를 받으므로 화면이 한 번에 다 든다(작품 풀 ~200개).
 * 첫 쪽의 `counts.all`로 남은 쪽 수를 알고 한꺼번에 받는다. 그사이 작품이 늘어 같은 작품이 두 쪽에
 * 걸치면 한 번만 둔다.
 */
export async function fetchAllTierItems(
  signal?: AbortSignal,
): Promise<TierItemPage> {
  const first = await fetchTierItemPage(1, signal)
  const pageCount = Math.ceil(first.counts.all / TIER_PAGE_SIZE)
  const rest = await Promise.all(
    Array.from({ length: Math.max(0, pageCount - 1) }, (_, index) =>
      fetchTierItemPage(index + 2, signal),
    ),
  )
  const byId = new Map(
    [first, ...rest]
      .flatMap((page) => page.items)
      .map((item) => [item.id, item]),
  )
  return { ...first, items: [...byId.values()] }
}

export function tierItemsQueryOptions() {
  return queryOptions({
    queryKey: [...TIER_LIST_KEY, 'items'] as const,
    queryFn: ({ signal }) => fetchAllTierItems(signal),
  })
}

/** 맨 뒤 ACTIVE로 붙는다. `animeId`의 가이드 커버가 있으면 서버가 포스터로 복사한다. */
export function createTierItem(input: {
  title: string
  animeId: number | null
}) {
  return apiRequest(`${BASE}/items`, {
    method: 'POST',
    body: { title: input.title, animeId: input.animeId ?? undefined },
    schema: createdTierItemSchema,
  })
}

export function updateTierItem(
  id: number,
  patch: { title?: string; status?: TierItemStatus },
) {
  return apiSend(`${BASE}/items/${id}`, { method: 'PATCH', body: patch })
}

export function deleteTierItem(id: number) {
  return apiSend(`${BASE}/items/${id}`, { method: 'DELETE' })
}

/** DELETED 아닌 작품 전부를 새 순서로 — 집합이 다르면 409 `order-mismatch`. */
export function saveTierItemOrder(itemIds: number[]) {
  return apiSend(`${BASE}/items/order`, { method: 'PUT', body: { itemIds } })
}

/** 파트 이름 `file` — `FormData`를 그대로 넘겨야 래퍼가 boundary를 브라우저에 맡긴다. */
export function uploadTierItemPoster(id: number, file: File) {
  const body = new FormData()
  body.append('file', file)
  return apiRequest(`${BASE}/items/${id}/poster`, {
    method: 'PUT',
    body,
    schema: tierPosterUploadSchema,
  })
}

/** TMDB 검색은 같은 검색어면 이 화면 동안 다시 묻지 않는다. 무효화 접두(`TIER_LIST_KEY`) 밖에 둔다. */
export function tierTmdbPostersQueryOptions(query: string) {
  return queryOptions({
    queryKey: ['tier-list-tmdb-posters', query] as const,
    queryFn: ({ signal }) =>
      apiRequest(`${BASE}/tmdb-posters?query=${encodeURIComponent(query)}`, {
        schema: tierTmdbPostersSchema,
        signal,
      }),
    enabled: query.length > 0,
    staleTime: Infinity,
    retry: false,
    refetchOnWindowFocus: false,
  })
}

function pageQuery(
  page: number,
  conditions: Record<string, string | undefined>,
) {
  const params = new URLSearchParams({
    page: String(page),
    size: String(TIER_PAGE_SIZE),
  })
  for (const [key, value] of Object.entries(conditions)) {
    if (value !== undefined) params.set(key, value)
  }
  return params.toString()
}

/** 받은 수가 `total`보다 적을 때만 다음 쪽이 있다. */
function nextPage<T>(
  last: { total: number },
  pages: T[],
  countOf: (page: T) => number,
) {
  const loaded = pages.reduce((sum, page) => sum + countOf(page), 0)
  return loaded < last.total ? pages.length + 1 : undefined
}

export function tierBoardsQueryOptions(filter: { q?: string }) {
  return infiniteQueryOptions({
    queryKey: [...TIER_LIST_KEY, 'boards', filter] as const,
    queryFn: ({ pageParam, signal }) =>
      apiRequest(`${BASE}/boards?${pageQuery(pageParam, { ...filter })}`, {
        schema: tierBoardPageSchema,
        signal,
      }),
    initialPageParam: 1,
    getNextPageParam: (last, pages) =>
      nextPage(last, pages, (page) => page.boards.length),
  })
}

/**
 * 제목 간편 변경 — 서버가 「멋진 티어표」 뒤에 전체 공통 번호를 붙여 바뀐 줄을 돌려준다. 보고 있는 티어표에는
 * 다시 열 때 반영되고, 주인은 그 뒤에도 제목을 다시 고칠 수 있다.
 */
export function renameTierBoardToDefault(boardId: string) {
  return apiRequest(
    `${BASE}/boards/${encodeURIComponent(boardId)}/default-title`,
    { method: 'POST', schema: tierBoardSchema },
  )
}

/** 제목 직접 입력 — 주인 수정과 같은 규칙(앞뒤 공백을 뺀 1~40자)이고 바뀐 줄을 돌려준다. */
export function renameTierBoard(boardId: string, title: string) {
  return apiRequest(`${BASE}/boards/${encodeURIComponent(boardId)}`, {
    method: 'PATCH',
    body: { title },
    schema: tierBoardSchema,
  })
}

/** 티어표 삭제 — 목록과 링크에서 사라지고, 보고 있는 티어표에는 다시 열 때 반영된다. 댓글과 신고는 어드민에 남는다. */
export function deleteTierBoard(boardId: string) {
  return apiSend(`${BASE}/boards/${encodeURIComponent(boardId)}`, {
    method: 'DELETE',
  })
}

export interface TierCommentFilter {
  q?: string
  status?: TierCommentStatus
}

export function tierCommentsQueryOptions(filter: TierCommentFilter) {
  return infiniteQueryOptions({
    queryKey: [...TIER_LIST_KEY, 'comments', filter] as const,
    queryFn: ({ pageParam, signal }) =>
      apiRequest(`${BASE}/comments?${pageQuery(pageParam, { ...filter })}`, {
        schema: tierCommentPageSchema,
        signal,
      }),
    initialPageParam: 1,
    getNextPageParam: (last, pages) =>
      nextPage(last, pages, (page) => page.comments.length),
  })
}

/** 관리자 삭제 — 이미 지운 댓글이어도 200이다. 보고 있는 티어표에는 다시 불러올 때 반영된다(LD-9). */
export function deleteTierComment(id: number) {
  return apiSend(`${BASE}/comments/${id}/deletion`, { method: 'POST' })
}

export function tierReportsQueryOptions(status: TierReportStatus) {
  return infiniteQueryOptions({
    queryKey: [...TIER_LIST_KEY, 'reports', status] as const,
    queryFn: ({ pageParam, signal }) =>
      apiRequest(`${BASE}/reports?${pageQuery(pageParam, { status })}`, {
        schema: tierReportPageSchema,
        signal,
      }),
    initialPageParam: 1,
    getNextPageParam: (last, pages) =>
      nextPage(last, pages, (page) => page.groups.length),
  })
}

/** 「신고」 탭 숫자의 댓글 몫 — 처리 대기 첫 쪽 한 줄만 받아 `pendingTotal`을 읽는다. */
export function tierPendingReportCountQueryOptions() {
  return queryOptions({
    queryKey: [...TIER_LIST_KEY, 'reports', 'pending-count'] as const,
    queryFn: ({ signal }) =>
      apiRequest(`${BASE}/reports?status=PENDING&page=1&size=1`, {
        schema: tierReportPageSchema,
        signal,
      }),
    select: (page) => page.pendingTotal,
  })
}

/** 그 댓글의 처리 대기 신고를 모두 RESOLVED로 — `DELETE_COMMENT`면 댓글도 지운다. */
export function resolveTierReports(
  commentId: number,
  action: 'DISMISS' | 'DELETE_COMMENT',
) {
  return apiSend(`${BASE}/reports/resolve`, {
    method: 'POST',
    body: { commentId, action },
  })
}

export function tierChatReportsQueryOptions(status: TierReportStatus) {
  return infiniteQueryOptions({
    queryKey: [...TIER_LIST_KEY, 'chat-reports', status] as const,
    queryFn: ({ pageParam, signal }) =>
      apiRequest(`${BASE}/chat-reports?${pageQuery(pageParam, { status })}`, {
        schema: tierChatReportPageSchema,
        signal,
      }),
    initialPageParam: 1,
    getNextPageParam: (last, pages) =>
      nextPage(last, pages, (page) => page.groups.length),
  })
}

/** 「신고」 탭 숫자의 채팅 몫 — 댓글 쪽과 같은 방식이다. */
export function tierPendingChatReportCountQueryOptions() {
  return queryOptions({
    queryKey: [...TIER_LIST_KEY, 'chat-reports', 'pending-count'] as const,
    queryFn: ({ signal }) =>
      apiRequest(`${BASE}/chat-reports?status=PENDING&page=1&size=1`, {
        schema: tierChatReportPageSchema,
        signal,
      }),
    select: (page) => page.pendingTotal,
  })
}

/** 그 메시지의 처리 대기 신고를 모두 RESOLVED로 — 채팅 원본이 없어 지울 것은 없고 결과만 적는다. */
export function resolveTierChatReports(
  messageId: string,
  action: 'DISMISS' | 'CONFIRM',
) {
  return apiSend(`${BASE}/chat-reports/resolve`, {
    method: 'POST',
    body: { messageId, action },
  })
}
