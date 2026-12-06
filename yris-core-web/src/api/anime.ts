import { queryOptions } from '@tanstack/react-query'
import { apiRequest } from '@/lib/api-client'
import { guideEntryHeaders } from '@/lib/guide-entry'
import { animeListSchema } from '@/schemas/anime'
import { useAuthStore } from '@/stores/auth-store'
import type { Language } from '@/lib/i18n'

/**
 * 작품 목록·검색 계약의 소비부 (SPEC-FDH-27-list §3 · SPEC-FDH-27-entry §3 · 짝:
 * `schemas/anime.ts`).
 *
 * 인증은 **선택적**이다 — `member` 스코프면 공용 fetch 래퍼가 `Authorization`을 붙이고 401
 * refresh 1회를 진다. 익명 요청은 무헤더로 나간다(응답은 `recentView`만 null로 축소).
 */

/**
 * queryKey의 인증 스코프 세그먼트 — **이진**이다(SPEC-FDH-27-entry E-c). 사용자 식별자를 쓰지
 * 않는 근거: 로그아웃이 `queryClient.clear()`로 전 캐시를 비워(`clearLocalSession`) `member`
 * 캐시가 사용자 간에 넘어갈 경로가 없다. auth 미확정 구간은 `anon`이다 — 조회는 auth를 기다리지
 * 않고 즉시 발사한다(ARCH LD-7).
 */
export type AuthScope = 'member' | 'anon'

export function currentAuthScope(): AuthScope {
  const state = useAuthStore.getState()
  return state.isSessionResolved && state.accessToken !== null
    ? 'member'
    : 'anon'
}

/**
 * queryKey 조립의 단일 지점(SPEC-FDH-27-list §3이 예고한 결합면 — entry가 `authScope`를 여기에
 * 더했다). `lang`이 첫 가변 세그먼트인 것은 전역 규칙(conventions.md §6 — 언어 스코프 무효화의
 * prefix 매칭). `q` 미지정은 `''`로 고정해 `undefined`와 캐시 엔트리가 갈리는 것을 막는다.
 */
export function animeListQueryKey(
  lang: Language,
  authScope: AuthScope,
  q: string,
) {
  return ['anime', lang, authScope, q] as const
}

/**
 * 작품 목록을 부른 곳 — 작품 목록 화면 밖의 소비처만 표시한다(랜딩 포스터·문의 양식 작품 검색·티어표 홍보 띠의
 * 가이드 유무). 서버 이용 기록이 작품 목록 조회와 가르는 데 쓴다.
 */
export type AnimeListEntry = 'landing' | 'inquiry_lookup' | 'tier_promo'

export async function fetchAnimeList(
  lang: Language,
  authScope: AuthScope,
  q: string,
  entry?: AnimeListEntry,
) {
  const searchParams: Record<string, string> = { lang }
  // 빈 검색어면 `q`를 붙이지 않는다(SPEC-FDH-27-list #41).
  if (q !== '') searchParams.q = q
  const body = await apiRequest('/v1/anime', {
    searchParams,
    auth: authScope === 'member',
    headers: guideEntryHeaders(entry),
  })
  // 네트워크 경계에서 Zod 검증 — required 누락은 여기서 throw한다(SPEC #8).
  return animeListSchema.parse(body)
}

/**
 * 목록·검색 공용 쿼리 정의 — 라우트 loader와 useQuery가 공유한다. 부른 곳(`entry`)은 키에 넣지 않는다 —
 * 같은 키를 60초 안에 다시 부르면 소비처가 달라도 요청이 없다.
 */
export function animeListQueryOptions(
  lang: Language,
  authScope: AuthScope,
  q: string,
  entry?: AnimeListEntry,
) {
  // eslint-disable-next-line @tanstack/query/exhaustive-deps -- 부른 곳은 응답을 바꾸지 않는 기록용 헤더다
  return queryOptions({
    queryKey: animeListQueryKey(lang, authScope, q),
    queryFn: () => fetchAnimeList(lang, authScope, q, entry),
  })
}
