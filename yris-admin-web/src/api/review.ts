import { queryOptions } from '@tanstack/react-query'
import { apiRequest, apiSend } from '@/lib/fetch-client'
import {
  commandEnqueueResponseSchema,
  reviewQueuePageSchema,
  reviewViewDetailSchema,
  viewCommandListSchema,
  viewVersionDetailSchema,
  viewVersionListSchema,
} from '@/schemas/review'

/**
 * 검수 작업대의 조회 5종·조작 5종.
 *
 * 이 화면에는 폴링이 없다 — 조작 뒤 정해진 재조회만 돈다(`use-view-actions.ts`의 재조회
 * 지도). 조회는 영역과 1:1이라 한 영역이 실패해도 나머지 영역은 그대로 선다.
 *
 * 요청은 전부 공용 fetch 래퍼를 지난다 — 직접 `fetch`를 부르면 `credentials: 'include'`와
 * 401 세션 종료가 함께 빠진다. 실패의 상태 코드·슬러그는 래퍼가 `ApiError`에 실어 준다.
 */

export interface ReviewViewsQuery {
  /** 생략하면 서버가 최대 경계의 행을 준다(맨몸 진입 규약). */
  boundary?: number
  lang: string
  unreviewedOnly: boolean
}

export function fetchReviewViews(animeId: string, query: ReviewViewsQuery) {
  const params = new URLSearchParams({ lang: query.lang })
  if (query.boundary !== undefined) {
    params.set('boundary', String(query.boundary))
  }
  if (query.unreviewedOnly) {
    params.set('unreviewedOnly', 'true')
  }

  return apiRequest(`/v1/anime/${animeId}/views?${params.toString()}`, {
    schema: reviewQueuePageSchema,
  })
}

export function reviewViewsQueryOptions(
  animeId: string,
  { boundary, lang, unreviewedOnly }: ReviewViewsQuery,
) {
  return queryOptions({
    // 축 4값이 키에 들어가 축을 옮기면 다른 캐시를 읽는다.
    queryKey: [
      'views',
      animeId,
      boundary ?? null,
      lang,
      unreviewedOnly,
    ] as const,
    queryFn: () =>
      fetchReviewViews(animeId, { boundary, lang, unreviewedOnly }),
  })
}

export function fetchViewDetail(viewKey: string) {
  return apiRequest(`/v1/views/${encodeURIComponent(viewKey)}`, {
    schema: reviewViewDetailSchema,
  })
}

export function viewDetailQueryOptions(viewKey: string) {
  return queryOptions({
    queryKey: ['view', viewKey] as const,
    queryFn: () => fetchViewDetail(viewKey),
  })
}

export function fetchViewVersions(viewKey: string) {
  return apiRequest(`/v1/views/${encodeURIComponent(viewKey)}/versions`, {
    schema: viewVersionListSchema,
  })
}

export function viewVersionsQueryOptions(viewKey: string) {
  return queryOptions({
    queryKey: ['view', viewKey, 'versions'] as const,
    queryFn: () => fetchViewVersions(viewKey),
  })
}

export function fetchViewVersionDetail(viewKey: string, version: number) {
  return apiRequest(
    `/v1/views/${encodeURIComponent(viewKey)}/versions/${version}`,
    { schema: viewVersionDetailSchema },
  )
}

export function viewVersionDetailQueryOptions(
  viewKey: string,
  version: number,
) {
  return queryOptions({
    // 열어 본 판만 캐시에 쌓인다 — 목록은 본문을 싣지 않는다.
    queryKey: ['view', viewKey, 'version', version] as const,
    queryFn: () => fetchViewVersionDetail(viewKey, version),
  })
}

export function fetchViewCommands(animeId: string, viewKey: string) {
  return apiRequest(
    `/v1/anime/${animeId}/pending-commands?viewKey=${encodeURIComponent(viewKey)}`,
    { schema: viewCommandListSchema },
  )
}

export function viewCommandsQueryOptions(animeId: string, viewKey: string) {
  return queryOptions({
    // 작품 전체 명령 카드(개요 탭)와 같은 표면이라 키 앞자리를 공유하고 뷰로만 좁힌다 — 개요
    // 쪽이 작품 값을 숫자로 두므로 여기서도 숫자로 맞춰야 앞자리가 실제로 겹친다.
    queryKey: ['anime', Number(animeId), 'pending-commands', viewKey] as const,
    queryFn: () => fetchViewCommands(animeId, viewKey),
  })
}

/** 승인·일괄 승인·검역 해제·승인 취소가 모두 이 호출이다 — 목표 상태로 갈린다. */
export function promoteViews(
  viewKeys: string[],
  targetStatus: 'validated' | 'approved' | 'draft',
  reason?: string,
) {
  return apiSend('/v1/views/promote', {
    method: 'POST',
    body: {
      viewKeys,
      targetStatus,
      ...(reason ? { reason } : {}),
    },
  })
}

/**
 * 검역 유지 확인. 상태는 그대로고 확인자·시각만 남는다(재확인은 마지막 확인자·시각으로 덮는다).
 * 사유는 받지 않는다 — 계약 함수에 그 자리가 없고 서버도 본문을 읽지 않는다.
 */
export function confirmQuarantineHold(viewKey: string) {
  return apiSend(`/v1/views/${encodeURIComponent(viewKey)}/hold-quarantine`, {
    method: 'POST',
  })
}

/** 대표 버전 지정 — 직전 판 복귀도 같은 호출이다. */
export function selectActiveVersion(viewKey: string, version: number) {
  return apiSend(`/v1/views/${encodeURIComponent(viewKey)}/active-version`, {
    method: 'POST',
    body: { version },
  })
}

export interface CommandEnqueueRequest {
  commandType: string
  targetKey: { viewKey: string }
  reason: string
  /** 재생성·재번역만 싣는다. */
  instruction?: string
  /**
   * 값 교정 전용. 카드 자리(`viewPath`)는 상세가 준 값을 그대로 되돌려 보낸다 —
   * 근원 축(접기 키·사실 경로)은 어느 방식에서도 싣지 않는다(서버가 카드 대응에서 채운다).
   * 방식을 생략하면 이 뷰만 고치기다. 카드 삭제는 고칠 필드를 싣지 않는다. 원천 사실 고치기는
   * 고른 회차 사실의 순번(`sourceIndex`)만 싣고, 회차·사실 경로는 서버가 그 순번으로 채운다.
   */
  correction?: {
    mode?: CorrectionMode
    viewPath: string
    correctedFields?: Record<string, unknown>
    sourceIndex?: number
  }
}

/** 값 교정의 세 방식 — 이 뷰만 고치기·원천 사실 고치기·카드 삭제. */
export type CorrectionMode = 'view' | 'source' | 'remove'

export function enqueueCommand(request: CommandEnqueueRequest) {
  return apiRequest('/v1/commands', {
    method: 'POST',
    body: request,
    schema: commandEnqueueResponseSchema,
  })
}

/** 미소화 명령 취소. 사유가 필수라 트림한 값을 그대로 보낸다. */
export function cancelCommand(commandId: string, reason: string) {
  return apiSend(`/v1/commands/${commandId}/cancel`, {
    method: 'POST',
    body: { reason: reason.trim() },
  })
}
