import { queryOptions } from '@tanstack/react-query'
import { ApiError, apiRequest, apiSend } from '@/lib/fetch-client'
import {
  adminEpisodePageSchema,
  blockLayoutPublishSchema,
  blockLayoutSchema,
  episodeBlockLayoutSchema,
} from '@/schemas/block-layout'
import type { BlockType } from '@/schemas/block-layout'

/**
 * 블록 노출 설정 API (경로·응답 정본은 ARCH-FDH-145 §5.1).
 *
 * **쓰기 경로가 둘뿐이다** — 반영(`publish`)과 상속 복귀(`DELETE`). 편집본을 서버에 두지
 * 않으므로(SD-14) 「편집본 저장」에 해당하는 함수가 여기 없고, 편집 중에는 아무 요청도 나가지
 * 않는다.
 */

/** 회차 목록 한 페이지의 행 수. 1000화 작품을 한 화면에 펼치지 않기 위한 값이다(NFR-1). */
export const EPISODE_PAGE_SIZE = 100

export interface EpisodeListParams {
  page: number
  size?: number
  /** 시즌 필터. 비우면 전 시즌이다. */
  season?: number
}

/** 반영 본문의 항목 한 줄. 자리 번호는 **화면이 1부터 다시 매겨** 보낸다(SPEC §5.2). */
export interface BlockLayoutPublishItem {
  blockType: BlockType
  displayOrder: number
}

export function animeBlockLayoutQueryOptions(animeId: number) {
  return queryOptions({
    queryKey: ['block-layout', animeId],
    queryFn: () =>
      apiRequest(`/v1/anime/${animeId}/block-layout`, {
        schema: blockLayoutSchema,
      }),
  })
}

export function episodeBlockLayoutQueryOptions(
  animeId: number,
  episodeId: number,
) {
  return queryOptions({
    queryKey: ['block-layout', animeId, episodeId],
    queryFn: () =>
      apiRequest(`/v1/anime/${animeId}/episodes/${episodeId}/block-layout`, {
        schema: episodeBlockLayoutSchema,
      }),
  })
}

/**
 * 회차 목록.
 *
 * `startAbsolute`를 쿼리 키에 두지 않는다 — 번호 점프는 «그 회차가 든 페이지로 가라»는
 * 일회성 지시라, 서버가 돌려준 `page`로 갈아탄 뒤에는 보통의 페이지 조회와 같아야 한다.
 * 키에 남기면 같은 페이지가 진입 경로에 따라 두 벌로 캐시된다.
 */
export function episodeListQueryOptions(
  animeId: number,
  { page, size = EPISODE_PAGE_SIZE, season }: EpisodeListParams,
) {
  const query = new URLSearchParams({ page: String(page), size: String(size) })
  if (season !== undefined) query.set('season', String(season))

  return queryOptions({
    queryKey: ['block-layout-episodes', animeId, { page, size, season }],
    queryFn: () =>
      apiRequest(`/v1/anime/${animeId}/episodes?${query.toString()}`, {
        schema: adminEpisodePageSchema,
      }),
  })
}

/** 통산 번호가 든 페이지를 서버에게 물어 그 페이지 번호만 얻는다 — 목록 자체는 쿼리가 다시 읽는다. */
export async function findEpisodePage(
  animeId: number,
  absoluteNumber: number,
  { size = EPISODE_PAGE_SIZE, season }: Omit<EpisodeListParams, 'page'> = {},
): Promise<{ page: number; found: boolean }> {
  const query = new URLSearchParams({
    startAbsolute: String(absoluteNumber),
    size: String(size),
  })
  if (season !== undefined) query.set('season', String(season))

  const result = await apiRequest(
    `/v1/anime/${animeId}/episodes?${query.toString()}`,
    { schema: adminEpisodePageSchema },
  )
  return {
    page: result.page,
    // 그 작품(또는 시즌)에 없는 번호는 오류가 아니라 «빈 목록 + 첫 페이지»로 온다.
    found: result.items.some((row) => row.absoluteNumber === absoluteNumber),
  }
}

