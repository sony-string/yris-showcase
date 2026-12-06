import { queryOptions } from '@tanstack/react-query'
import { apiRequest } from '@/lib/fetch-client'
import { dashboardSummarySchema } from '@/schemas/dashboard'
import { DASHBOARD_POLL_INTERVAL_MS } from './polling'

/** 응답 검증은 래퍼가 넘겨받은 스키마로 끝낸다 — 네트워크 경계에 파싱 없는 통로를 두지 않는다. */
export function fetchDashboardSummary() {
  return apiRequest('/v1/dashboard/summary', {
    schema: dashboardSummarySchema,
  })
}

export const dashboardSummaryQueryOptions = queryOptions({
  queryKey: ['dashboard', 'summary'],
  queryFn: fetchDashboardSummary,
  refetchInterval: DASHBOARD_POLL_INTERVAL_MS,
  // 목록과 같은 이유로 전역 기본값 60초를 내린다 — 폴링으로 사는 값이라 캐시를 신선하다고
  // 보면 타일과 목록이 서로 다른 시점을 말한다.
  staleTime: 0,
})
