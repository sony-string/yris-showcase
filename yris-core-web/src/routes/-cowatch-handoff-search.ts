import { z } from 'zod'
import { OTT_SEARCH_PARAMS } from '@/lib/cowatch-ott'

/** 넘김 화면 세 곳이 받는 인자 — 틀린 값은 조용히 없는 것으로 친다. */
export const handoffSearchSchema = z.object({
  room: z.string().optional().catch(undefined),
  create: z.coerce.number().pipe(z.literal(1)).optional().catch(undefined),
  reason: z.enum(['missing', 'update', 'reload']).optional().catch(undefined),
  /**
   * 넘기려던 방의 OTT — 설치 안내가 확인 결과를 그 OTT 기준(TVING은 확장 규약 3, 쿠팡플레이는 4)으로 본다(LD-17).
   * 넷플릭스 방은 싣지 않는다.
   */
  ott: z.enum(OTT_SEARCH_PARAMS).optional().catch(undefined),
})

export type HandoffSearch = z.infer<typeof handoffSearchSchema>