/**
 * 시즌 목록.
 *
 * **계약에 시즌 카탈로그가 없다** — 회차 목록 응답이 회차마다 `seasonNumber`를 실어 줄 뿐이다.
 * 그래서 마지막 회차 하나를 집어 그 회차의 시즌 번호를 시즌 수로 삼는다(시즌 번호는 1부터 이어진다).
 * 요청 둘 다 `size=1`이고 결과는 캐시에 남아 시즌 탭을 그리는 동안 다시 나가지 않는다.
 *
 * 시안의 시즌 탭에 붙은 회차 범위(`561–800화`)와 예외 개수 배지는 이 계약으로 만들 수 없어 비웠다.
 */
export function seasonCatalogQueryOptions(animeId: number) {
  return queryOptions({
    queryKey: ['block-layout-seasons', animeId],
    queryFn: async () => {
      const first = await apiRequest(
        `/v1/anime/${animeId}/episodes?page=1&size=1`,
        { schema: adminEpisodePageSchema },
      )
      if (first.totalCount === 0) return { seasonCount: 0 }
      const last = await apiRequest(
        `/v1/anime/${animeId}/episodes?page=${first.totalCount}&size=1`,
        { schema: adminEpisodePageSchema },
      )
      return { seasonCount: last.items[0]?.seasonNumber ?? 1 }
    },
  })
}

export function publishAnimeBlockLayout(
  animeId: number,
  items: BlockLayoutPublishItem[],
) {
  return apiRequest(`/v1/anime/${animeId}/block-layout/publish`, {
    method: 'POST',
    body: { items },
    schema: blockLayoutPublishSchema,
  })
}

export function publishEpisodeBlockLayout(
  animeId: number,
  episodeId: number,
  items: BlockLayoutPublishItem[],
) {
  return apiRequest(
    `/v1/anime/${animeId}/episodes/${episodeId}/block-layout/publish`,
    { method: 'POST', body: { items }, schema: blockLayoutPublishSchema },
  )
}

/** 상속 복귀 — 그 회차의 구성 행을 지운다. 되돌릴 구성이 없어도 성공이다. */
export function revertEpisodeToInheritance(animeId: number, episodeId: number) {
  return apiSend(`/v1/anime/${animeId}/episodes/${episodeId}/block-layout`, {
    method: 'DELETE',
  })
}

const GENERIC_PUBLISH_FAILURE =
  '반영하지 못했습니다. 잠시 후 다시 시도해 주세요.'

/**
 * 반영 실패를 사람이 읽는 한 줄로 바꾼다.
 *
 * **거부된 블록 이름을 반드시 싣는다**(FR-5 · 케이스 13) — 「생성되지 않은 블록이 있습니다」만
 * 보여 주면 어드민이 10종 중 무엇을 빼야 하는지 알 수 없다. 그 목록은 `409` 응답의 확장 필드
 * `blockTypes`로 온다.
 */
export function describePublishFailure(
  error: unknown,
  labelOf: (blockType: string) => string,
): string {
  if (!(error instanceof ApiError)) return GENERIC_PUBLISH_FAILURE

  if (error.type === 'block-not-generated') {
    const blockTypes = error.body?.blockTypes
    const names = Array.isArray(blockTypes)
      ? blockTypes.map((blockType) => labelOf(String(blockType)))
      : []
    return names.length > 0
      ? `아직 생성되지 않은 블록이 있어 반영하지 못했습니다: ${names.join(' · ')}`
      : '아직 생성되지 않은 블록이 있어 반영하지 못했습니다.'
  }
  if (error.type === 'invalid-request') {
    return '요청 형식이 올바르지 않아 반영하지 못했습니다.'
  }
  if (error.type === 'anime-not-found' || error.type === 'episode-not-found') {
    return '대상을 찾지 못했습니다. 목록을 새로 불러와 주세요.'
  }
  return GENERIC_PUBLISH_FAILURE
}
