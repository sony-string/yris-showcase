import { z } from 'zod'

/**
 * 공개 회차 탭의 주소 — 종류·검색어·쪽. 칸마다 `catch`를 두어 손으로 고친 값은 기본값으로 접힌다.
 *
 * 열린 수정 칸·모드·입력은 싣지 않는다 — 새로고침하면 목록으로 돌아간다.
 */
export const revealSearchSchema = z.object({
  kind: z.enum(['person', 'ability-battle']).catch('person'),
  q: z.string().catch(''),
  page: z.coerce.number().int().positive().catch(1),
})

export type RevealSearch = z.infer<typeof revealSearchSchema>
