import { z } from 'zod'

/**
 * 글로서리 탭 조회 2종의 스키마 (계약 정본은 SPEC-FDH-140-api §3).
 *
 * **유래·매칭 단계는 `z.string()`으로 받는다** — 어휘의 소유자가 파이프라인이라 값이 하나
 * 늘어날 수 있다. `z.enum`으로 받으면 그 순간 목록 전체가 파싱에서 죽는다. 화면은 아는 값만
 * 한국어로 바꾸고 나머지는 원값을 그대로 그린다.
 */

/** 등재 한 줄 — 계약 뷰 컬럼 16종에 서버가 명령 축 2값을 더한 형태다. */
export const glossaryEntrySchema = z.object({
  /** 교정·회수·철회가 대상을 지목하는 키. 콜론을 품어 경로에 실을 때 인코딩이 필요하다. */
  entityId: z.string(),
  animeId: z.number().int().positive(),
  surfaceEn: z.string(),
  /** `null`이면 **표기 미확보**다. 영어 표면이나 음차로 대신 채우지 않는다. */
  displayKo: z.string().nullable(),
  isPerson: z.boolean(),
  provenance: z.string(),
  matchStage: z.string(),
  exposureCount: z.number().int().nonnegative(),
  /** 처음 등장한 **통산** 회차. 회차 기록에서 참조된 적이 없으면 `null`이다. */
  firstAppearanceOrdinal: z.number().int().positive().nullable(),
  /** 정본 모순이 관측됐을 때의 수렴본. 값이 있으면 그 자체가 검수 필요의 한 사유다. */
  canonConflict: z.string().nullable(),
  needsReview: z.boolean(),
  isWithdrawn: z.boolean(),
  withdrawnAt: z.string().nullable(),
  withdrawnBy: z.string().nullable(),
  withdrawReason: z.string().nullable(),
  /** 밀려난 옛 표기 — 시간순이라 **마지막 원소가 직전까지 쓰이던 표기**다. */
  supersededDisplayKo: z.array(z.string()),
  correctionPending: z.boolean(),
  /** 적재해 둔 교정값. 대기가 없으면 `null`이다. */
  pendingDisplayKo: z.string().nullable(),
})

/** 등재 목록 — **전량**이다. 쪽 나누기도 좁히기도 화면이 한다(ARCH §6 LD-2). */
export const glossaryListSchema = z.object({
  items: z.array(glossaryEntrySchema),
})

/** 수기 사전 한 줄. 철회분도 실리므로 행 수가 곧 유효 등재 수는 아니다. */
export const manualTermSchema = z.object({
  animeId: z.number().int().positive(),
  /** 철회·재등재가 되돌려 보내는 값 — 사람이 다시 입력하면 계약이 못 찾는 값이 갈 수 있다. */
  surfaceEn: z.string(),
  /** 정규화 표면. 같은 키면 같은 행이라 새 행이 생기지 않는다. */
  surfaceKey: z.string(),
  displayKo: z.string(),
  actorName: z.string().nullable(),
  createdAt: z.string(),
  updatedAt: z.string(),
  isWithdrawn: z.boolean(),
  withdrawnAt: z.string().nullable(),
  withdrawnBy: z.string().nullable(),
  withdrawReason: z.string().nullable(),
})

/** 수기 사전 목록 — 전량. 최종 시각 내림차순으로 서버가 세운 순서 그대로다. */
export const manualTermListSchema = z.object({
  items: z.array(manualTermSchema),
})

export type GlossaryEntry = z.infer<typeof glossaryEntrySchema>
export type GlossaryList = z.infer<typeof glossaryListSchema>
export type ManualTerm = z.infer<typeof manualTermSchema>
export type ManualTermList = z.infer<typeof manualTermListSchema>
