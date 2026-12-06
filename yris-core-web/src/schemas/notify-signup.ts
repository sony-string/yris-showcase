import { z } from 'zod'

/**
 * 알림 신청 요청 계약 (SPEC-FDH-26-cowatch-teaser §3 · 짝: `api/notify-signup.ts`).
 *
 * 요청 스키마뿐이다 — 202가 **무본문**이라 응답 스키마가 존재하지 않는다(본문이 생기는 순간
 * 이메일 존재 여부가 실릴 자리가 생긴다 — enumeration 차단 계약).
 *
 * `purpose` 필드가 없다 — 서버가 `'cowatch'`로 고정 주입한다(클라 미전송 계약).
 *
 * trim을 검증 앞에 두는 것은 BE 웹 경계와 같은 판단이다: 앞뒤 공백은 입력 실수이지 형식 위반이
 * 아니다. NFC·lowercase 정규화는 하지 않는다 — dedup 정규화는 서버 소유이고, FE가 미리 접으면
 * 서버 정규화가 실제로 도는지 확인할 길이 사라진다.
 */
export const notifySignupRequestSchema = z.object({
  // 254 = RFC 5321 주소 상한 — BE `@Size(max = 254)`와 같은 값이다.
  email: z.string().trim().pipe(z.email().max(254)),
})

export type NotifySignupRequest = z.infer<typeof notifySignupRequestSchema>
