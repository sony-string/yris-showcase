import { queryOptions } from '@tanstack/react-query'
import { apiRequest, apiSend } from '@/lib/fetch-client'
import { enrichmentCandidatePageSchema } from '@/schemas/enrichment'

/**
 * 보강 후보 탭의 조회 하나와 쓰기 둘 (경로 정본은 ARCH-FDH-143 §5).
 *
 * **좁히기·정렬·쪽 나누기를 전부 서버가 한다**(ARCH §6 D-1). 형제 탭 셋의 「전량 응답 + 화면이
 * 좁히기」 규약을 이 탭만 쓰지 않는다 — 행 하나가 구조 본문 전량과 하네스 지적 전량을 싣기 때문이다.
 * 좁히기·쪽이 바뀌면 조회 키가 바뀌고 네트워크가 돈다.
 *
 * **쪽 크기를 요청에 싣지 않는다** — 서버 기본값을 그대로 쓰고, 화면은 **응답이 돌려준 쪽 크기**를
 * 「쪽당 N건」으로 그린다(SPEC §3).
 *
 * 쓰기 둘의 성공 응답은 빈 바디다 — 화면이 곧바로 목록을 다시 읽어 판정 축이 바뀐 것을 확인한다.
 * 낙관적 업데이트를 두지 않는다(ARCH §3).
 *
 * 요청은 전부 공용 fetch 래퍼를 지난다 — 직접 `fetch`를 부르면 `credentials: 'include'`와
 * 401 세션 종료가 함께 빠진다(`lib/fetch-client.ts`).
 */

/**
 * 미통과 조건 슬러그 5종 — `condition_` 접두를 뗀 kebab-case다(SPEC-FDH-143-api §3).
 *
 * 어휘가 서버와 갈리면 400이 아니라 **조용히 0건**이 온다. 화면이 드롭다운으로만 값을 내는 것이
 * 그 실패에 대한 화면 쪽 방벽이다(SPEC §8).
 */
export const FAILED_CONDITIONS = [
  'line-cite',
  'confidence',
  'no-forward-bleed',
  'harness',
  'no-new-entity',
] as const

export type FailedCondition = (typeof FAILED_CONDITIONS)[number]

/** 요청이 나르는 좁히기 4축 + 쪽. `null`은 그 축을 걸지 않는다는 뜻이다. */
export interface EnrichmentCandidateRequest {
  episodeFrom: number | null
  episodeTo: number | null
  blockType: string | null
  failedCondition: string | null
  page: number
}

/** 좁히기 없음 · 1쪽 — 주소에 아무 것도 없을 때의 조회이자 `invalid-query`에서 되돌아갈 자리다. */
export const DEFAULT_ENRICHMENT_REQUEST: EnrichmentCandidateRequest = {
  episodeFrom: null,
  episodeTo: null,
  blockType: null,
  failedCondition: null,
  page: 1,
}

function toSearch(request: EnrichmentCandidateRequest) {
  const params = new URLSearchParams()
  if (request.episodeFrom !== null) {
    params.set('episodeFrom', String(request.episodeFrom))
  }
  if (request.episodeTo !== null) {
    params.set('episodeTo', String(request.episodeTo))
  }
  if (request.blockType !== null) params.set('blockType', request.blockType)
  if (request.failedCondition !== null) {
    params.set('failedCondition', request.failedCondition)
  }
  params.set('page', String(request.page))
  return params.toString()
}

export function fetchEnrichmentCandidatePage(
  animeId: string,
  request: EnrichmentCandidateRequest,
) {
  return apiRequest(
    `/v1/anime/${animeId}/enrichment-candidates?${toSearch(request)}`,
    { schema: enrichmentCandidatePageSchema },
  )
}

/**
 * 키가 (작품, 좁히기 4축 + 쪽)을 담아 조합마다 별개 캐시 항목이다 — 주소가 곧 조회 키라
 * 뒤로가기·링크 진입이 그대로 캐시 적중이다(SPEC §5).
 */
export function enrichmentCandidatePageQueryOptions(
  animeId: string,
  request: EnrichmentCandidateRequest,
) {
  return queryOptions({
    queryKey: ['anime', animeId, 'enrichment-candidates', request] as const,
    queryFn: () => fetchEnrichmentCandidatePage(animeId, request),
  })
}

/** 그 작품의 보강 후보 조회 전량 — 쓰기 뒤 `resetQueries`가 비우는 모수다. */
export function enrichmentCandidatesQueryKey(animeId: string) {
  return ['anime', animeId, 'enrichment-candidates'] as const
}

/** 적재 요청이 실을 수 있는 판정값 — 응답의 판정 축과 같은 어휘다(ARCH §5). */
export type SubmittedDecision = 'promote' | 'reject'

/**
 * 판정 적재 — 승격·반려.
 *
 * 본문은 `decision`과 (값이 있으면) `reason`뿐이다. **교정값·수리 지침 칸을 만들지 않고 행위자
 * 칸도 만들지 않는다** — 앞은 계약이 이 두 유형에 금지하고(FR-4), 뒤는 세션에서만 와야 한다(FR-5).
 */
export function submitEnrichmentDecision(
  animeId: string,
  candidateId: string,
  decision: SubmittedDecision,
  reason: string,
) {
  const trimmed = reason.trim()
  return apiSend(
    `/v1/anime/${animeId}/enrichment-candidates/${encodeURIComponent(candidateId)}/decisions`,
    {
      method: 'POST',
      body: trimmed === '' ? { decision } : { decision, reason: trimmed },
    },
  )
}

/**
 * 판정 회수 — 지목 축이 **명령이 아니라 후보**다(SD-6).
 *
 * 사유는 선택 입력이라 비어도 회수가 막히지 않는다(FR-7).
 */
export function withdrawEnrichmentDecision(
  animeId: string,
  candidateId: string,
  reason: string,
) {
  const trimmed = reason.trim()
  return apiSend(
    `/v1/anime/${animeId}/enrichment-candidates/${encodeURIComponent(candidateId)}/decision`,
    { method: 'DELETE', body: trimmed === '' ? {} : { reason: trimmed } },
  )
}
