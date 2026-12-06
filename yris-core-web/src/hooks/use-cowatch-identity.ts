import { cowatchIdentityOf, type CowatchIdentity } from '@/lib/cowatch-identity'
import { useAuthStore } from '@/stores/auth-store'
import { useGuestSessionStore } from '@/stores/guest-session-store'

/**
 * 같이보기 신원(`lib/cowatch-identity.ts`)을 구독한다. 부팅 세션 확정 전은 `checking`이다 — 확정 전의 「신원
 * 없음」은 로그인한 회원에게도 비회원 화면을 띄운다.
 */
export function useCowatchIdentity(): CowatchIdentity | 'checking' {
  const isResolved = useAuthStore((state) => state.isSessionResolved)
  const memberToken = useAuthStore((state) => state.accessToken)
  const guestToken = useGuestSessionStore((state) => state.accessToken)
  return isResolved ? cowatchIdentityOf(memberToken, guestToken) : 'checking'
}
