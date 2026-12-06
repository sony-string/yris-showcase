import { refreshSession, renewGuestSession } from '@/lib/api-client'
import { AccountUnavailableError } from '@/lib/cowatch/account'
import { readAccessTokenClaims } from '@/lib/cowatch/jwt'
import { useAuthStore } from '@/stores/auth-store'
import { useGuestSessionStore } from '@/stores/guest-session-store'

/** 만료가 이만큼 안으로 남은 토큰은 새로 받는다(SPEC-FDH-344-chat-web §3.1). */
const EXPIRY_MARGIN_MS = 30_000

/** 토큰이 곧 만료되는가 — 본문을 읽지 못하면 만료로 본다. */
function isExpiring(token: string): boolean {
  const claims = readAccessTokenClaims(token)
  return claims === null || claims.exp * 1000 - Date.now() < EXPIRY_MARGIN_MS
}

/**
 * 확장 `lib/auth/get-access-token.ts`와 같은 이름·모양 — 웹은 세션 저장소의 토큰을 주고, 없거나 곧
 * 만료되거나 `rejected`(401을 받은 토큰)와 같으면 웹 공용 재발급(`refreshSession`)을 거친다.
 *
 * - 재발급 뒤 토큰이 없으면 로그인이 아니다 — `AccountUnavailableError`(재동의가 필요하면
 *   `reconsent-required`, 그 밖은 `signed-out`).
 * - 재발급이 응답을 받지 못해 옛 토큰이 남으면 일시 실패 `unreachable`이다 — 연결은 잠시 뒤 다시 시도한다.
 *
 * 웹: 회원 토큰이 없고 비회원 토큰이 있으면 비회원 토큰을 준다 — 같은 조건이면 비회원 쿠키로 다시 받는다
 * (`renewGuestSession`). 쿠키가 없어져 다시 받지 못하면 `signed-out`이다.
 */
export async function getAccessToken(options?: {
  rejected?: string
}): Promise<string> {
  const token = useAuthStore.getState().accessToken
  if (token === null && useGuestSessionStore.getState().accessToken !== null) {
    return getGuestAccessToken(options?.rejected)
  }
  if (token && token !== options?.rejected && !isExpiring(token)) return token
  const outcome = await refreshSession()
  const renewed = useAuthStore.getState().accessToken
  if (outcome.status === 'renewed' && renewed) return renewed
  if (renewed === null) {
    throw new AccountUnavailableError(
      outcome.status === 'reconsent' ? 'reconsent-required' : 'signed-out',
    )
  }
  throw new AccountUnavailableError('unreachable')
}

/** 웹: 비회원 토큰 — 곧 만료되거나 거절된 토큰이면 비회원 쿠키로 다시 받는다. */
async function getGuestAccessToken(rejected?: string): Promise<string> {
  const token = useGuestSessionStore.getState().accessToken
  if (token && token !== rejected && !isExpiring(token)) return token
  const outcome = await renewGuestSession()
  const renewed = useGuestSessionStore.getState().accessToken
  if (outcome === 'issued' && renewed) return renewed
  if (renewed === null) throw new AccountUnavailableError('signed-out')
  throw new AccountUnavailableError('unreachable')
}
