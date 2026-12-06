import { infiniteQueryOptions, queryOptions } from '@tanstack/react-query'
import { ApiError, apiRequest, apiSend } from '@/lib/fetch-client'
import {
  animeHeaderSchema,
  animeManagePageSchema,
  animePresentationSchema,
  animeRegistrationResponseSchema,
  animeSearchResultSchema,
  animeWorkspacePageSchema,
  coverUploadResponseSchema,
  externalAnimeCandidatesSchema,
  externalAnimeTitlesSchema,
  plotBasisSchema,
  registrationPrefillSchema,
  tmdbPostersSchema,
} from '@/schemas/anime'
import type {
  AnimeHeader,
  AnimeManagePage,
  AnimePresentation,
  AnimeTitlesInput,
  AnimeRegistrationRequest,
  AnimeRegistrationResponse,
  CoverUploadResponse,
  ExternalAnimeCandidates,
  ExternalAnimeTitles,
  PlotBasis,
  RegistrationPrefill,
  TmdbPosters,
} from '@/schemas/anime'
import { DASHBOARD_POLL_INTERVAL_MS } from './polling'

/**
 * 작품 등록·설정 API (경로·응답 정본은 ARCH-FDH-135 §5).
 *
 * 전부 공용 fetch 래퍼를 지난다 — 직접 `fetch`를 부르면 `credentials: 'include'`와 401
 * 처리가 함께 빠진다(SPEC-FDH-135-form §6).
 */

export function registerAnime(
  input: AnimeRegistrationRequest,
): Promise<AnimeRegistrationResponse> {
  return apiRequest('/v1/anime', {
    method: 'POST',
    body: input,
    schema: animeRegistrationResponseSchema,
  })
}

/** 전체 덮어쓰기다 — 안 보낸 항목은 유지가 아니라 계약 기본값으로 접힌다(ARCH §5). */
export function updateAnimeRegistration(
  animeId: number,
  input: AnimeRegistrationRequest,
): Promise<AnimeRegistrationResponse> {
  return apiRequest(`/v1/anime/${animeId}/registration`, {
    method: 'PUT',
    body: input,
    schema: animeRegistrationResponseSchema,
  })
}

export function deleteAnime(animeId: number): Promise<void> {
  return apiSend(`/v1/anime/${animeId}`, { method: 'DELETE' })
}

/**
 * 커버 업로드.
 *
 * 파트 이름 `file`은 서버가 찾는 이름 그대로다. `FormData`를 그대로 넘기는 것이 중요하다 —
 * 래퍼가 그것을 알아보고 직렬화·형식 헤더를 건너뛴다(boundary는 브라우저가 채운다).
 */
export function uploadAnimeCover(
  animeId: number,
  file: File,
): Promise<CoverUploadResponse> {
  const body = new FormData()
  body.append('file', file)
  return apiRequest(`/v1/anime/${animeId}/cover`, {
    method: 'POST',
    body,
    schema: coverUploadResponseSchema,
  })
}

/**
 * 편집 프리필. **이 스토리가 만든 엔드포인트가 아니다** — 소유는 `ARCH-FDH-137` §5이고 구현은
 * FDH-159다(SPEC-FDH-135-form §1 범위 밖).
 *
 * 그래도 여기서 부르는 것은, 등록 계약이 전체 덮어쓰기라 **프리필 없이 저장하면 안 넘긴 항목이
 * 초기화되기** 때문이다.
 */
export function fetchRegistrationPrefill(
  animeId: number,
  signal?: AbortSignal,
): Promise<RegistrationPrefill> {
  return apiRequest(`/v1/anime/${animeId}/registration`, {
    schema: registrationPrefillSchema,
    signal,
  })
}

