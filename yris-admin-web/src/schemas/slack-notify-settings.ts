import { z } from 'zod'

/**
 * Slack 알림 설정 계약 (짝: `api/slack-notify-settings.ts` · SPEC-FDH-300 §3 admin-api).
 *
 * 채팅 알림·회원가입 알림 스위치 모두 조회·변경 응답과 변경 본문이 이 모양이다.
 */
export const slackNotifySchema = z.object({
  enabled: z.boolean(),
})
