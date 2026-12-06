import { queryOptions } from '@tanstack/react-query'
import { apiRequest } from '@/lib/api-client'
import { guideEntryHeaders, type GuideEntry } from '@/lib/guide-entry'
import type { Language } from '@/lib/i18n'
import { guideResponseSchema } from '@/schemas/guide'

/**
 * 가이드 조회 — 이 화면의 유일한 읽기(ARCH-FDH-7 §6 LD-1: 한 회차 = 한 응답).
 *
 * `auth: true`는 **optional 인증**이다: 토큰이 있으면 붙여 최근 조회 부수효과가 기록되고,
 * 없으면 익명으로 나간다(래퍼가 무토큰이면 헤더를 생략한다). 서버는 이 경로에서 401을 내지
 * 않는다(fail-open — 만료 토큰도 200 익명 강등, NFR-4).
 *
 * `entry`는 가이드에 들어온 방법이다 — 있을 때만 헤더로 싣는다(이용 기록 전용).
 */
export async function fetchGuide(
  lang: Language,
  animeId: number,
  season: number,
  episode: number,
  entry?: GuideEntry,
) {
  const body = await apiRequest(`/v1/anime/${animeId}/guide`, {
    auth: true,
    searchParams: { season: String(season), episode: String(episode), lang },
    headers: guideEntryHeaders(entry),
  })
  return guideResponseSchema.parse(body)
}

/**
 * 쿼리 키 — `lang`이 첫 가변 세그먼트라는 전역 규칙(frontend/conventions.md §6).
 * 언어 전환이 키를 갈라 재조회를 만들고, 이전 언어 본문이 잔존하지 않는다(구 D-53).
 *
 * 진입 경로는 키에 넣지 않는다 — 응답이 같은데 키가 갈리면 같은 회차를 두 번 받는다. 값은 `queryFn`
 * 안에서만 쓴다.
 */
export function guideQueryOptions(
  lang: Language,
  animeId: number,
  season: number,
  episode: number,
  entry?: GuideEntry,
) {
  // eslint-disable-next-line @tanstack/query/exhaustive-deps -- 진입 경로는 응답을 바꾸지 않는 기록용 헤더다
  return queryOptions({
    queryKey: ['guide', lang, animeId, season, episode],
    queryFn: () => fetchGuide(lang, animeId, season, episode, entry),
  })
}
