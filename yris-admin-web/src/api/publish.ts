import { queryOptions } from '@tanstack/react-query'
import type { QueryClient } from '@tanstack/react-query'
import { apiRequest, apiSend } from '@/lib/fetch-client'
import {
  animeVisibilitySchema,
  boundaryPublishResultSchema,
  listBadgeResultSchema,
  metaPublishResultSchema,
  publishAxisSchema,
  publishComparisonSchema,
  publishEpisodePageSchema,
} from '@/schemas/publish'
import type {
  BlockType,
  ListBadge,
  PublishLang,
  VisibilityStatus,
} from '@/schemas/publish'

/**
 * 작품 게시 API — 조회 4종·조작 4종 (경로 정본은 ARCH-FDH-146 §5.1).
 *
 * 요청은 전부 공용 fetch 래퍼를 지난다. 직접 `fetch`를 부르면 `credentials: 'include'`와
 * 401 세션 종료가 함께 빠진다(NFR-1 · `decisions.md` D-18).
 *
 * **자동 폴링을 두지 않는다** — 최신화 요구가 조작 뒤 재조회로 끝난다(SD-5). 대신 조작이
 * 성공하면 `ARCH §5.1` 재조회 지도대로 무효화한다 — 그 지도의 구현이 이 파일 아래쪽
 * `invalidateAfter*` 함수들이다.
 */

/** 회차 목록 한 페이지의 행 수. 200화·4,000화가 실제 규모라 한 화면에 펼치지 않는다. */
export const PUBLISH_EPISODE_PAGE_SIZE = 20

export interface PublishAxisParams {
  boundary?: number
  lang?: PublishLang
}

/**
 * 미지정은 **파라미터를 빼는 것**이다 — 화면이 `ko`·`max`를 대신 채워 보내지 않는다(§3.1 3항).
 * 기본값을 화면이 채우면 서버가 정한 기본값과 갈리는 순간 둘이 어긋난다.
 */
function axisQuery({ boundary, lang }: PublishAxisParams): string {
  const query = new URLSearchParams()
  if (boundary !== undefined) query.set('boundary', String(boundary))
  if (lang !== undefined) query.set('lang', lang)
  const serialized = query.toString()
  return serialized === '' ? '' : `?${serialized}`
}

/**
 * 게시 축 1벌.
 *
 * ⚠ **`animeId`가 `lang`보다 앞이다** — `conventions.md` §6의 「`lang`을 첫 가변 세그먼트에」와
 * 형태가 다르다. 그 규칙의 대상은 *서버 저작 텍스트의 표시 언어*이고 여기 `lang`은 뷰의
 * **콘텐츠 축**이다(ko·en 두 벌의 게시본). 무효화 단위가 언제나 작품이라 `animeId`가 앞에
 * 서야 재조회 지도가 접두사 하나로 성립한다(SPEC §3.2 3항 · 역반영 후보 §6.5 3번).
 */
export function animePublishQueryOptions(
  animeId: number,
  { boundary, lang }: PublishAxisParams,
) {
  return queryOptions({
    queryKey: ['anime-publish', animeId, lang, boundary] as const,
    queryFn: () =>
      apiRequest(
        `/v1/anime/${animeId}/publish${axisQuery({ boundary, lang })}`,
        {
          schema: publishAxisSchema,
        },
      ),
  })
}

/** 공개 축 1벌 — 작품 상태와 사라질 게시본 수. 경계·언어와 무관하다. */
export function animeVisibilityQueryOptions(animeId: number) {
  return queryOptions({
    queryKey: ['anime-visibility', animeId] as const,
    queryFn: () =>
      apiRequest(`/v1/anime/${animeId}/visibility`, {
        schema: animeVisibilitySchema,
      }),
  })
}

/**
 * 회차 목록 — `publishStatus`를 더한 7필드로 읽는다.
 *
 * 같은 경로를 노출 설정 슬라이스도 읽지만 스키마가 다르다(SPEC §5.1 8항). 그래서 queryKey도
 * 갈라 둔다 — 한 키를 공유하면 캐시 한 벌에 두 모양이 섞인다.
 */
export function publishEpisodeListQueryOptions(
  animeId: number,
  page: number,
  size: number = PUBLISH_EPISODE_PAGE_SIZE,
) {
  return queryOptions({
    queryKey: ['publish-episodes', animeId, { page, size }] as const,
    queryFn: () =>
      apiRequest(`/v1/anime/${animeId}/episodes?page=${page}&size=${size}`, {
        schema: publishEpisodePageSchema,
      }),
  })
}

export interface ComparisonParams extends PublishAxisParams {
  blockType: BlockType
}

/** 판 대조 — 모달을 열 때만 돈다(`enabled`). 미리 받지 않는다(§3.2 5항). */
export function publishComparisonQueryOptions(
  animeId: number,
  { blockType, boundary, lang }: ComparisonParams,
) {
  const query = new URLSearchParams({ blockType })
  if (boundary !== undefined) query.set('boundary', String(boundary))
  if (lang !== undefined) query.set('lang', lang)

  return queryOptions({
    queryKey: [
      'publish-comparison',
      animeId,
      lang,
      boundary,
      blockType,
    ] as const,
    queryFn: () =>
      apiRequest(
        `/v1/anime/${animeId}/publish/comparison?${query.toString()}`,
        { schema: publishComparisonSchema },
      ),
  })
}

