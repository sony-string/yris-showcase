import { queryOptions } from '@tanstack/react-query'
import { apiRequest } from '@/lib/api-client'
import { trendingSchema } from '@/schemas/trending'
import type { Language } from '@/lib/i18n'

/**
 * 지금 많이 보는 가이드 조회 (SPEC-FDH-401 §7 · 짝: `schemas/trending.ts`, 목: `mocks/trending.ts`).
 *
 * 인증과 무관한 공개 응답이라 토큰을 싣지 않는다. 메인·가이드 목록·가이드 페이지가 같은 키를 써서 한 번만
 * 받고, 서버가 5분마다 다시 계산하므로 1분 동안은 받은 값을 그대로 쓴다.
 */
export async function fetchTrending(lang: Language) {
  return trendingSchema.parse(
    await apiRequest('/v1/anime/trending', {
      auth: false,
      searchParams: { lang },
    }),
  )
}

export function trendingQueryOptions(lang: Language) {
  return queryOptions({
    queryKey: ['trending', lang] as const,
    queryFn: () => fetchTrending(lang),
    staleTime: 60_000,
  })
}
