import { queryOptions } from '@tanstack/react-query'
import { apiRequest } from '@/lib/api-client'
import { episodeListSchema } from '@/schemas/episodes'
import type { EpisodeDialogFrom } from '@/lib/analytics'
import type { Language } from '@/lib/i18n'

/** 회차 선택 모달을 연 곳 — 모달이 부르는 회차 목록 요청에만 싣는다(이용 기록 전용). */
export const OPEN_FROM_HEADER = 'X-Yris-Open-From'

/**
 * 회차 목록 조회 (SPEC-FDH-26-episode-dialog ED-d·ED-f) — 회차 선택 모달의 on-demand 조회.
 *
 * 무인증 공개다(회차 번호·제목은 게이팅 노출 예외 — D-22). `lang`은 queryKey 첫 가변
 * 세그먼트(D-45 4항 — 언어 스코프 무효화의 prefix 매칭).
 *
 * `auth: true`는 **optional 인증**이다: 토큰이 있으면 붙여 서버 이용 기록이 로그인 여부를 알고, 없으면
 * 익명으로 나간다. 응답은 토큰과 무관해 키에 인증 스코프를 넣지 않는다.
 *
 * `openFrom`은 회차 선택 모달을 연 곳이다 — 모달이 부를 때만 헤더로 싣는다. 키에는 넣지 않아 모달 밖
 * 소비처(회차 추론·챗봇 근거·신고 회차 칸)와 캐시를 함께 쓴다.
 */
export async function fetchEpisodes(
  animeId: number,
  lang: Language,
  openFrom?: EpisodeDialogFrom,
) {
  const body = await apiRequest(`/v1/anime/${animeId}/episodes`, {
    auth: true,
    searchParams: { lang },
    headers: openFrom === undefined ? {} : { [OPEN_FROM_HEADER]: openFrom },
  })
  return episodeListSchema.parse(body)
}

export function episodesQueryOptions(
  animeId: number,
  lang: Language,
  openFrom?: EpisodeDialogFrom,
) {
  // eslint-disable-next-line @tanstack/query/exhaustive-deps -- 연 곳은 응답을 바꾸지 않는 기록용 헤더다
  return queryOptions({
    queryKey: ['episodes', lang, animeId] as const,
    queryFn: () => fetchEpisodes(animeId, lang, openFrom),
  })
}

/**
 * 표시 회차 번호용 회차 목록(SPEC-FDH-371-core-web) — 같은 응답을 연 곳 헤더 없이 받는다.
 *
 * 키를 모달과 나눈다(마지막 세그먼트 `'display'`). 가이드 라우트가 이 키로 미리 받아도 가이드에서 처음 연 회차
 * 선택 모달은 제 키로 연 곳을 실어 묻는다. `lang`이 첫 가변 세그먼트라 언어 스코프 무효화에는 함께 걸린다.
 */
export function displayEpisodesQueryOptions(animeId: number, lang: Language) {
  return queryOptions({
    queryKey: ['episodes', lang, animeId, 'display'] as const,
    queryFn: () => fetchEpisodes(animeId, lang),
  })
}
