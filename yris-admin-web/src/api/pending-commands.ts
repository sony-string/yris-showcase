import { queryOptions } from '@tanstack/react-query'
import { apiRequest } from '@/lib/fetch-client'
import { pendingCommandListSchema } from '@/schemas/pending-command'

export function fetchPendingCommands(animeId: number | string) {
  return apiRequest(`/v1/anime/${Number(animeId)}/pending-commands`, {
    schema: pendingCommandListSchema,
  })
}

/**
 * 작품 축 조회라 키에 작품이 들어간다. 개요 탭도 같은 키를 쓰므로 두 화면이 캐시를 나눠 쓴다 —
 * 그래서 키의 작품 값을 숫자로 정규화한다(라우트 파라미터는 문자열로 오고, '23'과 23이 다른
 * 키가 되면 나눠 쓴다는 약속이 조용히 깨진다).
 *
 * 폼은 「특정 명령만」을 고른 뒤에야 이 훅을 마운트한다 — 마운트 시점이 곧 지연 조회 시점이라
 * 별도 enabled 조건을 두지 않는다. 개요 카드의 상시 폴링은 카드 쪽이 옵션 위에 얹는다.
 */
export function pendingCommandsQueryOptions(animeId: number | string) {
  const id = Number(animeId)
  return queryOptions({
    queryKey: ['anime', id, 'pending-commands'],
    queryFn: () => fetchPendingCommands(id),
  })
}
