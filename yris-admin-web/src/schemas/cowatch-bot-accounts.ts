import { z } from 'zod'
import { cowatchBotServerSchema } from './cowatch-bots'

/**
 * 봇 시스템 계정 계약 (짝: `api/cowatch-bot-accounts.ts` · ARCH-FDH-336 §5 ① 어드민 API).
 *
 * 칸 이름·null 여부·항목 순서의 정본은 SPEC-FDH-336-admin-be §3.1이다 — 화면이 이름을 새로 짓지 않는다
 * (SPEC-FDH-336-admin-fe §3.2).
 *
 * - 모든 객체는 `z.strictObject`다. 모르는 키·빠진 키·모르는 `status`는 응답 전체 실패라 영역 오류로 간다.
 *   행을 걸러 내지 않는다(SPEC-FDH-307-admin-fe §3.2 선례).
 * - 지운 계정은 목록에 오지 않는다(ARCH-FDH-336 §4) — 그래서 `nickname`·`nicknameCode`는 null이 없다.
 * - 시각 칸은 `z.string()`이고 화면에서만 바꾼다.
 */

/** 그 계정을 쓰는 봇 — 감독이 아는 봇 중 이 계정을 쓰는 첫 봇이다. `OFF` 봇도 붙는다(LD-5). */
export const cowatchBotAccountBotSchema = z.strictObject({
  botId: z.string(),
  status: z.enum(['OFF', 'OPENING', 'RUNNING']),
  /** 작품 이름을 못 읽었거나 지운 작품이면 null — 화면은 「—」. */
  titleKo: z.string().nullable(),
})

/** 시스템 계정 한 줄. 봇 서버 연결 실패면 `bot`이 null이고 `botServer.reachable`이 false다. */
export const cowatchBotAccountSchema = z.strictObject({
  uid: z.string(),
  nickname: z.string(),
  nicknameCode: z.string(),
  createdAt: z.string(),
  bot: cowatchBotAccountBotSchema.nullable(),
})

/** 지우지 않은 시스템 계정 전부, 만든 시각 최신순(admin-be §3.1). 화면은 받은 순서 그대로 그린다. */
export const cowatchBotAccountListSchema = z.strictObject({
  botServer: cowatchBotServerSchema,
  items: z.array(cowatchBotAccountSchema),
})

export type CowatchBotAccountBot = z.infer<typeof cowatchBotAccountBotSchema>
export type CowatchBotAccountItem = z.infer<typeof cowatchBotAccountSchema>
export type CowatchBotAccountList = z.infer<typeof cowatchBotAccountListSchema>
