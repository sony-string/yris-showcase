import { http, HttpResponse } from 'msw'
import { resolveMockVisitorId, visitorIdHeader } from '@/mocks/visitor'

/**
 * 작품 좋아요 목 (SPEC-FDH-401 §5) — 회원 한 벌과 방문자 번호별 좋아요. 누르기·취소는 멱등이고, 비회원
 * 좋아요를 회원 쪽으로 옮기지 않는다(SD-5). 요청 한도(429)는 흉내 내지 않는다 — 테스트가 `server.use()`로 덮는다.
 */

const mockLikes = {
  member: new Set<number>(),
  visitors: new Map<string, Set<number>>(),
}

export function resetMockAnimeLikes(): void {
  mockLikes.member = new Set()
  mockLikes.visitors = new Map()
}

function isAuthenticated(request: Request): boolean {
  return request.headers.get('Authorization')?.startsWith('Bearer ') === true
}

function unauthenticated() {
  return HttpResponse.json(
    { type: 'unauthenticated', title: 'unauthenticated', status: 401 },
    { status: 401, headers: { 'Content-Type': 'application/problem+json' } },
  )
}

function visitorLikes(visitorId: string): Set<number> {
  const existing = mockLikes.visitors.get(visitorId)
  if (existing) return existing
  const created = new Set<number>()
  mockLikes.visitors.set(visitorId, created)
  return created
}

export const animeLikeHandlers = [
  http.get('*/v1/anime/:animeId/like', ({ request, params }) => {
    if (!isAuthenticated(request)) return unauthenticated()
    return HttpResponse.json({
      liked: mockLikes.member.has(Number(params.animeId)),
    })
  }),
  http.put('*/v1/anime/:animeId/like', ({ request, params }) => {
    if (!isAuthenticated(request)) return unauthenticated()
    mockLikes.member.add(Number(params.animeId))
    return new HttpResponse(null, { status: 204 })
  }),
  http.delete('*/v1/anime/:animeId/like', ({ request, params }) => {
    if (!isAuthenticated(request)) return unauthenticated()
    mockLikes.member.delete(Number(params.animeId))
    return new HttpResponse(null, { status: 204 })
  }),
  http.get('*/v1/visitors/anime/:animeId/like', ({ request, params }) => {
    const visitorId = resolveMockVisitorId(request)
    return HttpResponse.json(
      { liked: visitorLikes(visitorId).has(Number(params.animeId)) },
      { headers: visitorIdHeader(visitorId) },
    )
  }),
  http.put('*/v1/visitors/anime/:animeId/like', ({ request, params }) => {
    const visitorId = resolveMockVisitorId(request)
    visitorLikes(visitorId).add(Number(params.animeId))
    return new HttpResponse(null, {
      status: 204,
      headers: visitorIdHeader(visitorId),
    })
  }),
  http.delete('*/v1/visitors/anime/:animeId/like', ({ request, params }) => {
    const visitorId = resolveMockVisitorId(request)
    visitorLikes(visitorId).delete(Number(params.animeId))
    return new HttpResponse(null, {
      status: 204,
      headers: visitorIdHeader(visitorId),
    })
  }),
]
