import { z } from 'zod'

/** 대시보드 요약 타일 4수치. 모수는 등록 작품 전량이고 철회 작품도 포함된다. */
export const dashboardSummarySchema = z.object({
  /** 등록 작품 수 */
  animeCount: z.number().int().nonnegative(),
  /** 잡이 큐 대기 중이거나 실행 중인 작품 수 */
  runningAnimeCount: z.number().int().nonnegative(),
  /** 최근 실행이 실패로 끝난 작품 수 */
  failedAnimeCount: z.number().int().nonnegative(),
  /** 검수 대기 뷰 수 — 작품 행 값의 전체 합과 같다 */
  pendingReviewViewCount: z.number().int().nonnegative(),
})

export type DashboardSummary = z.infer<typeof dashboardSummarySchema>
