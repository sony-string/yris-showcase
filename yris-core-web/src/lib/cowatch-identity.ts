import { ensureGuestSession } from '@/lib/api-client'
import { useAuthStore } from '@/stores/auth-store'
import { useGuestSessionStore } from '@/stores/guest-session-store'

/**
 * 같이보기에 들어갈 신원 — 회원 토큰이 있으면 회원, 없고 비회원 토큰이 있으면 비회원, 둘 다 없으면 없음.
 *
 * 회원 여부를 보는 화면(헤더·가이드·프로필 등)은 이 값이 아니라 회원 저장소만 본다 — 비회원은 같이보기 방에
 * 들어가고 채팅·신고만 하는 신원이라 회원으로 보이면 안 된다.
 */
export type CowatchIdentity = 'member' | 'guest' | null

export function cowatchIdentityOf(
  memberToken: string | null,
  guestToken: string | null,
): CowatchIdentity {
  if (memberToken !== null) return 'member'
  return guestToken !== null ? 'guest' : null
}

/** 지금 신원 — 세션 확정 뒤에 부른다. */
export function readCowatchIdentity(): CowatchIdentity {
  return cowatchIdentityOf(
    useAuthStore.getState().accessToken,
    useGuestSessionStore.getState().accessToken,
  )
}

/**
 * 신원을 세운다 — 회원이면 그대로, 아니면 비회원 쿠키로 비회원 토큰을 받아 본다(확인 화면 없이). 쿠키가 없으면
 * `age-required`, 받지 못하면 `failed`다. 곧 만료될 비회원 토큰을 다시 받지 못해도(429·5xx·네트워크) 들고 있는
 * 토큰이 남아 있으면 비회원이다 — 요청은 그 토큰으로 나가고 401이면 공용 래퍼가 한 번 더 받는다. 부팅 세션
 * 확정 뒤에 부른다.
 */
export async function ensureCowatchIdentity(): Promise<
  'member' | 'guest' | 'age-required' | 'failed'
> {
  if (useAuthStore.getState().accessToken !== null) return 'member'
  const outcome = await ensureGuestSession()
  // 받는 사이 회원이 됐으면 회원이 먼저다.
  if (useAuthStore.getState().accessToken !== null) return 'member'
  const hasGuestToken = useGuestSessionStore.getState().accessToken !== null
  if (outcome === 'issued' || (outcome === 'failed' && hasGuestToken)) {
    return 'guest'
  }
  return outcome
}
