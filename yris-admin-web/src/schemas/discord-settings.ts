import { z } from 'zod'

/**
 * 디스코드 초대 링크 설정 계약 (짝: `api/discord-settings.ts` · SPEC-FDH-404 §3 admin-api).
 *
 * 조회·변경 응답과 변경 본문이 이 모양이다. `null`은 링크 없음 — 사이트 네비 「디스코드」 칸이 사라진다.
 */
export const discordInviteSchema = z.object({
  inviteUrl: z.string().nullable(),
})

export type DiscordInvite = z.infer<typeof discordInviteSchema>

/**
 * 디스코드 초대 주소 모양(§3) — `https://discord.gg/<코드>` 또는 `https://(www.)discord.com/invite/<코드>`,
 * 코드는 `[A-Za-z0-9-]{2,32}`, 쿼리·조각 없음. 이 모양이면 200자 한도는 저절로 지켜진다. admin-api 검사와
 * 같은 규칙이라 MSW 목도 이것으로 400을 낸다.
 */
const DISCORD_INVITE_PATTERN =
  /^https:\/\/(?:discord\.gg\/|(?:www\.)?discord\.com\/invite\/)[A-Za-z0-9-]{2,32}$/

export function isDiscordInviteUrl(value: string): boolean {
  return DISCORD_INVITE_PATTERN.test(value)
}
