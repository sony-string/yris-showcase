import { accessTokenClaimsSchema, type AccessTokenClaims } from '@/schemas/auth'

/**
 * JWT 본문만 읽는다 — **서명을 검증하지 않는다**(SPEC §3.1). 만료 시각 계산과 `uid`(`sub`)를
 * 얻는 데만 쓰고, 신뢰 판단은 서버가 한다. 읽지 못하면 `null`(응답 모양 다름과 같이 다룸, §8).
 */
export function readAccessTokenClaims(token: string): AccessTokenClaims | null {
  const payload = token.split('.')[1]
  if (!payload) return null
  try {
    const base64 = payload.replace(/-/g, '+').replace(/_/g, '/')
    const padded = base64.padEnd(Math.ceil(base64.length / 4) * 4, '=')
    const bytes = Uint8Array.from(atob(padded), (char) => char.charCodeAt(0))
    const json: unknown = JSON.parse(new TextDecoder().decode(bytes))
    const parsed = accessTokenClaimsSchema.safeParse(json)
    return parsed.success ? parsed.data : null
  } catch {
    return null
  }
}
