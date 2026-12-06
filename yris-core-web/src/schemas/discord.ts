import { z } from 'zod'

/**
 * 디스코드 초대 링크 공개 조회 응답 (SPEC-FDH-404 §3 · 짝: `api/discord.ts`).
 *
 * 어드민이 저장한 초대 링크이고, 비었으면 `null`이다 — 그때 네비 「디스코드」 칸은 그리지 않는다.
 */
export const discordSchema = z.object({
  inviteUrl: z.url().nullable(),
})

export type Discord = z.infer<typeof discordSchema>
