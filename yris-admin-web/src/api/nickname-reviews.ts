import { keepPreviousData, queryOptions } from '@tanstack/react-query'
import { apiRequest } from '@/lib/fetch-client'
import {
  nicknameReviewPageSchema,
  nicknameReviewRowSchema,
} from '@/schemas/nickname-reviews'
import type {
  NicknameReviewConfirmRequest,
  NicknameReviewFilter,
  NicknameReviewPage,
  NicknameReviewQuery,
} from '@/schemas/nickname-reviews'

/**
 * 닉네임 검토 API (짝: `schemas/nickname-reviews.ts`).
 *
 * 목록 조회는 기록을 남기지 않는 GET이라 들어올 때마다 다시 받아도 된다(아래 `staleTime`). 확인 뒤에는
 * 접두 `nickname-reviews` 전체를 무효로 해, 지금 보는 거르기는 바로 다시 받는다.
 */

/**
 * 쪽 크기 — 늘 싣는다(서버 기본 20 · 상한 100). 화면의 범위 줄은 이 값이 아니라 응답 `size`를 쓴다.
 */
export const NICKNAME_REVIEW_PAGE_SIZE = 20

export function fetchNicknameReviews(
  query: NicknameReviewQuery,
  signal?: AbortSignal,
) {
  const params = new URLSearchParams({
    status: query.status,
    page: String(query.page),
    size: String(query.size),
  })
  return apiRequest(`/v1/nickname-reviews?${params.toString()}`, {
    schema: nicknameReviewPageSchema,
    signal,
  })
}

/**
 * 목록 한 쪽과 그 쪽을 받은 조건.
 *
 * 거르기나 쪽을 옮기는 동안에는 이전 응답이 자리를 지킨다(`keepPreviousData`). 그동안 빈 목록 안내와
 * 쪽 되돌림이 **보이는 행이 나온 조건**을 따라야 하므로 조건을 함께 들고 다닌다(회원 목록 선례).
 */
export interface NicknameReviewPageResult {
  request: NicknameReviewQuery
  response: NicknameReviewPage
}

export function nicknameReviewPageQueryOptions(condition: {
  status: NicknameReviewFilter
  page: number
}) {
  const query: NicknameReviewQuery = {
    status: condition.status,
    page: condition.page,
    size: NICKNAME_REVIEW_PAGE_SIZE,
  }
  return queryOptions({
    queryKey: ['nickname-reviews', query] as const,
    queryFn: async ({ signal }): Promise<NicknameReviewPageResult> => ({
      request: query,
      response: await fetchNicknameReviews(query, signal),
    }),
    /**
     * 들어올 때마다 다시 받는다. 행 상태는 이 화면 밖에서도 바뀐다 — 회원 상세에서 닉네임을 바꾸면
     * 서버가 그 행을 확인됨으로 돌리고, 다른 어드민도 확인한다. 상세에 다녀온 뒤 60초 캐시를 그대로
     * 보이면 이미 처리한 행이 미확인으로 남는다. 받는 동안에는 들고 있던 행을 먼저 보인다.
     */
    staleTime: 0,
    placeholderData: keepPreviousData,
  })
}

/**
 * 「문제없음 확인」. 이미 확인됨이면 서버가 같은 행을 그대로 준다(멱등) — 결과를 모르는 실패 뒤에
 * 다시 눌러도 안전하다.
 */
export function confirmNicknameReview(
  uid: string,
  body: NicknameReviewConfirmRequest,
) {
  return apiRequest(`/v1/nickname-reviews/${encodeURIComponent(uid)}/confirm`, {
    method: 'POST',
    body,
    schema: nicknameReviewRowSchema,
  })
}
