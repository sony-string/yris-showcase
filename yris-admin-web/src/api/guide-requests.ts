import { queryOptions } from '@tanstack/react-query'
import { apiRequest } from '@/lib/fetch-client'
import {
  guideRequestListSchema,
  type GuideRequestSort,
  type GuideRequestStatusFilter,
} from '@/schemas/guide-requests'

/**
 * 가이드 요청 집계 API (짝: `schemas/guide-requests.ts`).
 *
 * 조건 둘을 **언제나 값으로 싣는다.** 서버 기본값과 같은 값이라도 생략하지 않는 것은, 화면이
 * 무엇을 보고 있는지를 요청만 보고도 알 수 있어야 하기 때문이다 — 기본값이 한쪽에서만 바뀌면
 * 생략된 요청은 조용히 다른 목록을 받는다.
 */

export interface GuideRequestFilter {
  status: GuideRequestStatusFilter
  sort: GuideRequestSort
}

export function fetchGuideRequests(
  filter: GuideRequestFilter,
  signal?: AbortSignal,
) {
  const params = new URLSearchParams({
    status: filter.status,
    sort: filter.sort,
  })
  return apiRequest(`/v1/guide-requests?${params.toString()}`, {
    schema: guideRequestListSchema,
    signal,
  })
}

export function guideRequestListQueryOptions(filter: GuideRequestFilter) {
  return queryOptions({
    // 조건이 키에 들어가 조건별로 캐시가 나뉜다 — 뒤로 가기가 이전 조건의 목록을 바로 되살린다.
    queryKey: ['guide-requests', filter] as const,
    queryFn: ({ signal }) => fetchGuideRequests(filter, signal),
  })
}
