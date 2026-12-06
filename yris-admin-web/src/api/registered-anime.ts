import { queryOptions } from '@tanstack/react-query'
import { apiRequest } from '@/lib/fetch-client'
import { registeredAnimeListSchema } from '@/schemas/registered-anime'

export function fetchRegisteredAnimeList() {
  return apiRequest('/v1/anime/registered', {
    schema: registeredAnimeListSchema,
  })
}

export const registeredAnimeListQueryOptions = queryOptions({
  queryKey: ['anime', 'registered'],
  queryFn: fetchRegisteredAnimeList,
  // 주기 갱신이 없는 화면이라 다시 들어오는 것이 유일한 자동 최신화 수단이다. 그동안 다른
  // 어드민이 발주하거나 작품을 철회했을 수 있어, 캐시가 아직 신선해도 진입마다 다시 받는다.
  refetchOnMount: 'always',
})
