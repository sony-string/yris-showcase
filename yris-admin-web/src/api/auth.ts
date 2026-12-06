import { queryOptions } from '@tanstack/react-query'
import { apiRequest, apiSend } from '@/lib/fetch-client'
import { adminSessionSchema } from '@/schemas/auth'
import type { AdminSession, LoginRequest } from '@/schemas/auth'

/**
 * 어드민 인증 API (SPEC-FDH-133-auth-fe §3.2 · 경로·응답 정본은 ARCH-FDH-133 §5).
 *
 * 세션 상태의 원천은 아래 쿼리 하나다 — Zustand 스토어를 만들지 않는다(`conventions.md` §6
 * 이중 원천 금지). 어드민은 식별자가 httpOnly 쿠키라 FE가 쥘 것이 아예 없다.
 */

export function fetchAdminSession(signal?: AbortSignal): Promise<AdminSession> {
  return apiRequest('/auth/session', { schema: adminSessionSchema, signal })
}

export const adminSessionQueryOptions = queryOptions({
  queryKey: ['admin-session'],
  queryFn: ({ signal }) => fetchAdminSession(signal),
  // `staleTime`은 전역 기본값(60초)을 그대로 쓰고 `retry`만 내린다(SPEC §3.2). 세션 조회의
  // 401은 재시도로 회복되는 실패가 아니라 가드의 리다이렉트를 그만큼 늦출 뿐이다.
  retry: false,
})

export function login(input: LoginRequest): Promise<AdminSession> {
  return apiRequest('/auth/login', {
    method: 'POST',
    body: input,
    schema: adminSessionSchema,
  })
}

/** 세션 없는 요청에도 200이 계약이라 재시도가 안전하다(ARCH §5 멱등). */
export function logout(): Promise<void> {
  return apiSend('/auth/logout', { method: 'POST' })
}
