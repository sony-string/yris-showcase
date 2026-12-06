import { queryOptions } from '@tanstack/react-query'
import { apiRequest } from '@/lib/fetch-client'
import { discordInviteSchema } from '@/schemas/discord-settings'

/**
 * 디스코드 초대 링크 설정 API (짝: `schemas/discord-settings.ts` · SPEC-FDH-404 §3).
 *
 * 이벤트 스위치는 Slack 스위치와 같은 모양이라 `api/slack-notify-settings.ts`의 `DISCORD_EVENTS_PATH`로 간다.
 */

const DISCORD_INVITE_PATH = '/v1/cowatch-settings/discord-invite'

export function discordInviteQueryOptions() {
  return queryOptions({
    queryKey: ['discord-settings', 'invite'],
    queryFn: ({ signal }) =>
      apiRequest(DISCORD_INVITE_PATH, { schema: discordInviteSchema, signal }),
  })
}

/** 링크를 바꾼다 — `null`은 비우기. 응답은 서버가 적은 값이다(앞뒤 공백을 지운 값). */
export function saveDiscordInvite(inviteUrl: string | null) {
  return apiRequest(DISCORD_INVITE_PATH, {
    method: 'PUT',
    body: { inviteUrl },
    schema: discordInviteSchema,
  })
}
