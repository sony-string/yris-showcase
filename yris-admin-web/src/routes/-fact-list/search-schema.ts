import { z } from 'zod'

/** 위험 필터 — 서버가 받는 값 그대로다. */
export const FACT_RISK_FILTERS = [
  'flagged',
  'forward_bleed',
  'hallucination',
  'scoring_incomplete',
  'not_scored',
  'unknown',
] as const

/** 대상은 한 번에 최대 50개 — 서버 상한과 같다. */
const MAX_SUBJECTS = 50

/**
 * 사실 목록의 필터 — 라우트 검색 파라미터. 전부 생략 가능하고, 형식이 틀린 칸은 그 칸만 버린다.
 *
 * 대상은 링크가 배열로 싣지만 손으로 친 `?subject=eren`(글)·`?subject=123`(숫자)도 배열로 받는다.
 */
export const factSearchSchema = z.object({
  episode: z.coerce.number().int().positive().optional().catch(undefined),
  block: z.string().trim().min(1).optional().catch(undefined),
  subject: z
    .preprocess(
      (value) =>
        value === undefined ? value : Array.isArray(value) ? value : [value],
      z.array(z.coerce.string().trim().min(1)).min(1).max(MAX_SUBJECTS),
    )
    .optional()
    .catch(undefined),
  risk: z.enum(FACT_RISK_FILTERS).optional().catch(undefined),
})

export type FactSearch = z.infer<typeof factSearchSchema>

/** 필터가 하나라도 걸려 있는가 — 빈 상태 문구가 갈린다. */
export function hasFactFilter(search: FactSearch) {
  return Object.values(search).some((value) => value !== undefined)
}
