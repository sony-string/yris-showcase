import type { AdminSession } from '@/schemas/auth'

/**
 * 목이 들고 있는 어드민 세션.
 *
 * 인증 핸들러와 **다른 도메인 핸들러가 함께 읽는 값**이라 자기 파일에 둔다: 문의 전환은 담당자로
 * 지금 로그인한 계정을 찍어야 하는데, 그 값을 인증 핸들러 파일에서 가져오면 목 묶음과 도메인
 * 핸들러가 서로를 import 하는 고리가 생긴다.
 */

/** 세션 수명 — 발급 시 고정이고 이후 바뀌지 않는다(슬라이딩이 아니다). */
export const SESSION_LIFETIME_MS = 24 * 60 * 60 * 1000

let mockSession: AdminSession | null = null

export function createMockSession(
  accountId: string,
  lifetimeMs: number = SESSION_LIFETIME_MS,
): AdminSession {
  return {
    accountId,
    expiresAt: new Date(Date.now() + lifetimeMs).toISOString(),
  }
}

export function setMockSession(session: AdminSession | null): void {
  mockSession = session
}

export function getMockSession(): AdminSession | null {
  return mockSession
}

/** 지금 로그인한 계정 — 담당자를 찍는 목이 읽는다. 서버가 세션 계정을 찍으므로 같은 값이어야 한다. */
export function currentMockAccountId(): string | null {
  return mockSession?.accountId ?? null
}
