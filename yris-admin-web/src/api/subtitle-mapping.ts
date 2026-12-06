import { queryOptions } from '@tanstack/react-query'
import { apiRequest, apiSend } from '@/lib/fetch-client'
import { subtitleMappingListSchema } from '@/schemas/subtitle-mapping'

/**
 * 자막 매핑 탭 조회 1종·쓰기 1종 (SPEC-FDH-142-web §3).
 *
 * 쓰기는 **즉시 쓰기**다(명령 큐 비경유 — ARCH §5). 성공하면 이 조회를 무효화해 다시 읽는 것이
 * 반영 확인의 전부라, 낙관적 업데이트도 폴링도 없다. 부재 후보 걷힘도 같은 재조회로 보인다(FR-4).
 */

export function fetchSubtitleMappings(animeId: string) {
  return apiRequest(`/v1/anime/${animeId}/subtitle-mappings`, {
    schema: subtitleMappingListSchema,
  })
}

export function subtitleMappingsQueryOptions(animeId: string) {
  return queryOptions({
    queryKey: ['anime', animeId, 'subtitle-mappings'] as const,
    queryFn: () => fetchSubtitleMappings(animeId),
  })
}

/**
 * 회차에 자막 파일 주소를 직접 매단다 — 재매핑도 같은 호출이다(회차 고정 키 멱등이라 PUT).
 *
 * 주소 값 검증을 여기서 하지 않는다 — 빈 값·스킴 위반은 계약 거부(409)의 `detail`이 사유를
 * 나른다(ARCH §5 — 같은 규칙을 두 벌 유지하지 않는다). 화면 측 선차단 두 개는 행 컴포넌트 몫이다.
 */
export function mapSubtitleFile(
  animeId: string,
  episodeOrdinal: number,
  fileUrl: string,
) {
  return apiSend(`/v1/anime/${animeId}/subtitle-mappings/${episodeOrdinal}`, {
    method: 'PUT',
    body: { fileUrl },
  })
}
