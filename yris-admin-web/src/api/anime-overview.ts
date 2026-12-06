import { queryOptions } from '@tanstack/react-query'
import { apiRequest, apiSend } from '@/lib/fetch-client'
import {
  animeJobProgressSchema,
  animeRegistrationSchema,
  blockingSignalsSchema,
  jobCancelResponseSchema,
  jobListSchema,
} from '@/schemas/anime-overview'
import { DASHBOARD_POLL_INTERVAL_MS } from './polling'

/**
 * 개요 탭 조회 5종은 화면 영역과 1:1이다 — 한 영역이 두 조회에 걸치지 않아야 영역 격리가
 * 구조로 성립한다. 다섯이 같은 폴링 주기를 공유해 화면 전체가 같은 시점을 말한다.
 *
 * 요청은 전부 공용 fetch 래퍼를 지난다 — 직접 `fetch`를 부르면 `credentials: 'include'`와
 * 401 세션 종료가 함께 빠진다. 실패의 슬러그는 래퍼가 `ApiError.type`에 실어 준다.
 */

export function fetchAnimeProgress(animeId: string) {
  return apiRequest(`/v1/anime/${animeId}/progress`, {
    schema: animeJobProgressSchema,
  })
}

export function animeProgressQueryOptions(animeId: string) {
  return queryOptions({
    queryKey: ['anime', Number(animeId), 'progress'] as const,
    queryFn: () => fetchAnimeProgress(animeId),
    refetchInterval: DASHBOARD_POLL_INTERVAL_MS,
  })
}

export function fetchAnimeRegistration(animeId: string) {
  return apiRequest(`/v1/anime/${animeId}/registration`, {
    schema: animeRegistrationSchema,
  })
}

export function animeRegistrationQueryOptions(animeId: string) {
  return queryOptions({
    queryKey: ['anime', animeId, 'registration'] as const,
    queryFn: () => fetchAnimeRegistration(animeId),
    refetchInterval: DASHBOARD_POLL_INTERVAL_MS,
  })
}

export function fetchBlockingSignals(animeId: string) {
  return apiRequest(`/v1/anime/${animeId}/blocking-signals`, {
    schema: blockingSignalsSchema,
  })
}

export function blockingSignalsQueryOptions(animeId: string) {
  return queryOptions({
    queryKey: ['anime', animeId, 'blocking-signals'] as const,
    queryFn: () => fetchBlockingSignals(animeId),
    refetchInterval: DASHBOARD_POLL_INTERVAL_MS,
  })
}

export function fetchJobList(animeId: string) {
  return apiRequest(`/v1/anime/${animeId}/jobs`, { schema: jobListSchema })
}

export function jobListQueryOptions(animeId: string) {
  return queryOptions({
    queryKey: ['anime', Number(animeId), 'jobs'] as const,
    queryFn: () => fetchJobList(animeId),
    refetchInterval: DASHBOARD_POLL_INTERVAL_MS,
  })
}

/** 잡 취소 요청. 사유는 선택이고, 응답의 접수 스탬프를 화면이 그대로 그린다. */
export function cancelJob(jobId: string, reason: string) {
  const trimmed = reason.trim()
  return apiRequest(`/v1/jobs/${jobId}/cancel`, {
    method: 'POST',
    body: trimmed.length > 0 ? { reason: trimmed } : {},
    schema: jobCancelResponseSchema,
  })
}

/** 미소화 명령 취소. 사유가 필수라 트림한 값을 그대로 보낸다. */
export function cancelCommand(commandId: string, reason: string) {
  return apiSend(`/v1/commands/${commandId}/cancel`, {
    method: 'POST',
    body: { reason: reason.trim() },
  })
}
