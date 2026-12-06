import { z } from 'zod'
import { episodeRangeSchema } from './anime'

/**
 * 잡 발주 폼이 서는 유일한 조회의 행. 배지·잠금 판정에 더해 회차 프리필·상한·겹침 안내의
 * 재료(진행 회차)까지 이 한 행에 실려 온다 — 작품을 고를 때마다 다른 조회를 부르지 않는다.
 */
export const registeredAnimeSchema = z.object({
  animeId: z.number().int().positive(),
  displayTitle: z.string().min(1),
  isWithdrawn: z.boolean(),
  /**
   * 등록 결손 사유. 계약이 두 값을 나열하지만 닫힌 열거로 받지 않는다 — 서버가 사유를 하나
   * 늘리는 순간 목록 전체가 파싱에서 무너지기 때문이다. 모르는 값은 문면 변환이 폴백으로 받는다.
   */
  incompleteReasons: z.array(z.string()),
  hasActiveJob: z.boolean(),
  /** 1화부터 이 회차까지 만들어져 있다. 성공한 실행이 없으면 null이다. */
  progressedThrough: z.number().int().positive().nullable(),
  /** 발주 이력의 누적 폭. 요청 이력이 없으면 null이다. */
  requestedRange: episodeRangeSchema.nullable(),
})

/** 등록 작품 전량이 봉투 하나에 담겨 온다 — 페이징·검색 파라미터가 없다. */
export const registeredAnimeListSchema = z.object({
  items: z.array(registeredAnimeSchema),
})

export type RegisteredAnime = z.infer<typeof registeredAnimeSchema>
export type RegisteredAnimeList = z.infer<typeof registeredAnimeListSchema>
