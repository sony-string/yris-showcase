import { queryOptions } from '@tanstack/react-query'
import { apiRequest } from '@/lib/fetch-client'
import {
  animeSeasonListSchema,
  animeSeasonSchema,
} from '@/schemas/anime-seasons'

/**
 * 시즌 조회·시작 번호 저장 (ARCH-FDH-371 §5).
 *
 * 조회 하나가 「회차」 탭 설정 영역과 회차 표기 병기 네 곳을 함께 먹인다(D-5) — 저장 뒤 이 키
 * 하나만 무효화하면 다섯 자리가 같이 바뀐다.
 */

/**
 * 키의 작품 번호는 문자열로 맞춘다 — 회차 탭·블록 뷰는 주소의 문자열을, 공개 탭·노출 설정은
 * 숫자를 들고 있다. 타입이 갈리면 같은 조회가 캐시 둘로 나뉘어 저장 뒤 한쪽만 바뀐다.
 */
export function animeSeasonsQueryOptions(animeId: string | number) {
  return queryOptions({
    queryKey: ['anime', String(animeId), 'seasons'] as const,
    queryFn: () =>
      apiRequest(`/v1/anime/${animeId}/seasons`, {
        schema: animeSeasonListSchema,
      }),
  })
}

/** 시즌 시작 번호 저장. 게시 없이 서빙 DB에 바로 쓰인다. */
export function saveDisplayStartNumber(
  animeId: string | number,
  seasonNumber: number,
  displayStartNumber: number,
) {
  return apiRequest(
    `/v1/anime/${animeId}/seasons/${seasonNumber}/display-start`,
    {
      method: 'PUT',
      body: { displayStartNumber },
      schema: animeSeasonSchema,
    },
  )
}
