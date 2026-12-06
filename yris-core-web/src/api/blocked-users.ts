import { queryOptions } from '@tanstack/react-query'
import { shouldRetryCowatchQuery } from '@/api/cowatch-rooms'
import { apiRequest } from '@/lib/api-client'
import { blockedUsersSchema, type BlockedUsers } from '@/schemas/blocked-users'

/**
 * 차단 목록 조회 · 해제 · 차단 (SPEC-FDH-243-block-list §3.3) — 짝: `schemas/blocked-users.ts`,
 * 목: `mocks/blocked-users.ts`.
 *
 * 방 목록과 같은 호출 방식이다 — cowatch 주소로 쿠키 없이 액세스 토큰을 싣는다.
 */

export async function fetchBlockedUsers(
  signal?: AbortSignal,
): Promise<BlockedUsers> {
  return blockedUsersSchema.parse(
    await apiRequest('/v1/blocked-users/profiles', {
      auth: true,
      target: 'cowatch',
      signal,
    }),
  )
}

/** 차단 해제 — 멱등. 차단한 적 없는 대상도 200이다. */
export async function unblockUser(userId: string): Promise<void> {
  await apiRequest(`/v1/blocked-users/${encodeURIComponent(userId)}`, {
    method: 'DELETE',
    auth: true,
    target: 'cowatch',
  })
}

/** 차단 — 멱등. 목록이 가득 차면 409 `chat-block-list-full`이다. */
export async function blockUser(userId: string): Promise<void> {
  await apiRequest(`/v1/blocked-users/${encodeURIComponent(userId)}`, {
    method: 'PUT',
    auth: true,
    target: 'cowatch',
  })
}

/**
 * 프로필 화면의 차단 목록 — 화면에 들어올 때마다 새로 받고, 머무는 동안에는 다시 받지 않는다.
 *
 * - `gcTime: 0` — 화면을 떠날 때 받아 둔 목록을 버린다. 돌아왔을 때 옛 목록이 먼저 보이지 않는다.
 * - 포커스 · 재연결 재조회를 끈다 — 다시 받으면 「해제됨」 행이 목록에서 빠져 다시 차단할 자리가
 *   사라진다.
 */
export const blockedUsersQueryOptions = queryOptions({
  queryKey: ['cowatch', 'blocked-users'] as const,
  queryFn: ({ signal }) => fetchBlockedUsers(signal),
  gcTime: 0,
  refetchOnWindowFocus: false,
  refetchOnReconnect: false,
  retry: shouldRetryCowatchQuery,
})
