import { queryOptions } from '@tanstack/react-query'
import { apiRequest, apiSend } from '@/lib/fetch-client'
import {
  cowatchHistoryPageSchema,
  cowatchTitlePageSchema,
  cowatchTitleSchema,
  cowatchTitleWriteSchema,
  coupangPlayCollectSchema,
  coupangPlayPreviewSchema,
  episodeAddSchema,
  linkSuggestionsSchema,
  netflixCandidatesSchema,
  netflixCollectSchema,
  netflixConfigSchema,
  netflixPreviewSchema,
  publicationSchema,
  tmdbBackdropsSchema,
  tmdbCandidatesSchema,
  tmdbEpisodeGroupsSchema,
  tmdbPreviewSchema,
  tmdbRefreshSchema,
  tvingCollectSchema,
  tvingConfigResponseSchema,
  tvingPreviewSchema,
} from '@/schemas/cowatch-titles'
import type {
  CowatchTitleRow,
  FoundBy,
  TitleKind,
} from '@/schemas/cowatch-titles'
import type {
  CollectedTitle,
  CoupangPlayCollectedTitle,
  TvingCollectedTitle,
  TvingVersion,
} from '@/schemas/netflix-extension'

/**
 * 같이보기 작품·회차 수집 API 32개 + TVING 8개 + 쿠팡플레이 7개 (짝: `schemas/cowatch-titles.ts`). TVING
 * 경로·본문의 정본은 SPEC-FDH-409-admin §3.1~§3.3, 쿠팡플레이는 cowatch-extension#66 계약서 §5.3이다.
 *
 * 경로·본문의 정본은 ARCH-FDH-230 §5.1과 SPEC-FDH-230-api §3.2다. 조회 키·옵션은 SPEC-FDH-230-web
 * §3.2 표 그대로다 — 특히 **넷플릭스·Wikidata·TMDB 배경 조회 키를 작품 키 밑에 두지 않는다**. 작품
 * 키를 무효화할 때 넷플릭스 요청(확장 작업)이나 TMDB 호출이 딸려 나가면 NFR-1이 깨진다.
 *
 * admin-api는 넷플릭스를 부르지 않는다(SD-28). 넷플릭스는 관리자 크롬의 어드민 확장이 읽고, 여기
 * 올리기 함수들이 그 결과(`collected`)와 확장 버전(`extensionVersion`)을 관리자 세션으로 올린다.
 */

const BASE = '/v1/cowatch-titles'

/** 목록·이력 한 쪽의 행 수(SD-27). 서버 기본값과 같다. */
export const COWATCH_PAGE_SIZE = 20

export interface CowatchTitleListFilter {
  query?: string
  status?: string
  page: number
}

export interface CowatchHistoryFilter {
  titleId?: number
  action?: string
  page: number
}

function pageQuery(entries: Record<string, string | number | undefined>) {
  const params = new URLSearchParams()
  for (const [key, value] of Object.entries(entries)) {
    // 빈 조건은 싣지 않는다 — 빈 문자열이 어휘 밖 값으로 400이 되는 것을 막는다.
    if (value !== undefined && value !== '') params.set(key, String(value))
  }
  return params.toString()
}

export function fetchCowatchTitlePage(
  filter: CowatchTitleListFilter,
  signal?: AbortSignal,
) {
  const query = pageQuery({
    query: filter.query,
    status: filter.status,
    page: filter.page,
    size: COWATCH_PAGE_SIZE,
  })
  return apiRequest(`${BASE}?${query}`, {
    schema: cowatchTitlePageSchema,
    signal,
  })
}

export function cowatchTitlePageQueryOptions(filter: CowatchTitleListFilter) {
  const key = { query: filter.query, status: filter.status, page: filter.page }
  return queryOptions({
    queryKey: ['cowatch-titles', key] as const,
    queryFn: ({ signal }) => fetchCowatchTitlePage(key, signal),
  })
}

/** 정기 갱신 대상 조회 한 쪽의 행 수 — 목록 API의 상한(200)이다. */
export const REFRESH_TARGET_PAGE_SIZE = 200

