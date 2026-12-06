import { infiniteQueryOptions, queryOptions } from '@tanstack/react-query'
import { apiRequest } from '@/lib/fetch-client'
import {
  factCommandResponseSchema,
  factEvidenceSchema,
  factFieldRulesSchema,
  factPageSchema,
  factUsageSchema,
  rebuildPendingSchema,
} from '@/schemas/fact-list'
import type {
  FactCorrectionRequest,
  FactRemovalRequest,
} from '@/schemas/fact-list'

/**
 * 원천 사실 목록의 조회 5종·쓰기 2종.
 *
 * 화면은 영역마다 따로 읽는다(목록·필드 규칙·쓰인 뷰·근거·다시 만들어질 뷰) — 한 영역이 실패해도
 * 나머지가 선다. 작품 번호는 키에 늘 숫자로 싣는다: 라우트 파라미터는 문자열로 오고, '12'와 12가
 * 다른 키가 되면 앞자리 무효화가 빗나간다.
 */

/** 목록 필터 — 생략한 칸은 서버가 전체로 읽는다. 쪽 크기는 보내지 않는다(서버 기본). */
export interface FactListFilter {
  episode?: number
  block?: string
  subject?: string[]
  risk?: string
}

/** 사실 하나를 고르는 좌표 — 쓰인 뷰·근거 조회와 쓰기가 같이 쓴다. */
export interface FactCoordinate {
  episode: number
  block: string
  foldKey: string
}

export function fetchFactPage(
  animeId: number,
  filter: FactListFilter,
  cursor: string | null,
  signal?: AbortSignal,
) {
  const params = new URLSearchParams()
  if (filter.episode !== undefined) {
    params.set('episode', String(filter.episode))
  }
  if (filter.block !== undefined) params.set('block', filter.block)
  // 대상은 반복 파라미터다 — 키마다 한 번씩 싣는다.
  for (const key of filter.subject ?? []) params.append('subject', key)
  if (filter.risk !== undefined) params.set('risk', filter.risk)
  if (cursor !== null) params.set('cursor', cursor)
  const query = params.toString()

  return apiRequest(
    `/v1/anime/${animeId}/facts${query.length > 0 ? `?${query}` : ''}`,
    { schema: factPageSchema, signal },
  )
}

/** 필터를 키에 실을 모양으로 — 생략한 칸이 키에 `undefined`로 남지 않게 뺀다. */
function filterKeyOf(filter: FactListFilter) {
  return Object.fromEntries(
    Object.entries(filter).filter(([, value]) => value !== undefined),
  ) as FactListFilter
}

export function factListQueryKey(animeId: number) {
  return ['anime', animeId, 'facts'] as const
}

/**
 * 사실 목록 — 대상 단위로 끊어 받는다. 한 쪽이 서버에서 작품 전체를 다시 계산하는 무거운 요청이라
 * 저절로는 다시 받지 않는다: 오래됐다고 보지 않고(받은 쪽을 전부 차례로 다시 받는 일이 없게), 실패해도
 * 곧바로 한 번 더 보내지 않는다(다시 시도 단추가 있다). 갱신은 「새로 읽기」와 쓰기 뒤 대상 갱신이 맡고,
 * 화면을 떠나 캐시가 비면 다음 진입은 첫 쪽부터 새로 받는다.
 */
export function factListQueryOptions(animeId: number, filter: FactListFilter) {
  return infiniteQueryOptions({
    queryKey: [...factListQueryKey(animeId), 'list', filterKeyOf(filter)],
    queryFn: ({ pageParam, signal }) =>
      fetchFactPage(animeId, filter, pageParam, signal),
    initialPageParam: null as string | null,
    getNextPageParam: (page) => page.nextCursor,
    staleTime: Infinity,
    retry: 0,
    refetchOnWindowFocus: false,
  })
}

/**
 * 한 대상의 전 회차 — 필터로 일부 회차만 받은 상태에서 대상 전체를 지울 때 경고를 계산한다.
 * 끊어 받기 목록 키와 모양이 섞이지 않게 다른 가지에 둔다.
 */
