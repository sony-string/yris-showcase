import { queryOptions } from '@tanstack/react-query'
import { apiRequest, apiSend } from '@/lib/fetch-client'
import {
  characterListSchema,
  decisionCreatedSchema,
} from '@/schemas/characters'
import type { CharacterDecision } from '@/schemas/characters'

/**
 * 등장인물 탭의 조회 1종·쓰기 2종 (SPEC-FDH-355-identity-api §3.1~§3.3).
 *
 * 목록은 작품 전량을 한 번에 받는다 — 이름 검색·신호 칩·「반영 대기 결정만」은 받은 배열 위의 계산이라
 * 좁혀도 네트워크가 돌지 않는다. 작품 번호는 키에 늘 숫자로 싣는다.
 */

export function charactersQueryKey(animeId: number) {
  return ['anime', animeId, 'characters'] as const
}

export function fetchCharacters(animeId: number) {
  return apiRequest(`/v1/anime/${animeId}/characters`, {
    schema: characterListSchema,
  })
}

export function charactersQueryOptions(animeId: number) {
  return queryOptions({
    queryKey: charactersQueryKey(animeId),
    queryFn: () => fetchCharacters(animeId),
  })
}

/** 결정·반대 결정 적재 — 성공(200)이면 명령 번호가 온다. 사유는 공백을 뺀 값을 받는다. */
export function postCharacterDecision(
  animeId: number,
  decision: CharacterDecision,
  reason: string,
) {
  return apiRequest(`/v1/anime/${animeId}/character-decisions`, {
    method: 'POST',
    body: { ...decision, reason },
    schema: decisionCreatedSchema,
  })
}

/** 반영 대기 결정 취소 — 성공은 200 빈 바디다. 이미 취소된 명령도 성공이다(계약의 멱등). */
export function cancelCharacterDecision(
  animeId: number,
  commandId: string,
  reason: string,
) {
  return apiSend(
    `/v1/anime/${animeId}/character-decisions/${commandId}/cancel`,
    { method: 'POST', body: { reason } },
  )
}