/**
 * 정기 갱신 대상 — 목록 API를 `autoRefresh=true`로 1쪽부터 `totalCount`까지 이어 받아 한 배열로 둔다
 * (web §3.2). 순서는 서버 순서(최근 추가 순) 그대로다.
 */
export async function fetchRefreshTargets(signal?: AbortSignal) {
  const targets: CowatchTitleRow[] = []
  for (let page = 1; ; page += 1) {
    const query = pageQuery({
      autoRefresh: 'true',
      size: REFRESH_TARGET_PAGE_SIZE,
      page,
    })
    const response = await apiRequest(`${BASE}?${query}`, {
      schema: cowatchTitlePageSchema,
      signal,
    })
    targets.push(...response.items)
    // 받는 사이 대상이 줄면 빈 쪽이 온다 — 거기서 멈춘다.
    if (response.items.length === 0 || targets.length >= response.totalCount) {
      return targets
    }
  }
}

/**
 * 정기 갱신 대상 — 정기 갱신 화면의 왼쪽 표와 목록의 「정기 갱신 {n}」이 같이 쓴다. 키가 목록 키
 * `['cowatch-titles']` 밑이라 목록을 무효화하면 이것도 다시 받는다.
 */
export function refreshTargetsQueryOptions() {
  return queryOptions({
    queryKey: ['cowatch-titles', 'refresh-targets'] as const,
    queryFn: ({ signal }) => fetchRefreshTargets(signal),
  })
}

export function fetchCowatchTitle(
  cowatchTitleId: number,
  signal?: AbortSignal,
) {
  return apiRequest(`${BASE}/${cowatchTitleId}`, {
    schema: cowatchTitleSchema,
    signal,
  })
}

/** 작품 화면의 유일한 로더 조회(NFR-1). 쓰기 응답 `result`가 이 캐시를 바로 바꾼다. */
export function cowatchTitleQueryOptions(cowatchTitleId: number) {
  return queryOptions({
    queryKey: ['cowatch-title', cowatchTitleId] as const,
    queryFn: ({ signal }) => fetchCowatchTitle(cowatchTitleId, signal),
    // 404는 재시도로 회복되지 않는다 — 목록으로 되돌리는 처리가 그만큼 늦어질 뿐이다(문의 상세 선례).
    retry: false,
  })
}

export function fetchTmdbCandidates(query: string, signal?: AbortSignal) {
  return apiRequest(`${BASE}/tmdb-candidates?${pageQuery({ query })}`, {
    schema: tmdbCandidatesSchema,
    signal,
  })
}

/**
 * TMDB 후보 검색 — 누를 때만 나간다. 그 규칙은 `enabled`가 아니라 **키의 검색어를 언제 바꾸는가**가
 * 지킨다(작품 등록 후보 검색 선례). 서버가 캐시하지 않아 다시 검색은 늘 새 요청이다.
 */
export function tmdbCandidatesQueryOptions(query: string) {
  return queryOptions({
    queryKey: ['cowatch-tmdb-candidates', query] as const,
    queryFn: ({ signal }) => fetchTmdbCandidates(query, signal),
    enabled: query !== '',
    staleTime: 0,
    gcTime: 0,
    retry: false,
  })
}

/** 저장 전 표 — 같은 TMDB 번호도 TV와 영화는 다른 작품이라 `kind`를 함께 싣는다(SD-32). */
export function fetchTmdbPreview(
  tmdbId: number,
  kind: TitleKind,
  signal?: AbortSignal,
) {
  return apiRequest(`${BASE}/tmdb-preview?${pageQuery({ tmdbId, kind })}`, {
    schema: tmdbPreviewSchema,
    signal,
  })
}

export function tmdbPreviewQueryOptions(
  tmdbId: number | undefined,
  kind: TitleKind,
) {
  return queryOptions({
    queryKey: ['cowatch-tmdb-preview', kind, tmdbId] as const,
    queryFn: ({ signal }) => fetchTmdbPreview(tmdbId ?? 0, kind, signal),
    enabled: tmdbId !== undefined,
    staleTime: 0,
    gcTime: 0,
    retry: false,
  })
}