export function factSubjectAllQueryOptions(
  animeId: number,
  block: string,
  subjectKey: string,
) {
  return queryOptions({
    queryKey: [
      ...factListQueryKey(animeId),
      'subject-all',
      block,
      subjectKey,
    ] as const,
    queryFn: ({ signal }) =>
      fetchFactPage(animeId, { block, subject: [subjectKey] }, null, signal),
    retry: 0,
  })
}

function coordinateParams({ episode, block, foldKey }: FactCoordinate) {
  return new URLSearchParams({ episode: String(episode), block, foldKey })
}

export function fetchFactUsage(animeId: number, fact: FactCoordinate) {
  return apiRequest(
    `/v1/anime/${animeId}/facts/usage?${coordinateParams(fact).toString()}`,
    { schema: factUsageSchema },
  )
}

/** 쓰인 뷰 — 펼칠 때만 읽는다. 같은 키 사실은 같은 사용처를 나눠 쓴다(회차·저장 키 단위). */
export function factUsageQueryOptions(
  animeId: number,
  { episode, block, foldKey }: FactCoordinate,
) {
  return queryOptions({
    queryKey: [
      ...factListQueryKey(animeId),
      'usage',
      episode,
      block,
      foldKey,
    ] as const,
    queryFn: () => fetchFactUsage(animeId, { episode, block, foldKey }),
  })
}

export function fetchFactEvidence(
  animeId: number,
  fact: FactCoordinate & { ordinal: number },
) {
  const params = coordinateParams(fact)
  params.set('ordinal', String(fact.ordinal))
  return apiRequest(
    `/v1/anime/${animeId}/facts/evidence?${params.toString()}`,
    { schema: factEvidenceSchema },
  )
}

/** 근거 — 열 때만 읽는다. */
export function factEvidenceQueryOptions(
  animeId: number,
  { episode, block, foldKey, ordinal }: FactCoordinate & { ordinal: number },
) {
  return queryOptions({
    queryKey: [
      ...factListQueryKey(animeId),
      'evidence',
      episode,
      block,
      foldKey,
      ordinal,
    ] as const,
    queryFn: () =>
      fetchFactEvidence(animeId, { episode, block, foldKey, ordinal }),
  })
}

export function fetchFactFieldRules() {
  return apiRequest('/v1/fact-field-rules', { schema: factFieldRulesSchema })
}

/** 필드 규칙 — 마이그레이션 배포 때만 바뀌어 한 번 읽으면 계속 쓴다. */
export function factFieldRulesQueryOptions() {
  return queryOptions({
    queryKey: ['fact-field-rules'] as const,
    queryFn: fetchFactFieldRules,
    staleTime: Infinity,
  })
}

export function fetchRebuildPending(animeId: number) {
  return apiRequest(`/v1/anime/${animeId}/rebuild-pending`, {
    schema: rebuildPendingSchema,
  })
}

/** 다음 증분 잡에서 다시 만들어질 뷰 수 — 쓰기 뒤 바로 달라지므로 늘 다시 읽는다. */
export function rebuildPendingQueryOptions(animeId: number) {
  return queryOptions({
    queryKey: ['anime', animeId, 'rebuild-pending'] as const,
    queryFn: () => fetchRebuildPending(animeId),
    staleTime: 0,
  })
}

/** 사실 고치기 — 바꾼 항목마다 명령 한 건. 하나라도 거절이면 아무것도 남지 않는다. */
export function submitFactCorrection(
  animeId: number,
  request: FactCorrectionRequest,
) {
  return apiRequest(`/v1/anime/${animeId}/facts/corrections`, {
    method: 'POST',
    body: request,
    schema: factCommandResponseSchema,
  })
}

/** 사실 지우기 — 단위(항목·회차 사실·대상 전체)에 맞는 삭제 명령 한 건. */
export function submitFactRemoval(
  animeId: number,
  request: FactRemovalRequest,
) {
  return apiRequest(`/v1/anime/${animeId}/facts/removals`, {
    method: 'POST',
    body: request,
    schema: factCommandResponseSchema,
  })
}
