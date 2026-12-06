import { useMutation } from '@tanstack/react-query'
import { apiRequest } from '@/lib/api-client'
import { notifySignupRequestSchema } from '@/schemas/notify-signup'

/**
 * 알림 신청 계약의 소비부 (SPEC-FDH-26-cowatch-teaser §3 · 짝: `schemas/notify-signup.ts`).
 *
 * **토큰 없이 래퍼를 쓴다.** 비로그인 신청이 계약(US-4.2·4.3)이라 토큰 주입 자체가 오배선이다 —
 * `auth`를 켜지 않아 `Authorization`도 401 복구도 붙지 않는다. 래퍼를 거치는 이유는 방문자 번호
 * 쿠키를 싣고 받기 위해서다.
 */

export async function postNotifySignup(email: string): Promise<void> {
  // 이중 검증이 아니라 최후 방어다 — UX 게이트(제출 전 안내)는 폼의 safeParse가 지고, 여기의
  // parse는 폼을 우회한 호출 경로가 무검증 요청을 내보내는 것을 막는다. 스키마가 한 벌이라 드리프트는 없다.
  const body = notifySignupRequestSchema.parse({ email })

  // 202 무본문은 래퍼가 `undefined`로 돌려주고, 429·5xx는 `ApiError`로 던진다. parse할 응답이 없고,
  // 무효화할 쿼리도 없다(이 도메인의 조회 경로가 아예 없다).
  await apiRequest('/v1/notify-signups', { method: 'POST', body })
}

/**
 * 제출 mutation. 낙관적 업데이트가 없다 — 갱신할 캐시가 없고, CTA는 응답을 기다려도 UX 손해가
 * 없다(ARCH §5 소비 관점). 자동 재시도도 없다 — 멱등이라 위험은 없지만 재제출은 사용자 몫이다(SPEC §8).
 */
export function useNotifySignupMutation() {
  return useMutation({ mutationFn: postNotifySignup })
}
