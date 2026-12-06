import { keepPreviousData, queryOptions } from '@tanstack/react-query'
import { apiRequest } from '@/lib/fetch-client'
import {
  revealActivityPageSchema,
  revealGroupSchema,
  revealPageSchema,
  revealResultSchema,
} from '@/schemas/name-reveals'
import type {
  RevealKind,
  RevealRevertRow,
  RevealSaveRow,
} from '@/schemas/name-reveals'

/**
 * 공개 회차 탭의 조회 3종·쓰기 3종과 활동 기록의 공개 회차 변경 조회.
 *
 * 목록·상세·미리보기는 따로 읽는다 — 한 영역이 실패해도 나머지가 선다. 작품 번호는 이 탭의 키에 늘
 * 숫자로 싣고, 활동 기록 키만 그 탭 선례대로 문자열이다 — 섞으면 앞자리 무효화가 빗나간다.
 */

export interface RevealListRequest {
  kind: RevealKind
  q: string
  page: number
}

export function nameRevealsQueryKey(animeId: number) {
  return ['anime', animeId, 'name-reveals'] as const
}

export function fetchRevealPage(animeId: number, request: RevealListRequest) {
  const params = new URLSearchParams({
    kind: request.kind,
    page: String(request.page),
  })
  if (request.q.trim() !== '') params.set('q', request.q.trim())
  return apiRequest(`/v1/anime/${animeId}/name-reveals?${params.toString()}`, {
    schema: revealPageSchema,
  })
}

/** 목록 한 쪽 — 다시 받는 동안 앞 쪽을 그대로 두고 표를 흐리게 그린다. */
export function revealPageQueryOptions(
  animeId: number,
  { kind, q, page }: RevealListRequest,
) {
  return queryOptions({
    queryKey: [
      ...nameRevealsQueryKey(animeId),
      'list',
      { kind, q, page },
    ] as const,
    queryFn: () => fetchRevealPage(animeId, { kind, q, page }),
    placeholderData: keepPreviousData,
  })
}

export function fetchRevealGroup(animeId: number, groupRef: string) {
  return apiRequest(`/v1/anime/${animeId}/name-reveals/${groupRef}`, {
    schema: revealGroupSchema,
  })
}

export function revealGroupQueryOptions(animeId: number, groupRef: string) {
  return queryOptions({
    queryKey: [...nameRevealsQueryKey(animeId), 'group', groupRef] as const,
    queryFn: () => fetchRevealGroup(animeId, groupRef),
    // 수정 칸을 열 때마다 지금 값을 읽는다 — 낡은 `seen`으로 저장하면 곧장 충돌이다.
    staleTime: 0,
  })
}

export function previewReveal(
  animeId: number,
  groupRef: string,
  rows: RevealSaveRow[],
  signal?: AbortSignal,
) {
  return apiRequest(`/v1/anime/${animeId}/name-reveals/${groupRef}/preview`, {
    method: 'POST',
    body: { rows },
    schema: revealResultSchema,
    signal,
  })
}

/**
 * 미리보기 — 요청 지문과 기댄 지금 값의 서명이 키다. 같은 요청은 다시 부르지 않고, 수정 칸이 닫히면
 * 버린다(`gcTime: 0`). 실패해도 저장을 막지 않으므로 곧바로 한 번 더 보내지 않는다.
 */
export function revealPreviewQueryOptions(
  animeId: number,
  groupRef: string,
  { fingerprint, seen }: { fingerprint: string; seen: string },
  rows: RevealSaveRow[],
) {
  // eslint-disable-next-line @tanstack/query/exhaustive-deps -- 요청 지문과 서명이 줄 목록을 대신한다
  return queryOptions({
    queryKey: [
      ...nameRevealsQueryKey(animeId),
      'preview',
      groupRef,
      fingerprint,
      seen,
    ] as const,
    queryFn: ({ signal }) => previewReveal(animeId, groupRef, rows, signal),
    staleTime: 0,
    gcTime: 0,
    retry: 0,
  })
}

export function saveReveal(
  animeId: number,
  groupRef: string,
  rows: RevealSaveRow[],
  reason: string,
) {
  return apiRequest(`/v1/anime/${animeId}/name-reveals/${groupRef}`, {
    method: 'PUT',
    body: { rows, reason },
    schema: revealResultSchema,
  })
}

export function revertReveal(
  animeId: number,
  groupRef: string,
  rows: RevealRevertRow[],
  reason: string,
) {
  return apiRequest(`/v1/anime/${animeId}/name-reveals/${groupRef}/revert`, {
    method: 'POST',
    body: { rows, reason },
    schema: revealResultSchema,
  })
}

export function revealActivitiesQueryKey(animeId: number) {
  return ['anime', String(animeId), 'activities', 'reveals'] as const
}

export function fetchRevealActivities(animeId: number, page: number) {
  return apiRequest(`/v1/anime/${animeId}/activities/reveals?page=${page}`, {
    schema: revealActivityPageSchema,
  })
}

export function revealActivitiesQueryOptions(animeId: number, page: number) {
  return queryOptions({
    queryKey: [...revealActivitiesQueryKey(animeId), { page }] as const,
    queryFn: () => fetchRevealActivities(animeId, page),
  })
}