export function fetchNetflixCandidates(
  cowatchTitleId: number,
  signal?: AbortSignal,
) {
  return apiRequest(`${BASE}/${cowatchTitleId}/netflix-candidates`, {
    schema: netflixCandidatesSchema,
    signal,
  })
}

/** Wikidata 짝 — 한 번 받으면 이 화면 동안 다시 묻지 않는다(창 포커스·재시도 없음). */
export function netflixCandidatesQueryOptions(cowatchTitleId: number) {
  return queryOptions({
    queryKey: ['cowatch-netflix-candidates', cowatchTitleId] as const,
    queryFn: ({ signal }) => fetchNetflixCandidates(cowatchTitleId, signal),
    staleTime: Infinity,
    retry: false,
    refetchOnWindowFocus: false,
  })
}

export function fetchNetflixConfig(signal?: AbortSignal) {
  return apiRequest(`${BASE}/netflix-config`, {
    schema: netflixConfigSchema,
    signal,
  })
}

/**
 * 넷플릭스 등록 쿼리 설정(LD-4) — 작품 화면에 들어설 때 한 번 받고(로더 밖) 확장 작업이 그 값을 쓴다.
 * 서버 설정이라 화면이 떠 있는 동안 바뀌지 않는다.
 */
export function netflixConfigQueryOptions() {
  return queryOptions({
    queryKey: ['cowatch-netflix-config'] as const,
    queryFn: ({ signal }) => fetchNetflixConfig(signal),
    staleTime: Infinity,
  })
}

export function fetchTvingConfig(signal?: AbortSignal) {
  return apiRequest(`${BASE}/tving-config`, {
    schema: tvingConfigResponseSchema,
    signal,
  })
}

/**
 * TVING 공개 설정(T1, LD-15) — TVING 탭의 확장 작업이 처음 쓸 때 받는다. 넷플릭스 설정처럼 서버
 * 설정이라 화면이 떠 있는 동안 바뀌지 않는다. 규약 `config` 스키마로 검사해 나쁜 설정은 확장 전에
 * 거른다(SPEC-FDH-409-admin §3.11).
 */
export function tvingConfigQueryOptions() {
  return queryOptions({
    queryKey: ['cowatch-tving-config'] as const,
    queryFn: ({ signal }) => fetchTvingConfig(signal),
    staleTime: Infinity,
  })
}

export function fetchTmdbBackdrops(
  cowatchTitleId: number,
  signal?: AbortSignal,
) {
  return apiRequest(`${BASE}/${cowatchTitleId}/tmdb-backdrops`, {
    schema: tmdbBackdropsSchema,
    signal,
  })
}

/**
 * TMDB 배경 목록(#27) — 고르기 창을 열 때와 기본 포스터를 만들 때만 받는다(SD-34). 한 번 받으면 이
 * 화면 동안 다시 묻지 않는다 — 포스터를 올려 작품 캐시가 바뀌어도 이 키는 작품 키 밖이라 그대로다.
 */
export function tmdbBackdropsQueryOptions(cowatchTitleId: number) {
  return queryOptions({
    queryKey: ['cowatch-tmdb-backdrops', cowatchTitleId] as const,
    queryFn: ({ signal }) => fetchTmdbBackdrops(cowatchTitleId, signal),
    staleTime: Infinity,
    retry: false,
    refetchOnWindowFocus: false,
  })
}

export function fetchTmdbEpisodeGroups(
  cowatchTitleId: number,
  signal?: AbortSignal,
) {
  return apiRequest(`${BASE}/${cowatchTitleId}/tmdb-episode-groups`, {
    schema: tmdbEpisodeGroupsSchema,
    signal,
  })
}

/**
 * TMDB 에피소드 그룹 후보(#28, SD-35) — 「시즌 나누기」 창을 열 때마다 새로 받는다. 고른 그룹·그룹에
 * 없는 회차 수는 저장 상태에 따라 바뀌므로 캐시를 두지 않는다(`staleTime 0`·`gcTime 0`). TMDB를 부르는
 * 조회라 작품 키 밑에 두지 않고 창 포커스·재시도로 다시 부르지 않는다.
 */