/**
 * 편집 화면의 프리필 — 등록 설정이 실리지 않은 작품(미완성 등록)은 `null`이다(SPEC-FDH-135-list-ui §2).
 *
 * 그 작품도 목록에서 편집으로 들어오므로 `404 not-found`(이 조회의 카탈로그는 ARCH-FDH-137 §5 —
 * 등록 계약의 `anime-not-found`가 아니다)를 오류 화면이 아니라 «빈 폼으로 열 상태»로 접는다.
 */
async function fetchRegistrationPrefillOrNull(
  animeId: number,
  signal?: AbortSignal,
): Promise<RegistrationPrefill | null> {
  try {
    return await fetchRegistrationPrefill(animeId, signal)
  } catch (error) {
    if (error instanceof ApiError && error.type === 'not-found') {
      return null
    }
    throw error
  }
}

/** TMDB 포스터 목록(SPEC-FDH-135-cover) — 쓰지 않는다. 등록 설정이 없으면 빈 목록이다. */
export function fetchTmdbPosters(
  animeId: number,
  signal?: AbortSignal,
): Promise<TmdbPosters> {
  return apiRequest(`/v1/anime/${animeId}/tmdb-posters`, {
    schema: tmdbPostersSchema,
    signal,
  })
}

/** 고르기 창을 열 때 처음 받고 이 화면 동안 다시 받지 않는다 — 같이보기 배경 목록과 같다. */
export function tmdbPostersQueryOptions(animeId: number) {
  return queryOptions({
    queryKey: ['anime-tmdb-posters', animeId] as const,
    queryFn: ({ signal }) => fetchTmdbPosters(animeId, signal),
    staleTime: Infinity,
    retry: false,
    refetchOnWindowFocus: false,
  })
}

export function registrationPrefillQueryOptions(animeId: number) {
  return queryOptions({
    queryKey: ['anime-registration', animeId],
    queryFn: ({ signal }) => fetchRegistrationPrefillOrNull(animeId, signal),
  })
}

/**
 * 회차별 줄거리 원천(ARCH §5) — 편집 화면의 회차 목록, 개요 탭 등록 설정 카드, 잡 실행 카드가 같은
 * 응답을 쓴다(D-13). 원천 판정은 서버가 내린 값 그대로이고 화면은 다시 계산하지 않는다.
 */
export function fetchPlotBasis(
  animeId: number,
  signal?: AbortSignal,
): Promise<PlotBasis> {
  return apiRequest(`/v1/anime/${animeId}/plot-basis`, {
    schema: plotBasisSchema,
    signal,
  })
}

export function plotBasisQueryOptions(animeId: number) {
  return queryOptions({
    queryKey: ['anime-plot-basis', animeId] as const,
    queryFn: ({ signal }) => fetchPlotBasis(animeId, signal),
  })
}

export function fetchExternalAnimeCandidates(
  query: string,
  signal?: AbortSignal,
): Promise<ExternalAnimeCandidates> {
  return apiRequest(
    `/v1/external-anime-candidates?query=${encodeURIComponent(query)}`,
    { schema: externalAnimeCandidatesSchema, signal },
  )
}

/**
 * 후보 조회는 <strong>명시적 실행</strong>이다(ARCH §5).
 *
 * 그 규칙은 `enabled`가 아니라 **검색어를 언제 바꾸는가**가 지킨다 — 입력 중에는 여기 들어오는
 * 값이 그대로이고, 검색 버튼을 눌러야 바뀐다. 빈 검색어로는 아예 나가지 않는다.
 *
 * 서버가 캐시하지 않으므로(ARCH §6 D-4) 재검색은 언제나 새 요청이어야 한다. `staleTime: 0`이
 * 그 뜻이고, 그러지 않으면 «다시 검색»이 옛 결과를 그대로 돌려준다.
 */
export function externalAnimeCandidatesQueryOptions(query: string) {
  return queryOptions({
    queryKey: ['external-anime-candidates', query],
    queryFn: ({ signal }) => fetchExternalAnimeCandidates(query, signal),
    enabled: query.trim() !== '',
    staleTime: 0,
    gcTime: 0,
    retry: false,
  })
}

