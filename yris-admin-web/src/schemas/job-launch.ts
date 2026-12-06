import { z } from 'zod'
import { episodeRangeSchema } from './anime'

/**
 * 일반 발주 본문 — 생성 화면·반영 실행·재시도가 쓴다.
 *
 * 전부 생략하면 서버가 (요청 구간, 진행 상태)로 온보딩·증분을 판별하고, 회차 범위를 생략하면
 * 파이프라인이 시작점을 자동 산출하며, 명령 범위를 생략하면 미소화 명령 전부를 소화한다.
 * `jobType`은 반영 실행만 싣는다 — 증분을 명시하면 서버가 1화~진행 총합으로 고정해 새 회차를
 * 만들지 않는다.
 */
export const generalLaunchSchema = z.object({
  jobType: z.literal('incremental').optional(),
  episodeRange: episodeRangeSchema.optional(),
  commandScope: z.array(z.string()).optional(),
})

/** 「사실만 반영」 본문 — 유형 하나뿐이다. 범위·명령 범위가 붙으면 서버가 400으로 거절한다. */
export const factApplyLaunchSchema = z
  .object({ jobType: z.literal('fact_apply') })
  .strict()

/** 발주 요청 본문 — 이 파일이 유일한 정의다. */
export const jobLaunchRequestSchema = z.union([
  factApplyLaunchSchema,
  generalLaunchSchema,
])

export type JobLaunchRequest = z.infer<typeof jobLaunchRequestSchema>
/** 회차 구간 — 요청 본문과 목록 응답이 같은 모양을 쓴다. */
export type EpisodeRange = z.infer<typeof episodeRangeSchema>