export function tmdbEpisodeGroupsQueryOptions(cowatchTitleId: number) {
  return queryOptions({
    queryKey: ['cowatch-tmdb-episode-groups', cowatchTitleId] as const,
    queryFn: ({ signal }) => fetchTmdbEpisodeGroups(cowatchTitleId, signal),
    staleTime: 0,
    gcTime: 0,
    retry: false,
    refetchOnWindowFocus: false,
  })
}

export function fetchLinkSuggestions(
  cowatchTitleId: number,
  animeId: number,
  signal?: AbortSignal,
) {
  return apiRequest(
    `${BASE}/${cowatchTitleId}/episode-link-suggestions?animeId=${animeId}`,
    { schema: linkSuggestionsSchema, signal },
  )
}

/** 연결안 — 창 포커스로 다시 받으면 어드민이 고치던 초안의 바탕이 바뀐다. */
export function linkSuggestionsQueryOptions(
  cowatchTitleId: number,
  animeId: number,
) {
  return queryOptions({
    queryKey: ['cowatch-link-suggestions', cowatchTitleId, animeId] as const,
    queryFn: ({ signal }) =>
      fetchLinkSuggestions(cowatchTitleId, animeId, signal),
    refetchOnWindowFocus: false,
  })
}

export function fetchCowatchHistoryPage(
  filter: CowatchHistoryFilter,
  signal?: AbortSignal,
) {
  const query = pageQuery({
    titleId: filter.titleId,
    action: filter.action,
    page: filter.page,
    size: COWATCH_PAGE_SIZE,
  })
  return apiRequest(`${BASE}/history?${query}`, {
    schema: cowatchHistoryPageSchema,
    signal,
  })
}

export function cowatchHistoryPageQueryOptions(filter: CowatchHistoryFilter) {
  const key = {
    titleId: filter.titleId,
    action: filter.action,
    page: filter.page,
  }
  return queryOptions({
    queryKey: ['cowatch-history', key] as const,
    queryFn: ({ signal }) => fetchCowatchHistoryPage(key, signal),
  })
}

/* 여기부터 쓰기. 응답 `result`가 작품 조회 한 벌이라 화면은 다시 조회하지 않는다(web §2). */

export function createCowatchTitle(tmdbId: number, kind: TitleKind) {
  return apiRequest(BASE, {
    method: 'POST',
    body: { tmdbId, kind },
    schema: cowatchTitleWriteSchema,
  })
}

export function refreshTmdb(cowatchTitleId: number) {
  return apiRequest(`${BASE}/${cowatchTitleId}/tmdb-refresh`, {
    method: 'POST',
    schema: tmdbRefreshSchema,
  })
}

/** `null`이면 TMDB 값으로 되돌린다(US-1.3). */
export function updateRuntime(
  cowatchTitleId: number,
  cowatchEpisodeId: number,
  runtimeSec: number | null,
) {
  return apiRequest(
    `${BASE}/${cowatchTitleId}/episodes/${cowatchEpisodeId}/runtime`,
    { method: 'PUT', body: { runtimeSec }, schema: cowatchTitleWriteSchema },
  )
}

/**
 * 시즌 나누기(#29) — 그룹을 정하거나(`groupId`) 풀고(null) TMDB를 받아 다시 받기와 같은 병합으로 바로
 * 저장한다(LD-19). 응답은 다시 받기와 같은 `{result, summary}`다.
 */
export function setTmdbEpisodeGroup(
  cowatchTitleId: number,
  groupId: string | null,
) {
  return apiRequest(`${BASE}/${cowatchTitleId}/tmdb-episode-group`, {
    method: 'PUT',
    body: { groupId },
    schema: tmdbRefreshSchema,
  })
}

/** 같이보기 시즌·화 — 둘 다 null이면 자동 번호로 되돌린다(TMDB 회차만, SD-36). */
export interface EpisodeNumberInput {
  seasonNumber: number | null
  episodeNumber: number | null
}

/** 번호 고치기·되돌리기(#30). */
export function updateEpisodeNumber(
  cowatchTitleId: number,
  cowatchEpisodeId: number,
  input: EpisodeNumberInput,
) {
  return apiRequest(
    `${BASE}/${cowatchTitleId}/episodes/${cowatchEpisodeId}/number`,
    { method: 'PUT', body: input, schema: cowatchTitleWriteSchema },
  )
}

