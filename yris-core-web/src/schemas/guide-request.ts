import { z } from 'zod'

/**
 * 가이드 요청 목록 응답 — 회원 조회·방문자 조회·옮기기가 같은 모양을 돌려준다.
 * 요청한 작품 번호만 담기며 서버가 오름차순으로 준다.
 */
export const guideRequestListSchema = z.object({
  animeIds: z.array(z.number().int().positive()),
})

export type GuideRequestList = z.infer<typeof guideRequestListSchema>
