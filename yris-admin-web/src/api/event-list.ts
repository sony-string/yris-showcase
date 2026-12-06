import { queryOptions } from '@tanstack/react-query'
import { apiRequest } from '@/lib/fetch-client'
import { eventListSchema } from '@/schemas/event-list'
import type { EventListEntry } from '@/schemas/event-list'

/**
 * 이벤트 목록 API (짝: `schemas/event-list.ts` · #179 레포 사이 계약 admin-api).
 *
 * 쓰기는 하나뿐이다 — 순서·NEW·빼기·추가를 화면에서만 고치다가 「순서 저장」에서 목록을 통째 바꾼다.
 */

export const EVENT_LIST_PATH = '/v1/event-list'

export function eventListQueryOptions() {
  return queryOptions({
    queryKey: ['event-list'],
    queryFn: ({ signal }) =>
      apiRequest(EVENT_LIST_PATH, { schema: eventListSchema, signal }),
  })
}

/** 목록을 이 순서·NEW로 통째 바꾼다(빈 배열 = 모두 빼기). 응답은 조회와 같다. */
export function saveEventList(items: EventListEntry[]) {
  return apiRequest(EVENT_LIST_PATH, {
    method: 'PUT',
    body: { items },
    schema: eventListSchema,
  })
}