/** 회차 직접 추가(#31)의 본문 — 시즌·화·러닝타임은 꼭, 제목·방영일은 null 가능(SD-37). */
export interface EpisodeAddInput {
  seasonNumber: number
  episodeNumber: number
  runtimeSec: number
  titleKo: string | null
  titleEn: string | null
  airDate: string | null
}

/** 회차 직접 추가(#31) — 응답에 새 회차 ID `cowatchEpisodeId`가 더해진다. */
export function addEpisode(cowatchTitleId: number, input: EpisodeAddInput) {
  return apiRequest(`${BASE}/${cowatchTitleId}/episodes`, {
    method: 'POST',
    body: input,
    schema: episodeAddSchema,
  })
}

/** 직접 추가한 회차 지우기(#32) — TMDB 회차는 409다(SD-37). */
export function deleteEpisode(
  cowatchTitleId: number,
  cowatchEpisodeId: number,
) {
  return apiRequest(`${BASE}/${cowatchTitleId}/episodes/${cowatchEpisodeId}`, {
    method: 'DELETE',
    schema: cowatchTitleWriteSchema,
  })
}

/** 미리 모으기 — 확장이 모은 작품 하나를 끼웠을 때의 계산값만 받는다. 저장하지 않는다. */
export function previewNetflixTitle(
  cowatchTitleId: number,
  input: { collected: CollectedTitle; extensionVersion: string },
) {
  return apiRequest(`${BASE}/${cowatchTitleId}/netflix-previews`, {
    method: 'POST',
    body: input,
    schema: netflixPreviewSchema,
  })
}

/** 끼우기 — 미리 모으기 때 확장이 모은 `collected`를 그대로 올린다. 다시 모으지 않는다(LD-3). */
export function attachNetflixTitle(
  cowatchTitleId: number,
  input: {
    collected: CollectedTitle
    foundBy: FoundBy
    extensionVersion: string
  },
) {
  return apiRequest(`${BASE}/${cowatchTitleId}/netflix-titles`, {
    method: 'POST',
    body: input,
    schema: netflixCollectSchema,
  })
}

/** 다시 수집의 직접 링크 확인 답 — 확장 `lookup` 한 줄에서 옮긴다. 서버는 `type`을 보지 않는다. */
export interface NetflixManualCheck {
  videoId: number
  parentShowId: number | null
  type: string | null
}

/** 다시 수집 — 붙은 작품 전부를 확장이 모은 결과와 직접 링크 확인 답을 한 번에 올린다. */
export function refreshNetflix(
  cowatchTitleId: number,
  input: {
    collected: CollectedTitle[]
    manualChecks: NetflixManualCheck[]
    extensionVersion: string
  },
) {
  return apiRequest(`${BASE}/${cowatchTitleId}/netflix-refresh`, {
    method: 'POST',
    body: input,
    schema: netflixCollectSchema,
  })
}

/**
 * 다시 수집 실패 보고 — 확장이 붙은 작품을 모으지 못했을 때 서버가 마지막 수집 실패와 실패 이력을
 * 남긴다(LD-10). 응답 `result`로 실패 상태를 그린다.
 */
export function reportNetflixRefreshFailure(
  cowatchTitleId: number,
  input: {
    code: string
    reason: string | null
    netflixTitleId: number | null
    extensionVersion: string
  },
) {
  return apiRequest(`${BASE}/${cowatchTitleId}/netflix-refresh-failures`, {
    method: 'POST',
    body: input,
    schema: cowatchTitleWriteSchema,
  })
}

export function detachNetflixTitle(
  cowatchTitleId: number,
  netflixTitleId: number,
) {
  return apiRequest(
    `${BASE}/${cowatchTitleId}/netflix-titles/${netflixTitleId}`,
    { method: 'DELETE', schema: cowatchTitleWriteSchema },
  )
}

