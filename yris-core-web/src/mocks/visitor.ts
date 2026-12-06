import { VISITOR_ID_HEADER } from '@/lib/visitor-id'

/**
 * 목 core-api의 방문자 번호 필터 (ARCH-FDH-12 §5.6 · SPEC-FDH-12-core-api) — 실서버처럼 쿠키 →
 * 요청 헤더 → 새 번호 순으로 정하고 응답 헤더로 싣는다. 목은 HttpOnly 쿠키를 볼 수 없어 이 모듈의
 * 값(`mockCookie`)이 브라우저 쿠키 자리다 — 처음 정한 번호를 쿠키로 「내려 준」 것으로 둔다.
 *
 * 목 챗봇은 번호를 정하지 않는다(실서버도 그렇다) — 요청 헤더를 읽기만 한다(`readMockVisitorId`).
 */

const UUID_PATTERN =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i

let mockCookie: string | null = null

export function resetMockVisitorCookie(): void {
  mockCookie = null
}

/** 테스트가 「이 브라우저에 이미 쿠키가 있다」를 세운다. */
export function setMockVisitorCookie(visitorId: string): void {
  mockCookie = visitorId
}

export function readMockVisitorId(request: Request): string | null {
  const value = request.headers.get(VISITOR_ID_HEADER)
  return value !== null && UUID_PATTERN.test(value) ? value.toLowerCase() : null
}

/** 쿠키 → 요청 헤더 → 새 번호. 응답에 `visitorIdHeader(번호)`를 싣는다. */
export function resolveMockVisitorId(request: Request): string {
  mockCookie ??= readMockVisitorId(request) ?? crypto.randomUUID()
  return mockCookie
}

/** 쿠키가 있는데 헤더에 다른 번호가 오면 그 헤더 번호 — core-api가 그 번호의 요청을 넘겨받는다. */
export function previousMockVisitorId(request: Request): string | null {
  const header = readMockVisitorId(request)
  return mockCookie !== null && header !== null && header !== mockCookie
    ? header
    : null
}

/** 목 브라우저의 쿠키 번호 — 아직 없으면 null. */
export function mockVisitorCookie(): string | null {
  return mockCookie
}

export function visitorIdHeader(visitorId: string): Record<string, string> {
  return { [VISITOR_ID_HEADER]: visitorId }
}
