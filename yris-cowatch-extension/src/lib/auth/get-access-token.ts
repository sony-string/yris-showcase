import { browser } from 'wxt/browser'
import { AccountUnavailableError } from '@/lib/account'
import {
  getTokenResponseSchema,
  type GetTokenRequest,
} from '@/schemas/messages'

/**
 * 패널 쪽 토큰 받기(SPEC-FDH-234-ext-shell §3.3). 재발급은 백그라운드 한 곳이 하고(LD-1),
 * 여기는 `auth/get-token`을 보내 결과만 받는다.
 *
 * - `{rejected}`: 401을 받은 AT. 저장된 AT가 그 값일 때만 새로 받는다(ARCH §5.5). 강제 재발급
 *   함수는 따로 두지 않는다 — `apiFetch`의 401과 실시간 연결의 `unauthenticated`가 모두 이 길이다.
 * - 로그인이 아니면 `AccountUnavailableError`를 던진다.
 */
export async function getAccessToken(options?: {
  rejected?: string
}): Promise<string> {
  const request: GetTokenRequest = {
    type: 'auth/get-token',
    ...(options?.rejected ? { rejected: options.rejected } : {}),
  }
  const response: unknown = await browser.runtime.sendMessage(request)
  const parsed = getTokenResponseSchema.parse(response)
  if ('accessToken' in parsed) return parsed.accessToken
  throw new AccountUnavailableError(parsed.state)
}

/** P26 「다시 시도」 — 재발급을 한 번 다시 부른다. 결과는 계정 상태 신호로 알린다. */
export async function retryAuth(): Promise<void> {
  try {
    await getAccessToken()
  } catch (error) {
    if (!(error instanceof AccountUnavailableError)) throw error
  }
}