/**
 * 링크 직접 넣기 — 넣을 회차 ID와 그 회차가 넘어가는 넷플릭스 작품(확장 `resolve`)을 올린다. 그 칸의
 * 자동·사라진 링크 ID와 같으면 `ownerNetflixTitleId`는 null이다(api §3.6).
 */
export function setNetflixLink(
  cowatchTitleId: number,
  cowatchEpisodeId: number,
  input: {
    netflixVideoId: number
    ownerNetflixTitleId: number | null
    extensionVersion: string
  },
) {
  return apiRequest(
    `${BASE}/${cowatchTitleId}/episodes/${cowatchEpisodeId}/netflix-link`,
    { method: 'PUT', body: input, schema: cowatchTitleWriteSchema },
  )
}

export function clearNetflixLink(
  cowatchTitleId: number,
  cowatchEpisodeId: number,
) {
  return apiRequest(
    `${BASE}/${cowatchTitleId}/episodes/${cowatchEpisodeId}/netflix-link`,
    { method: 'DELETE', schema: cowatchTitleWriteSchema },
  )
}

/* ─────────── TVING 쓰기 (SPEC-FDH-409-admin §3.1 T2~T8) ─────────── */

/** T2·T3 본문의 작품 한 줄 — 확장이 모은 그대로와 판·시작 회차(비우면 「앞 작품 다음」). */
export interface TvingTitleInput {
  collected: TvingCollectedTitle
  version: 'SUB' | 'DUB'
  startCowatchEpisodeId: number | null
}

/** T2 미리보기 — 고른 순서대로 모은 작품을 한 번에 올려 짝만 받는다. 쓰기 없음. */
export function previewTvingTitles(
  cowatchTitleId: number,
  input: { titles: TvingTitleInput[]; extensionVersion: string },
) {
  return apiRequest(`${BASE}/${cowatchTitleId}/tving-previews`, {
    method: 'POST',
    body: input,
    schema: tvingPreviewSchema,
  })
}

/** T3 붙이기 — 미리보기에 쓴 모은 결과 그대로 한 트랜잭션에 붙인다. 다시 모으지 않는다. */
export function attachTvingTitles(
  cowatchTitleId: number,
  input: { titles: TvingTitleInput[]; extensionVersion: string },
) {
  return apiRequest(`${BASE}/${cowatchTitleId}/tving-titles`, {
    method: 'POST',
    body: input,
    schema: tvingCollectSchema,
  })
}

/** T4 다시 수집 — 붙은 TVING 작품 전부를 붙인 순서로 모은 결과를 한 번에 올린다. */
export function refreshTving(
  cowatchTitleId: number,
  input: { collected: TvingCollectedTitle[]; extensionVersion: string },
) {
  return apiRequest(`${BASE}/${cowatchTitleId}/tving-refresh`, {
    method: 'POST',
    body: input,
    schema: tvingCollectSchema,
  })
}

/** T5 다시 수집 실패 보고 — TVING 상태 행에만 사유·시각을 남긴다(SD-14). */
export function reportTvingRefreshFailure(
  cowatchTitleId: number,
  input: {
    code: string
    reason: string | null
    tvingTitleId: string | null
    extensionVersion: string
  },
) {
  return apiRequest(`${BASE}/${cowatchTitleId}/tving-refresh-failures`, {
    method: 'POST',
    body: input,
    schema: cowatchTitleWriteSchema,
  })
}

/**
 * T6 TVING 링크 직접 넣기 — 확장 `tving-resolve`가 확인한 소속·길이·구간을 함께 올린다. 영화 작품은
 * `videoId`·`ownerTvingTitleId`가 같은 영화 코드이고 판(`version`)을 싣는다(SD-40·SD-41). TV 작품은
 * `version`을 싣지 않는다.
 */
export function setTvingLink(
  cowatchTitleId: number,
  cowatchEpisodeId: number,
  input: {
    videoId: string
    ownerTvingTitleId: string | null
    runtimeSec: number | null
    openingSec: [number, number] | null
    recapSec: [number, number] | null
    version?: TvingVersion
    extensionVersion: string
  },
) {
  return apiRequest(
    `${BASE}/${cowatchTitleId}/episodes/${cowatchEpisodeId}/tving-link`,
    { method: 'PUT', body: input, schema: cowatchTitleWriteSchema },
  )
}

