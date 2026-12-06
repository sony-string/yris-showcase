import { z } from 'zod'

/**
 * 표시용 프로필 3종 계약 (SPEC-FDH-128-fe §3.5 · 짝: `api/users.ts`).
 *
 * **필드가 정확히 3개인 것 자체가 NFR-2 계약**이다(ARCH §8 · ARCH §6 D-3) — 그래서
 * `strictObject`가 장식이 아니라 검증 수단이다. 서버가 프로필 항목을 여기 얹기 시작하면
 * 화면 깊숙한 곳이 아니라 이 parse에서 즉시 터진다.
 *
 * 배포 ① 1차에서는 옛 축(`name`·`profileImageUrl`)도 함께 읽었다(ARCH §11) — api 배포보다 화면이
 * 먼저 나가야 해서다. 그 전환 창이 끝나면(③) 새 축만 남는다. 같은 형태를 `yris.profile`
 * 캐시가 쓰므로 옛 형태 캐시는 여기서 걸러진다(§3.8 · 케이스 43·44).
 *
 * 프로필 확장 항목(생년월일·성별·국가)은 전용 API에만 존재한다 → `schemas/user-profile.ts`.
 */
export const userMeSchema = z.strictObject({
  nickname: z.string(),
  // 저장값 그대로다 — `#`는 화면이 붙인다(ARCH §5).
  nicknameCode: z.string(),
  email: z.email(),
})

export type UserMe = z.infer<typeof userMeSchema>