/**
 * 여기부터는 작품 대시보드 조회 — 목록·검색이다. 등록 계약과 다른 엔드포인트지만 한 도메인의
 * 요청이라 같은 모듈에 둔다.
 */

/** 목록 페이지 크기. 화면에 크기 조절 수단이 없어 서버도 이 값만 받는다. */
export const ANIME_PAGE_SIZE = 10

export function fetchAnimeWorkspacePage(page: number) {
  return apiRequest(`/v1/anime?page=${page}&size=${ANIME_PAGE_SIZE}`, {
    schema: animeWorkspacePageSchema,
  })
}

export function animeWorkspacePageQueryOptions(page: number) {
  return queryOptions({
    // 페이지가 키에 들어가 페이지별로 캐시가 나뉜다.
    queryKey: ['anime', 'list', { page }],
    queryFn: () => fetchAnimeWorkspacePage(page),
    refetchInterval: DASHBOARD_POLL_INTERVAL_MS,
    // 전역 기본값 60초를 여기서만 내린다 — 20초마다 갱신하기로 한 값이 60초 동안 신선하다고
    // 취급되면, 페이지를 옮겼을 때 폴링이 약속한 것보다 오래된 건수·상태가 그려진다.
    staleTime: 0,
  })
}

export function fetchAnimeSearch(query: string) {
  return apiRequest(`/v1/anime/search?query=${encodeURIComponent(query)}`, {
    schema: animeSearchResultSchema,
  })
}

export function animeSearchQueryOptions(query: string) {
  return queryOptions({
    // 검색어가 키에 있어 늦게 도착한 이전 검색 결과가 현재 입력의 제안을 덮지 않는다.
    queryKey: ['anime', 'search', query],
    queryFn: () => fetchAnimeSearch(query),
    // 빈 검색어는 서버가 400으로 거절하는 값이라 아예 보내지 않는다.
    enabled: query.length > 0,
  })
}

/**
 * 여기부터는 작품 워크스페이스 헤더 조회다 — 탭바가 작품 제목 하나를 얻는 데만 쓴다.
 */

/** 헤더용 단건 조회 (ARCH-FDH-134 §5). 응답은 스키마를 지나므로 계약 위반이 즉시 드러난다. */
export function fetchAnimeHeader(animeId: number): Promise<AnimeHeader> {
  return apiRequest(`/v1/anime/${animeId}`, { schema: animeHeaderSchema })
}

/**
 * 키는 `['anime', animeId, 'header']`다 — 작품에 딸린 하위 자원 꼴이라 목록·검색 키와 섞이지
 * 않는다. 언어 축이 없어(SD-6) `conventions.md` §6의 `lang` 선두 규칙은 적용 대상이 아니다.
 *
 * ⚠ «탭을 옮겨도 제목을 다시 조회하지 않는다»(NFR-2)를 만드는 것은 `staleTime`이 아니다 —
 * 탭 전환에서는 레이아웃 매치가 그대로 유지돼 **로더가 아예 다시 돌지 않는다**(SPEC §2 4항 ·
 * §5 6항). 전역 기본값(staleTime 60초·retry 1)이 막는 것은 진입·재진입의 중복 조회이고,
 * 이 슬라이스는 그 값을 손대지 않는다.
 *
 * `AbortSignal`을 싣지 않는다. 관측자는 레이아웃 하나뿐이고 탭 전환 동안 계속 살아 있어
 * 중도 취소로 얻을 것이 없는데, 취소된 조회는 서스펜스 경계에 `CancelledError`로 떨어져
 * 제목 자리 오류로 보인다 — 이 레포는 그 함정을 이미 한 번 밟았다(`__root.tsx` 가드 주석).
 */
export function animeHeaderQueryOptions(animeId: number) {
  return queryOptions({
    queryKey: ['anime', animeId, 'header'],
    queryFn: () => fetchAnimeHeader(animeId),
  })
}

