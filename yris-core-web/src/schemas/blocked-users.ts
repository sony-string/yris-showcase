import { z } from 'zod'

/**
 * 닉네임을 붙인 내 차단 목록 응답 스키마 (SPEC-FDH-243-block-list §3.1) — 짝: `api/blocked-users.ts`.
 *
 * 같이보기 계약이라 `z.object`(비엄격)다 — cowatch가 필드를 더해도 웹이 깨지지 않는다. 원소 모양은
 * 방 목록의 `host`와 같고, 닉네임을 풀지 못한 사용자는 `nickname`·`nicknameCode`가 null로 온다.
 */
export const blockedUsersSchema = z.object({
  items: z.array(
    z.object({
      userId: z.string(),
      nickname: z.string().nullable(),
      /** `#` 없는 숫자 6자리(0 채움) — `#`은 화면이 붙인다. */
      nicknameCode: z.string().nullable(),
    }),
  ),
})

export type BlockedUsers = z.infer<typeof blockedUsersSchema>
export type BlockedUser = BlockedUsers['items'][number]