/** T7 TVING 링크 떼기 — 빈 칸이면 무변경 200. */
export function clearTvingLink(
  cowatchTitleId: number,
  cowatchEpisodeId: number,
) {
  return apiRequest(
    `${BASE}/${cowatchTitleId}/episodes/${cowatchEpisodeId}/tving-link`,
    { method: 'DELETE', schema: cowatchTitleWriteSchema },
  )
}

/** T8 TVING 작품 떼기 — 그 작품이 출처인 링크(자동·직접·사라짐)를 모두 지운다. */
export function detachTvingTitle(cowatchTitleId: number, tvingTitleId: string) {
  return apiRequest(`${BASE}/${cowatchTitleId}/tving-titles/${tvingTitleId}`, {
    method: 'DELETE',
    schema: cowatchTitleWriteSchema,
  })
}

/* ─────────── 쿠팡플레이 쓰기 (cowatch-extension#66 계약서 §5.3) ─────────── */

/** 미리보기·붙이기 본문의 작품 한 줄 — 확장이 모은 그대로와 시작 회차(비우면 「앞 작품 다음」). 판 칸은 없다. */
export interface CoupangPlayTitleInput {
  collected: CoupangPlayCollectedTitle
  startCowatchEpisodeId: number | null
}

/** 미리보기 — 고른 순서대로 모은 작품을 한 번에 올려 짝만 받는다. 쓰기 없음. */
export function previewCoupangPlayTitles(
  cowatchTitleId: number,
  input: { titles: CoupangPlayTitleInput[]; extensionVersion: string },
) {
  return apiRequest(`${BASE}/${cowatchTitleId}/coupang-play-previews`, {
    method: 'POST',
    body: input,
    schema: coupangPlayPreviewSchema,
  })
}

/** 붙이기 — 미리보기에 쓴 모은 결과 그대로 한 트랜잭션에 붙인다. 다시 모으지 않는다. */
export function attachCoupangPlayTitles(
  cowatchTitleId: number,
  input: { titles: CoupangPlayTitleInput[]; extensionVersion: string },
) {
  return apiRequest(`${BASE}/${cowatchTitleId}/coupang-play-titles`, {
    method: 'POST',
    body: input,
    schema: coupangPlayCollectSchema,
  })
}

/** 다시 수집 — 붙은 쿠팡플레이 작품 전부를 붙인 순서로 모은 결과를 한 번에 올린다. */
export function refreshCoupangPlay(
  cowatchTitleId: number,
  input: { collected: CoupangPlayCollectedTitle[]; extensionVersion: string },
) {
  return apiRequest(`${BASE}/${cowatchTitleId}/coupang-play-refresh`, {
    method: 'POST',
    body: input,
    schema: coupangPlayCollectSchema,
  })
}

/** 다시 수집 실패 보고 — 쿠팡플레이 상태 행에만 사유·시각을 남긴다(SD-14 꼴). */
export function reportCoupangPlayRefreshFailure(
  cowatchTitleId: number,
  input: {
    code: string
    reason: string | null
    coupangPlayTitleId: string | null
    extensionVersion: string
  },
) {
  return apiRequest(`${BASE}/${cowatchTitleId}/coupang-play-refresh-failures`, {
    method: 'POST',
    body: input,
    schema: cowatchTitleWriteSchema,
  })
}

/**
 * 쿠팡플레이 링크 직접 넣기 — 확장 `coupang-play-resolve`가 확인한 소속 작품과 길이(규약 6, 영화는 소속 작품 = 그 영화, 없으면 null)를
 * 함께 올린다(계약서 §5.2). 구간 칸은 없다.
 */
export function setCoupangPlayLink(
  cowatchTitleId: number,
  cowatchEpisodeId: number,
  input: {
    videoId: string
    ownerCoupangPlayTitleId: string | null
    runtimeSec: number | null
    extensionVersion: string
  },
) {
  return apiRequest(
    `${BASE}/${cowatchTitleId}/episodes/${cowatchEpisodeId}/coupang-play-link`,
    { method: 'PUT', body: input, schema: cowatchTitleWriteSchema },
  )
}

