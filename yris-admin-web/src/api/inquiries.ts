import { queryOptions } from '@tanstack/react-query'
import { apiRequest } from '@/lib/fetch-client'
import {
  inquiryCategoryListSchema,
  inquiryDetailSchema,
  inquiryPageSchema,
  type InquiryStatus,
} from '@/schemas/inquiries'

/**
 * 문의 처리 API (짝: `schemas/inquiries.ts`).
 *
 * 쪽 나누기를 **서버가 한다** — 화면 쪽 나누기(`lib/pagination.ts`)를 쓰는 탭들과 다른 형태다.
 * 문의는 쌓이기만 하는 목록이라 전량을 내릴 수 없고, 그래서 쪽 번호가 조회 키에 들어간다.
 */

/** 한 쪽에 담는 행 수 — 시안이 정한 값이고 서버 기본값과 같다. */
export const INQUIRY_PAGE_SIZE = 10

export interface InquiryListFilter {
  category?: string
  status?: InquiryStatus
  submitterUid?: string
  page: number
  /**
   * 한 쪽에 받을 행 수. 목록은 기본값을 쓰고, **건수만 필요한 조회**가 1을 준다 — 숫자 하나를
   * 읽으려고 열 줄을 받아 올 이유가 없다.
   */
  size?: number
}

function listQuery(filter: InquiryListFilter): string {
  const params = new URLSearchParams({
    page: String(filter.page),
    size: String(filter.size ?? INQUIRY_PAGE_SIZE),
  })
  // 비어 있는 필터는 아예 싣지 않는다 — 빈 문자열을 보내면 서버가 어휘 밖 값으로 400을 낸다.
  if (filter.category !== undefined) params.set('category', filter.category)
  if (filter.status !== undefined) params.set('status', filter.status)
  if (filter.submitterUid !== undefined) {
    params.set('submitterUid', filter.submitterUid)
  }
  return params.toString()
}

export function fetchInquiryPage(
  filter: InquiryListFilter,
  signal?: AbortSignal,
) {
  return apiRequest(`/v1/inquiries?${listQuery(filter)}`, {
    schema: inquiryPageSchema,
    signal,
  })
}

export function inquiryPageQueryOptions(filter: InquiryListFilter) {
  return queryOptions({
    // 쪽과 필터가 키에 들어가 조건별로 캐시가 나뉜다 — 뒤로 가기가 이전 조건을 그대로 되살린다.
    queryKey: [
      'inquiries',
      { ...filter, size: filter.size ?? INQUIRY_PAGE_SIZE },
    ] as const,
    queryFn: ({ signal }) => fetchInquiryPage(filter, signal),
  })
}

export function fetchInquiryDetail(inquiryId: number, signal?: AbortSignal) {
  return apiRequest(`/v1/inquiries/${inquiryId}`, {
    schema: inquiryDetailSchema,
    signal,
  })
}

export function inquiryDetailQueryOptions(inquiryId: number) {
  return queryOptions({
    queryKey: ['inquiry', inquiryId] as const,
    queryFn: ({ signal }) => fetchInquiryDetail(inquiryId, signal),
    // 404는 재시도로 회복되지 않는다 — 목록으로 되돌리는 처리가 그만큼 늦어질 뿐이다.
    retry: false,
  })
}

export function fetchInquiryCategories(signal?: AbortSignal) {
  return apiRequest('/v1/inquiry-categories', {
    schema: inquiryCategoryListSchema,
    signal,
  })
}

export const inquiryCategoryListQueryOptions = queryOptions({
  queryKey: ['inquiry-categories'],
  queryFn: ({ signal }) => fetchInquiryCategories(signal),
})

/**
 * 상태 전환. 응답이 전환 뒤의 상세라 화면은 그것으로 처리 패널을 바로 갱신한다.
 *
 * 메모는 종결에만 싣는다 — 종결이 아닌 전환에 실으면 서버가 거절한다.
 */
export function changeInquiryStatus(
  inquiryId: number,
  input: { status: InquiryStatus; note: string | null },
) {
  return apiRequest(`/v1/inquiries/${inquiryId}/status`, {
    method: 'POST',
    body: input,
    schema: inquiryDetailSchema,
  })
}