/**
 * 여기부터는 작품 관리 목록이다 — 작품 식별자 내림차순 커서로 이어 내린다(SPEC-FDH-135-list-ui · SD-16).
 */

export function fetchAnimeManagePage(
  query: string,
  cursor: number | null,
  signal?: AbortSignal,
): Promise<AnimeManagePage> {
  const params = new URLSearchParams()
  if (cursor !== null) params.set('cursor', String(cursor))
  if (query !== '') params.set('query', query)
  const search = params.toString()
  return apiRequest(`/v1/anime/registrations${search ? `?${search}` : ''}`, {
    schema: animeManagePageSchema,
    signal,
  })
}

/** @param query 트림을 마친 검색어. 빈 문자열이면 «검색 없음»이다. */
export function animeManagePageQueryOptions(query: string) {
  return infiniteQueryOptions({
    queryKey: ['anime-manage', query],
    queryFn: ({ pageParam, signal }) =>
      fetchAnimeManagePage(query, pageParam, signal),
    initialPageParam: null as number | null,
    getNextPageParam: (lastPage) => lastPage.nextCursor,
    // 편집에서 돌아오면 사유 칩이 저장 결과를 따라야 한다 — 받아 둔 묶음을 신선하다고 두지 않는다.
    staleTime: 0,
  })
}

/**
 * 고른 식별자로 작품 제목을 불러온다(SPEC-FDH-135-lookup §3.6) — AniList는 영어 제목, TMDB는 한국어
 * 이름. 안 보낸 쪽은 서버가 부르지 않는다. 캐시하지 않는다 — 화면이 바뀐 쪽만 그때그때 부른다.
 */
export function fetchExternalAnimeTitles(
  ids: { anilistMediaId?: number; tmdbSeriesId?: number },
  signal?: AbortSignal,
): Promise<ExternalAnimeTitles> {
  const params = new URLSearchParams()
  if (ids.anilistMediaId !== undefined)
    params.set('anilistMediaId', String(ids.anilistMediaId))
  if (ids.tmdbSeriesId !== undefined)
    params.set('tmdbSeriesId', String(ids.tmdbSeriesId))
  return apiRequest(`/v1/external-anime-titles?${params.toString()}`, {
    schema: externalAnimeTitlesSchema,
    signal,
  })
}

/** 편집 화면 표시 정보 — 운영 DB 제목 두 언어·커버와 영어 갈림(SPEC-FDH-135-anime-write §3.4). */
export function fetchAnimePresentation(
  animeId: number,
  signal?: AbortSignal,
): Promise<AnimePresentation> {
  return apiRequest(`/v1/anime/${animeId}/presentation`, {
    schema: animePresentationSchema,
    signal,
  })
}

/**
 * 표시 정보 쿼리. 키를 `['anime', animeId, …]` 아래 두는 것은, 제목을 저장한 뒤 `['anime', animeId]`
 * 접두 무효화 하나로 헤더·「작품·회차 메타」 요약까지 함께 새로 읽게 하려는 것이다.
 */
export function animePresentationQueryOptions(animeId: number) {
  return queryOptions({
    queryKey: ['anime', animeId, 'presentation'] as const,
    queryFn: ({ signal }) => fetchAnimePresentation(animeId, signal),
  })
}

/**
 * 작품 제목 저장 — 한국어는 파이프라인(수기 표시)과 운영 DB 양쪽에, 영어는 운영 DB에만 쓴다(SD-17).
 * 응답은 저장 뒤의 표시 정보다.
 */
export function saveAnimeTitles(
  animeId: number,
  input: AnimeTitlesInput,
): Promise<AnimePresentation> {
  return apiRequest(`/v1/anime/${animeId}/presentation/titles`, {
    method: 'PUT',
    body: input,
    schema: animePresentationSchema,
  })
}