/** 쿠팡플레이 링크 떼기 — 빈 칸이면 무변경 200. */
export function clearCoupangPlayLink(
  cowatchTitleId: number,
  cowatchEpisodeId: number,
) {
  return apiRequest(
    `${BASE}/${cowatchTitleId}/episodes/${cowatchEpisodeId}/coupang-play-link`,
    { method: 'DELETE', schema: cowatchTitleWriteSchema },
  )
}

/** 쿠팡플레이 작품 떼기 — 그 작품이 출처인 링크(자동·직접·사라짐)를 모두 지운다. */
export function detachCoupangPlayTitle(
  cowatchTitleId: number,
  coupangPlayTitleId: string,
) {
  return apiRequest(
    `${BASE}/${cowatchTitleId}/coupang-play-titles/${coupangPlayTitleId}`,
    { method: 'DELETE', schema: cowatchTitleWriteSchema },
  )
}

/** 전체 교체다 — 보낸 `links`가 이 작품의 연결 전부다. 떼기는 `{animeId: null, links: []}`. */
export function saveEpisodeLinks(
  cowatchTitleId: number,
  input: {
    animeId: number | null
    links: { cowatchEpisodeId: number; episodeId: number }[]
  },
) {
  return apiRequest(`${BASE}/${cowatchTitleId}/episode-links`, {
    method: 'PUT',
    body: input,
    schema: cowatchTitleWriteSchema,
  })
}

/**
 * 포스터 올리기 — 가이드 커버 올리기(`api/anime.ts` `uploadAnimeCover`)와 같은 multipart 방식이다.
 * `FormData`를 그대로 넘겨야 래퍼가 직렬화·형식 헤더를 건너뛴다(boundary는 브라우저가 채운다).
 * 목록 포스터는 `/cover`, 메인 배너는 `/banner` — 서버는 두 칸을 같은 규칙으로 따로 다룬다.
 */
function uploadPoster(path: string, file: File) {
  const body = new FormData()
  body.append('file', file)
  return apiRequest(path, {
    method: 'POST',
    body,
    schema: cowatchTitleWriteSchema,
  })
}

/** 목록 포스터(16:9) 올리기. */
export function uploadCowatchCover(cowatchTitleId: number, file: File) {
  return uploadPoster(`${BASE}/${cowatchTitleId}/cover`, file)
}

/** 목록 포스터 지우기 — 메인 배너는 그대로다. */
export function deleteCowatchCover(cowatchTitleId: number) {
  return apiRequest(`${BASE}/${cowatchTitleId}/cover`, {
    method: 'DELETE',
    schema: cowatchTitleWriteSchema,
  })
}

/** 메인 배너(5:2) 올리기. */
export function uploadCowatchBanner(cowatchTitleId: number, file: File) {
  return uploadPoster(`${BASE}/${cowatchTitleId}/banner`, file)
}

/** 메인 배너 지우기 — 목록 포스터는 그대로다. */
export function deleteCowatchBanner(cowatchTitleId: number) {
  return apiRequest(`${BASE}/${cowatchTitleId}/banner`, {
    method: 'DELETE',
    schema: cowatchTitleWriteSchema,
  })
}

/** 정기 갱신 켜고 끄기(#33, SD-40) — 같은 값이면 서버는 아무것도 바꾸지 않고 200을 준다. */
export function setAutoRefresh(cowatchTitleId: number, autoRefresh: boolean) {
  return apiRequest(`${BASE}/${cowatchTitleId}/auto-refresh`, {
    method: 'PUT',
    body: { autoRefresh },
    schema: cowatchTitleWriteSchema,
  })
}

export function setPublication(cowatchTitleId: number, published: boolean) {
  return apiRequest(`${BASE}/${cowatchTitleId}/publication`, {
    method: 'PUT',
    body: { published },
    schema: publicationSchema,
  })
}

/** 삭제는 빈 바디 200이다. */
export function deleteCowatchTitle(cowatchTitleId: number) {
  return apiSend(`${BASE}/${cowatchTitleId}`, { method: 'DELETE' })
}
