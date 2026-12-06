import { useState } from 'react'
import { useQuery, type QueryClient } from '@tanstack/react-query'
import { visitorNicknameQueryOptions } from '@/api/tier-list'
import { myProfileQueryOptions } from '@/api/users'
import type { Language } from '@/lib/i18n'
import { readStored, STORAGE_KEYS, writeStored } from '@/lib/storage'
import { readVisitorId } from '@/lib/visitor-id'
import { useAuthStore } from '@/stores/auth-store'

/**
 * 티어표 화면의 「나」 — 방문자 번호와 비회원 기본 이름(SPEC-FDH-392-board-web §5 「방문자 번호」).
 *
 * 방문자 번호의 정본은 core-api 쿠키이고 화면은 그 사본(`lib/visitor-id.ts`)을 cowatch 요청·실시간 연결에 싣는다.
 * 사본이나 저장한 이름이 없으면 core-api 기본 이름 조회 한 번으로 둘 다 얻는다 — 응답 헤더의 번호는 공용 요청
 * 함수가 적는다. 비회원 이름은 이 브라우저에만 둔다(로그아웃 일괄 삭제에 든다).
 */

/** 비회원 이름 길이 상한(ARCH §5 「쓰기 검증」). */
export const GUEST_NAME_MAX_LENGTH = 20

/** 비회원 비밀번호 길이 4~32자 — 서버처럼 코드 포인트로, 앞뒤 공백도 센다(ARCH §5 「쓰기 검증」). */
export function isGuestPasswordLength(password: string): boolean {
  const length = [...password].length
  return length >= 4 && length <= 32
}

export function readGuestName(): string | null {
  const value = readStored(STORAGE_KEYS.tierGuestName)?.trim() ?? ''
  return value === '' ? null : value
}

export function rememberGuestName(name: string): void {
  writeStored(STORAGE_KEYS.tierGuestName, name)
}

/** 라우트 로더가 부른다 — 실패해도 던지지 않는다(이름 칸이 빈 채로 연다). */
export async function ensureTierIdentity(
  queryClient: QueryClient,
  lang: Language,
): Promise<void> {
  if (readVisitorId() !== null && readGuestName() !== null) return
  try {
    const nickname = await queryClient.fetchQuery(
      visitorNicknameQueryOptions(lang),
    )
    if (readGuestName() === null) rememberGuestName(nickname)
  } catch {
    // 기본 이름 없이 연다 — 방문자 번호는 다음 core-api 응답이 적는다.
  }
}

/** 로그인했는가(세션 확정 뒤). */
export function useIsSignedIn(): boolean {
  return useAuthStore(
    (state) => state.isSessionResolved && state.accessToken !== null,
  )
}

/**
 * 실시간 이벤트 `by`와 댓글 쓰기 칸에 쓰는 이름 — 로그인했으면 닉네임, 아니면 저장한 비회원 이름이다. 세션이
 * 확정되기 전에는 `isResolved`가 거짓이다(실시간 연결은 그때까지 기다린다).
 */
export function useTierDisplayName(): {
  displayName: string | null
  nickname: string | null
  isResolved: boolean
} {
  const isResolved = useAuthStore((state) => state.isSessionResolved)
  const isSignedIn = useIsSignedIn()
  const { data: profile, isPending } = useQuery({
    ...myProfileQueryOptions,
    enabled: isSignedIn,
  })
  const [guestName] = useState(readGuestName)
  const nickname = isSignedIn ? (profile?.nickname ?? null) : null
  // 로그인했으면 닉네임을 받을 때까지(실패하면 비회원 이름으로) 기다린다 — 연결이 이름을 바꿔 두 번 열리지 않게.
  return {
    displayName: nickname ?? guestName,
    nickname,
    isResolved: isResolved && !(isSignedIn && isPending),
  }
}
