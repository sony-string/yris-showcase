import { queryOptions } from '@tanstack/react-query'
import { apiRequest } from '@/lib/fetch-client'
import { slackNotifySchema } from '@/schemas/slack-notify-settings'

/**
 * Slack 알림 설정 API (짝: `schemas/slack-notify-settings.ts` · SPEC-FDH-300 §3).
 *
 * 스위치마다 경로가 따로다 — 같이보기 알림 셋은 cowatch-api, 회원가입 알림은 core-api가 읽는 값이다. 두 서버 모두
 * 읽은 뒤 1분이 지나야 다시 읽으므로 여기서 바꾼 값이 알림에 닿기까지 최대 1분이다.
 */

export const CHAT_SLACK_NOTIFY_PATH = '/v1/cowatch-settings/chat-slack-notify'
export const ROOM_SLACK_NOTIFY_PATH = '/v1/cowatch-settings/room-slack-notify'
export const JOIN_SLACK_NOTIFY_PATH = '/v1/cowatch-settings/join-slack-notify'
export const SIGNUP_SLACK_NOTIFY_PATH = '/v1/core-settings/signup-slack-notify'
/** 편성 → 디스코드 이벤트 스위치(SPEC-FDH-404 §3) — Slack 스위치와 같은 `{enabled}` 모양이라 함께 둔다. */
export const DISCORD_EVENTS_PATH = '/v1/cowatch-settings/discord-events'

export type SlackNotifyPath =
  | typeof CHAT_SLACK_NOTIFY_PATH
  | typeof ROOM_SLACK_NOTIFY_PATH
  | typeof JOIN_SLACK_NOTIFY_PATH
  | typeof SIGNUP_SLACK_NOTIFY_PATH
  | typeof DISCORD_EVENTS_PATH

export function slackNotifyQueryOptions(path: SlackNotifyPath) {
  return queryOptions({
    queryKey: ['slack-notify-settings', path],
    queryFn: ({ signal }) =>
      apiRequest(path, { schema: slackNotifySchema, signal }),
  })
}

/** 켜고 끈다 — 응답은 서버가 저장한 값이다. */
export function saveSlackNotify(path: SlackNotifyPath, enabled: boolean) {
  return apiRequest(path, {
    method: 'PUT',
    body: { enabled },
    schema: slackNotifySchema,
  })
}
