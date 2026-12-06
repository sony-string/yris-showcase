import { queryOptions } from '@tanstack/react-query'
import { apiRequest } from '@/lib/api-client'
import { withVisitorHandover } from '@/lib/visitor-id'
import { guideRequestListSchema } from '@/schemas/guide-request'
import type { AuthScope } from '@/api/anime'

/**
 * 가이드 요청 계약의 소비부(짝: `schemas/guide-request.ts`).
 *
 * 회원은 토큰으로, 비회원은 방문자 번호(쿠키 · `X-Yris-Visitor-Id`)로 자기 요청을 가른다. 회원
 * 요청에도 번호를 싣는다 — core-api가 회원 요청마다 그 번호의 비회원 요청을 계정으로 옮긴다(LD-26). 넘겨줄 예전 번호가
 * 있으면 그 번호를 대신 싣는다(`withVisitorHandover`).
 * 넣기·취소는 멱등이라 같은 요청을 다시 보내도 결과가 같다 — 실패 뒤 「다시 시도」가 그대로
 * 재전송하는 근거다.
 */

export type GuideRequestAction = 'request' | 'cancel'

/**
 * 요청 상태의 queryKey — 인증 스코프로 가르고, 비회원은 방문자 번호까지 넣는다. core-api가 번호를
 * 새로 정하거나 바꾸면 다른 캐시를 읽게 된다.
 */
export function guideRequestsQueryKey(
  authScope: AuthScope,
  visitorId: string | null,
) {
  return authScope === 'member'
    ? (['guide-requests', 'member'] as const)
    : (['guide-requests', 'anon', visitorId] as const)
}

export async function fetchGuideRequests(
  authScope: AuthScope,
  visitorId: string | null,
): Promise<number[]> {
  // 방문자 번호가 없으면 요청한 적이 없는 브라우저다 — 묻지 않는다.
  if (authScope === 'anon' && visitorId === null) return []
  const body = await withVisitorHandover((headers) =>
    authScope === 'member'
      ? apiRequest('/v1/guide-requests', { auth: true, headers })
      : apiRequest('/v1/visitors/guide-requests', { headers }),
  )
  return guideRequestListSchema.parse(body).animeIds
}

export function guideRequestsQueryOptions(
  authScope: AuthScope,
  visitorId: string | null,
) {
  return queryOptions({
    queryKey: guideRequestsQueryKey(authScope, visitorId),
    queryFn: () => fetchGuideRequests(authScope, visitorId),
  })
}

/**
 * 넣기(PUT)·취소(DELETE) 한 건. 성공은 204라 돌려줄 값이 없다. 번호가 없는 비회원의 첫 요청은 헤더
 * 없이 나가고 core-api가 정한 번호를 응답 헤더로 받는다.
 */
export async function saveGuideRequest(params: {
  animeId: number
  action: GuideRequestAction
  authScope: AuthScope
}): Promise<void> {
  const method = params.action === 'request' ? 'PUT' : 'DELETE'
  await withVisitorHandover((headers) =>
    params.authScope === 'member'
      ? apiRequest(`/v1/guide-requests/${params.animeId}`, {
          method,
          auth: true,
          headers,
        })
      : apiRequest(`/v1/visitors/guide-requests/${params.animeId}`, {
          method,
          headers,
        }),
  )
}
