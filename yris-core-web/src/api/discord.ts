import { queryOptions } from '@tanstack/react-query'
import { apiRequest } from '@/lib/api-client'
import { discordSchema } from '@/schemas/discord'

/**
 * 디스코드 초대 링크 조회 (SPEC-FDH-404 §3 · 짝: `schemas/discord.ts`, 목: `mocks/handlers.ts`).
 *
 * cowatch-api의 공개 조회라 토큰을 싣지 않는다. 헤더가 모든 화면에서 읽으므로 5분 동안은 다시 묻지 않는다 —
 * 어드민이 링크를 바꾸면 늦어도 5분 뒤(또는 새로 고침) 반영된다. 실패 재시도 1회는 공용 `queryClient` 기본값이다.
 */
export function discordQueryOptions() {
  return queryOptions({
    queryKey: ['discord'] as const,
    queryFn: async ({ signal }) =>
      discordSchema.parse(
        await apiRequest('/v1/discord', {
          auth: false,
          target: 'cowatch',
          signal,
        }),
      ),
    staleTime: 5 * 60_000,
  })
}
