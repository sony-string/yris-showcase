import { queryOptions } from '@tanstack/react-query'
import { apiRequest } from '@/lib/api-client'
import { noticeSnackbarResponseSchema } from '@/schemas/notice-snackbar'

/**
 * 설문 공지 스낵바 조회 (GitHub #237 · 짝: `schemas/notice-snackbar.ts`, 목: `mocks/notice-snackbar.ts`).
 *
 * core-api 공개 조회 `GET /v1/notice-snackbar`(인증 없음 · 웹·확장 공용)다. 메인 공지 배너 조회(`api/main-banners.ts`)와
 * 같은 규칙으로 둔다: 인증과 무관한 공개 응답이라 토큰을 싣지 않고, 어드민이 끄거나 고친 값이 다음 접속부터 보여야 해
 * 브라우저 캐시를 쓰지 않는다. 꺼짐(204)은 `null`이다.
 */
export async function fetchNoticeSnackbar() {
  const body = await apiRequest('/v1/notice-snackbar', {
    auth: false,
    cache: 'no-store',
  })
  return noticeSnackbarResponseSchema.parse(body ?? null)
}

export function noticeSnackbarQueryOptions() {
  return queryOptions({
    queryKey: ['notice-snackbar'] as const,
    queryFn: fetchNoticeSnackbar,
  })
}
