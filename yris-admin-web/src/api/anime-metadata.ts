import { queryOptions } from '@tanstack/react-query'
import { apiRequest, apiSend } from '@/lib/fetch-client'
import {
  animeMetadataSummarySchema,
  episodeApplyResultSchema,
  episodeMetadataListSchema,
  sourceMappingListSchema,
} from '@/schemas/anime-metadata'

/**
 * 작품 회차 메타 탭 조회 3종·쓰기 4종.
 *
 * **폴링을 두지 않는다** — 값을 바꾸는 주체가 화면 앞의 그 어드민뿐이라 주기 조회로 얻을 것이
 * 없다(ARCH §5). 대신 쓰기가 성공하면 그 작품의 조회 3종을 무효화해 다시 읽는다.
 *
 * **목록 2종에 쪽 파라미터가 없다.** 서버가 전량을 내리고 화면이 쪽을 나눈다 — 그래야 「처리
 * 대상만」 기본 상태에서도 쪽마다 보이는 행 수가 일정하다.
 *
 * 요청은 전부 공용 fetch 래퍼를 지난다 — 직접 `fetch`를 부르면 `credentials: 'include'`와
 * 401 세션 종료가 함께 빠진다.
 */

/** 회차 제목의 두 칸. 와이어 값이 그대로라 화면이 다시 옮기지 않는다. */
export type EpisodeTitleField = 'en' | 'ko'

export function fetchAnimeMetadataSummary(animeId: string) {
  return apiRequest(`/v1/anime/${animeId}/metadata`, {
    schema: animeMetadataSummarySchema,
  })
}

export function animeMetadataSummaryQueryOptions(animeId: string) {
  return queryOptions({
    queryKey: ['anime', animeId, 'metadata'] as const,
    queryFn: () => fetchAnimeMetadataSummary(animeId),
  })
}

export function fetchEpisodeMetadataList(animeId: string) {
  return apiRequest(`/v1/anime/${animeId}/metadata/episodes`, {
    schema: episodeMetadataListSchema,
  })
}

export function episodeMetadataListQueryOptions(animeId: string) {
  return queryOptions({
    queryKey: ['anime', animeId, 'metadata-episodes'] as const,
    queryFn: () => fetchEpisodeMetadataList(animeId),
  })
}

export function fetchSourceMappingList(animeId: string) {
  return apiRequest(`/v1/anime/${animeId}/metadata/source-mappings`, {
    schema: sourceMappingListSchema,
  })
}

export function sourceMappingListQueryOptions(animeId: string) {
  return queryOptions({
    queryKey: ['anime', animeId, 'metadata-source-mappings'] as const,
    queryFn: () => fetchSourceMappingList(animeId),
  })
}

/** 작품 한국어 제목 교정. 응답은 빈 바디 200이라 화면은 재조회로 값을 다시 읽는다. */
export function correctAnimeTitleKo(animeId: string, value: string) {
  return apiSend(`/v1/anime/${animeId}/metadata/title-ko`, {
    method: 'PUT',
    body: { value: value.trim() },
  })
}

/**
 * 회차 제목 한 칸 교정 — **한 요청이 한 칸을 확정한다**.
 *
 * 두 칸을 고쳤으면 호출도 두 번이다. 한 요청에 묶으면 한 칸이 실패했을 때 다른 칸의 결과가 그
 * 실패에 가려진다(US-2.2).
 */
export function correctEpisodeTitle(
  animeId: string,
  episodeOrdinal: number,
  field: EpisodeTitleField,
  value: string,
) {
  return apiSend(`/v1/anime/${animeId}/metadata/episodes/${episodeOrdinal}`, {
    method: 'PUT',
    body: { field, value: value.trim() },
  })
}

/** 수집분 운영 DB 반영. 대상은 서버가 두 표면을 맞춰 고르므로 본문이 없다. */
export function applyCollectedEpisodeTitles(animeId: string) {
  return apiRequest(`/v1/anime/${animeId}/metadata/episodes/apply`, {
    method: 'POST',
    schema: episodeApplyResultSchema,
  })
}

/**
 * 소스 매핑 확정 — 즉시 반영이 아니라 명령 적재다.
 *
 * 소스측 키는 경로가, 소스 이름은 본문이 나른다. 목록 행이 준 두 값을 그대로 되돌려주는 형태라
 * 화면이 소스 이름을 지어내지 않는다.
 */
export function confirmSourceMapping(
  animeId: string,
  sourceKey: string,
  source: string,
  episodeOrdinal: number,
) {
  return apiSend(
    `/v1/anime/${animeId}/metadata/source-mappings/${encodeURIComponent(sourceKey)}/confirm`,
    { method: 'POST', body: { source, episodeOrdinal } },
  )
}
