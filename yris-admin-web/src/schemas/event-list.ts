import { z } from 'zod'

/**
 * 이벤트 목록 계약 (짝: `api/event-list.ts` · #179 레포 사이 계약 admin-api).
 *
 * 카드는 메인 배너의 사진 배너를 그대로 쓴다 — 이 API는 배너 id·순서·NEW만 싣고, 사진·제목·상태·링크는
 * `GET /v1/main-banners` 목록과 `bannerId`로 합쳐 그린다.
 */

export const eventListItemSchema = z.object({
  bannerId: z.number().int(),
  /** 1부터. 배너가 지워져 카드가 빠지면(CASCADE) 사이가 빌 수 있다 — 순서로만 쓴다. */
  position: z.number().int(),
  isNew: z.boolean(),
})

/** 조회·저장 응답 — position 오름차순. */
export const eventListSchema = z.array(eventListItemSchema)

export type EventListItem = z.infer<typeof eventListItemSchema>

/** 저장 본문 한 줄 — 배열 순서가 곧 순서(1부터)다. */
export interface EventListEntry {
  bannerId: number
  isNew: boolean
}
