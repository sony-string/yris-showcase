import { queryOptions } from '@tanstack/react-query'
import { apiRequest } from '@/lib/api-client'
import { STORAGE_KEYS, readStored, writeStored } from '@/lib/storage'
import { userMeSchema, type UserMe } from '@/schemas/users'
import { useAuthStore } from '@/stores/auth-store'

/**
 * 표시용 프로필 (SPEC-FDH-128-fe §3.5·§3.8 · 짝: `schemas/users.ts`).
 *
 * 정본은 서버, 관리는 TanStack Query다(`context/auth.md` FE 공통 규칙 — 서버 상태를 Zustand에
 * 복사하지 않는다). localStorage 캐시는 **새로고침 직후 헤더 깜빡임을 없애기 위한 표시용
 * 사본**이고 `initialData`로만 쓰인다. 캐시와 응답이 같은 스키마를 지나므로 형태가 갈릴 수 없다.
 */

export async function fetchMyProfile(): Promise<UserMe> {
  const profile = userMeSchema.parse(
    await apiRequest('/v1/users/me', { auth: true }),
  )
  // 응답이 도착했을 때 이미 로그아웃했다면 **쓰지 않는다**. 왕복 중에 로그아웃하면 정리가 끝난
  // 뒤에 이 줄이 캐시를 되살려, 공용 PC에 전 사용자의 닉네임·이메일이 남는다(C-4 · 케이스 22).
  if (useAuthStore.getState().accessToken) {
    writeStored(STORAGE_KEYS.profile, JSON.stringify(profile))
  }
  return profile
}

/** 캐시가 깨져 있으면(구버전·수기 편집) 없는 것으로 친다 — 표시용이라 복구를 시도하지 않는다. */
export function readCachedProfile(): UserMe | undefined {
  const raw = readStored(STORAGE_KEYS.profile)
  if (!raw) return undefined
  try {
    const parsed = userMeSchema.safeParse(JSON.parse(raw))
    return parsed.success ? parsed.data : undefined
  } catch {
    return undefined
  }
}

export const myProfileQueryOptions = queryOptions({
  queryKey: ['users', 'me'],
  queryFn: fetchMyProfile,
  initialData: readCachedProfile,
  // 캐시는 **즉시 stale**이다 — 그려 두되 응답이 도착하면 갱신한다(§3.3 헤더 행 · 케이스 44).
  // 이 줄이 없으면 캐시가 `staleTime`(전역 60초) 동안 최신으로 취급돼 재조회가 안 나간다.
  initialDataUpdatedAt: 0,
  // 401은 fetch 래퍼가 refresh 1회로 이미 복구를 시도했다 — Query가 또 재시도하면 그 1회 규칙이
  // 호출 횟수 기준으로 깨진다.
  retry: false,
})
