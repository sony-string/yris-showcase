import { infiniteQueryOptions, queryOptions } from '@tanstack/react-query'
import { shouldRetryCowatchQuery } from '@/api/cowatch-rooms'
import { apiRequest } from '@/lib/api-client'
import {
  cowatchTitleDetailSchema,
  cowatchTitlePageSchema,
} from '@/schemas/cowatch'

/**
 * 같이보기 작품 목록·상세 — 방 만들기의 작품 자동완성과 회차 범위가 읽는다.
 *
 * 같이보기가 지원하는 작품만 온다. 인증은 필요 없다(비회원도 볼 수 있는 목록이다).
 */

// STUB(FDH-230): 이 두 엔드포인트(`GET /v1/cowatch/titles`·`/v1/cowatch/titles/{id}`)는 같이보기 작품·회차
// 조회를 맡은 FDH-230(yris-docs #177 SPEC api·계약 6-1)의 서버 구현이다. 아직 cowatch-api에 없어서 지금은
// 목 핸들러(`mocks/handlers.ts`의 같은 경로)가 임시 구현이고, 운영에서는 방 만들기 작품 자동완성이 동작하지
// 않는다. · 회수조건: FDH-230 서버 API가 배포되면 응답을 `cowatchTitlePageSchema`·`cowatchTitleDetailSchema`와
// 대조하고 이 주석을 지운다.

export function cowatchTitleSearchInfiniteOptions(query: string) {
  const trimmed = query.trim()
  return infiniteQueryOptions({
    queryKey: ['cowatch-titles', 'search', trimmed] as const,
    queryFn: async ({ pageParam, signal }) => {
      const searchParams: Record<string, string> = { page: String(pageParam) }
      // 검색어가 없으면 작품명 순 첫 목록이다.
      if (trimmed !== '') searchParams.query = trimmed
      return cowatchTitlePageSchema.parse(
        await apiRequest('/v1/cowatch/titles', {
          auth: false,
          target: 'cowatch',
          searchParams,
          signal,
        }),
      )
    },
    initialPageParam: 1,
    getNextPageParam: (lastPage) =>
      lastPage.page * lastPage.size < lastPage.total
        ? lastPage.page + 1
        : undefined,
    retry: shouldRetryCowatchQuery,
  })
}

export function cowatchTitleDetailQueryOptions(cowatchTitleId: number) {
  return queryOptions({
    queryKey: ['cowatch-titles', 'detail', cowatchTitleId] as const,
    queryFn: async ({ signal }) =>
      cowatchTitleDetailSchema.parse(
        await apiRequest(`/v1/cowatch/titles/${cowatchTitleId}`, {
          auth: false,
          target: 'cowatch',
          signal,
        }),
      ),
    retry: shouldRetryCowatchQuery,
  })
}
