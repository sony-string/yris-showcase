import { http, HttpResponse } from 'msw'
import {
  mockVisitorCookie,
  previousMockVisitorId,
  readMockVisitorId,
  resolveMockVisitorId,
  visitorIdHeader,
} from '@/mocks/visitor'

/**
 * 가이드 요청 목 — 회원 요청 한 벌과 방문자 번호별 요청을 들고 있다.
 *
 * 넣기·취소는 멱등이다(이미 있으면 그대로, 없어도 성공). core-api처럼 방문자 번호가 없는 비회원
 * 요청에는 새 번호를 정해 응답 헤더로 싣고, 회원 요청에 번호가 실려 있으면 그 번호의 요청을 회원
 * 쪽으로 옮긴다(LD-26). 쿠키와 다른 예전 번호가 헤더로 오면 그 번호의 요청을 쿠키 번호로 넘겨받는다. 횟수 제한(429)은 흉내 내지 않는다 — 실패 화면은 테스트가 `server.use()`로 덮는다.
 */

const mockGuideRequests = {
  member: new Set<number>(),
  visitors: new Map<string, Set<number>>(),
}

export function resetMockGuideRequests(): void {
  mockGuideRequests.member = new Set()
  mockGuideRequests.visitors = new Map()
}

/** 테스트가 서버에 이미 있는 요청을 세운다. */
export function setMockGuideRequests(
  member: number[],
  visitors: Record<string, number[]> = {},
): void {
  mockGuideRequests.member = new Set(member)
  mockGuideRequests.visitors = new Map(
    Object.entries(visitors).map(([id, ids]) => [id, new Set(ids)]),
  )
}

function problem(status: number, type: string) {
  return HttpResponse.json(
    { type, title: type, status, detail: `mock: ${type}`, instance: '/mock' },
    { status, headers: { 'Content-Type': 'application/problem+json' } },
  )
}

function isAuthenticated(request: Request): boolean {
  return request.headers.get('Authorization')?.startsWith('Bearer ') === true
}

function visitorSet(visitorId: string): Set<number> {
  const existing = mockGuideRequests.visitors.get(visitorId)
  if (existing) return existing
  const created = new Set<number>()
  mockGuideRequests.visitors.set(visitorId, created)
  return created
}

/** 한 번호의 비회원 요청을 다른 쪽(회원 · 다른 번호)으로 합치고 비운다. */
function moveVisitor(from: string, into: Set<number>): void {
  mockGuideRequests.visitors.get(from)?.forEach((id) => into.add(id))
  mockGuideRequests.visitors.delete(from)
}

/** 회원 요청 앞의 옮기기 — 쿠키 번호와 헤더 번호의 비회원 요청을 회원 쪽으로 합친다(LD-26). */
function adoptVisitor(request: Request): void {
  const ids = new Set([mockVisitorCookie(), readMockVisitorId(request)])
  ids.forEach((id) => {
    if (id !== null) moveVisitor(id, mockGuideRequests.member)
  })
}

/** 비회원 요청의 번호 — 쿠키와 다른 예전 번호가 헤더로 왔으면 그 번호의 요청을 먼저 넘겨받는다. */
function visitorOf(request: Request): string {
  const previous = previousMockVisitorId(request)
  const visitorId = resolveMockVisitorId(request)
  if (previous !== null) {
    const target = visitorSet(visitorId)
    moveVisitor(previous, target)
  }
  return visitorId
}

function list(ids: Set<number>, headers?: Record<string, string>) {
  return HttpResponse.json(
    { animeIds: [...ids].sort((a, b) => a - b) },
    { headers },
  )
}

export const guideRequestHandlers = [
  http.get('*/v1/guide-requests', ({ request }) => {
    if (!isAuthenticated(request)) return problem(401, 'unauthenticated')
    adoptVisitor(request)
    return list(mockGuideRequests.member)
  }),
  http.put('*/v1/guide-requests/:animeId', ({ request, params }) => {
    if (!isAuthenticated(request)) return problem(401, 'unauthenticated')
    adoptVisitor(request)
    mockGuideRequests.member.add(Number(params.animeId))
    return new HttpResponse(null, { status: 204 })
  }),
  http.delete('*/v1/guide-requests/:animeId', ({ request, params }) => {
    if (!isAuthenticated(request)) return problem(401, 'unauthenticated')
    adoptVisitor(request)
    mockGuideRequests.member.delete(Number(params.animeId))
    return new HttpResponse(null, { status: 204 })
  }),
  http.get('*/v1/visitors/guide-requests', ({ request }) => {
    const visitorId = visitorOf(request)
    return list(visitorSet(visitorId), visitorIdHeader(visitorId))
  }),
  http.put('*/v1/visitors/guide-requests/:animeId', ({ request, params }) => {
    const visitorId = visitorOf(request)
    visitorSet(visitorId).add(Number(params.animeId))
    return new HttpResponse(null, {
      status: 204,
      headers: visitorIdHeader(visitorId),
    })
  }),
  http.delete(
    '*/v1/visitors/guide-requests/:animeId',
    ({ request, params }) => {
      const visitorId = visitorOf(request)
      visitorSet(visitorId).delete(Number(params.animeId))
      return new HttpResponse(null, {
        status: 204,
        headers: visitorIdHeader(visitorId),
      })
    },
  ),
]