/** 메타 게시. 대상은 서버가 `v_anime_meta` 전량에서 고르므로 본문이 없다. */
export function publishAnimeMeta(animeId: number) {
  return apiRequest(`/v1/anime/${animeId}/publish/meta`, {
    method: 'POST',
    schema: metaPublishResultSchema,
  })
}

/**
 * 경계 블록 게시 — ko·en을 함께 올린다(SD-3).
 *
 * **재시도는 이 함수를 그대로 다시 부르는 것이다** — 실패분만 골라 보내는 수단이 계약에 없고
 * 두 쓰기(PutItem·마킹)가 다 멱등이라 재호출이 곧 재시도다(형제 SPEC §3.4 3항).
 */
export function publishBoundary(animeId: number, boundary: number) {
  return apiRequest(`/v1/anime/${animeId}/publish/boundaries/${boundary}`, {
    method: 'POST',
    schema: boundaryPublishResultSchema,
  })
}

/** 작품 공개 토글. 응답이 빈 바디라 화면은 재조회로 값을 다시 읽는다. */
export function setAnimeVisibility(animeId: number, status: VisibilityStatus) {
  return apiSend(`/v1/anime/${animeId}/visibility`, {
    method: 'PUT',
    body: { status },
  })
}

/**
 * 목록 강조 저장. `null`이 강조 끄기다 — 키를 빼면 서버가 400으로 거절하므로 늘 싣는다.
 * 작품 공개 상태와 무관하게 받는다.
 */
export function setAnimeListBadge(
  animeId: number,
  listBadge: ListBadge | null,
) {
  return apiRequest(`/v1/anime/${animeId}/list-badge`, {
    method: 'PUT',
    body: { listBadge },
    schema: listBadgeResultSchema,
  })
}

/** 회차 공개 토글. 지목은 **`episodeId`**다 — 통산 번호로 부르지 않는다(ARCH §5.1). */
export function setEpisodeVisibility(
  animeId: number,
  episodeId: number,
  status: VisibilityStatus,
) {
  return apiSend(`/v1/anime/${animeId}/episodes/${episodeId}/visibility`, {
    method: 'PUT',
    body: { status },
  })
}

/**
 * 재조회 지도 (`ARCH §5.1`) — 무효화는 **접두사로** 건다.
 *
 * 게시 축은 `['anime-publish', animeId]`까지만 주어 경계·언어별 캐시가 한꺼번에 낡는다.
 * 여기 함수들이 지도의 전부다: 판 비교는 「없음」이라 함수가 없고, 경계·언어 전환은 키가
 * 달라지는 것으로 이미 재조회다.
 */
export function invalidateAfterMetaPublish(
  queryClient: QueryClient,
  animeId: number,
) {
  return queryClient.invalidateQueries({
    queryKey: ['anime-publish', animeId],
  })
}

export function invalidateAfterBoundaryPublish(
  queryClient: QueryClient,
  animeId: number,
) {
  return Promise.all([
    queryClient.invalidateQueries({ queryKey: ['anime-publish', animeId] }),
    queryClient.invalidateQueries({ queryKey: ['publish-episodes', animeId] }),
  ])
}

/**
 * 작품 토글 뒤에는 **공개 축만** 다시 읽는다.
 *
 * 회차 목록·게시 축을 함께 무효화하지 않는 것은 두 축이 서로 전파하지 않아 바뀔 값이 없기
 * 때문이다(FR-17 · SD-6). 넣어도 화면은 같지만, 넣는 순간 「전파한다」는 오해가 코드에 박힌다.
 */
export function invalidateAfterAnimeVisibility(
  queryClient: QueryClient,
  animeId: number,
) {
  return queryClient.invalidateQueries({
    queryKey: ['anime-visibility', animeId],
  })
}

/**
 * 목록 강조 뒤에도 **공개 축만** 다시 읽는다 — 강조 값이 그 응답에 실려 오고, 게시 축과 회차
 * 목록에는 강조가 없어 바뀔 값이 없다.
 */
export function invalidateAfterListBadge(
  queryClient: QueryClient,
  animeId: number,
) {
  return queryClient.invalidateQueries({
    queryKey: ['anime-visibility', animeId],
  })
}

/** 회차 토글 뒤에는 셋 다 — 게시 자리와 목록이 **같은 값의 두 입구**다(SD-10). */
export function invalidateAfterEpisodeVisibility(
  queryClient: QueryClient,
  animeId: number,
) {
  return Promise.all([
    queryClient.invalidateQueries({ queryKey: ['anime-visibility', animeId] }),
    queryClient.invalidateQueries({ queryKey: ['anime-publish', animeId] }),
    queryClient.invalidateQueries({ queryKey: ['publish-episodes', animeId] }),
  ])
}
