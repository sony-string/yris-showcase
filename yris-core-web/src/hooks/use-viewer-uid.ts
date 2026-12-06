import { useMemo } from 'react'
import { readAccessTokenClaims } from '@/lib/cowatch/jwt'
import { useAuthStore } from '@/stores/auth-store'

/**
 * 로그인한 회원의 uid — AT 본문의 `sub`다(서명은 보지 않는다, 신뢰 판단은 서버 몫). 비로그인이거나 본문을
 * 읽지 못하면 null. 편성표가 내 편성을 가릴 때 쓴다.
 */
export function useViewerUid(): string | null {
  const accessToken = useAuthStore((state) => state.accessToken)
  return useMemo(
    () =>
      accessToken === null
        ? null
        : (readAccessTokenClaims(accessToken)?.sub ?? null),
    [accessToken],
  )
}
