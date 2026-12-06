import { queryOptions } from '@tanstack/react-query'
import { ApiError, apiRequest } from '@/lib/fetch-client'
import { noticeSnackbarSettingsSchema } from '@/schemas/notice-snackbar'
import type { NoticeSnackbarContent } from '@/schemas/notice-snackbar'

/**
 * 설문 공지 스낵바 설정 API (짝: `schemas/notice-snackbar.ts` · core-web #237 레포 사이 계약 admin-api).
 *
 * 조회·문구 저장·켜기/끄기 셋 모두 같은 설정 모양으로 답한다 — 응답을 그대로 조회 캐시에 앉힌다.
 * 사용자 웹·같이보기 확장은 core-api 공개 조회(`GET /v1/notice-snackbar`, 켜짐이고 문구·URL이 있을 때만 200)로 읽는다.
 */

const NOTICE_SNACKBAR_PATH = '/v1/notice-snackbar'
const NOTICE_SNACKBAR_ENABLED_PATH = '/v1/notice-snackbar/enabled'

export function noticeSnackbarQueryOptions() {
  return queryOptions({
    queryKey: ['notice-snackbar'],
    queryFn: ({ signal }) =>
      apiRequest(NOTICE_SNACKBAR_PATH, {
        schema: noticeSnackbarSettingsSchema,
        signal,
      }),
  })
}

/** 문구·URL을 바꾼다 — 서버가 문구 앞뒤 공백을 지워 적는다. 응답은 저장한 뒤의 설정 전체다. */
export function saveNoticeSnackbarContent(content: NoticeSnackbarContent) {
  return apiRequest(NOTICE_SNACKBAR_PATH, {
    method: 'PUT',
    body: content,
    schema: noticeSnackbarSettingsSchema,
  })
}

/** 켜고 끈다 — 문구·URL 저장과 따로 곧바로 적용된다. 응답은 저장한 뒤의 설정 전체다. */
export function saveNoticeSnackbarEnabled(enabled: boolean) {
  return apiRequest(NOTICE_SNACKBAR_ENABLED_PATH, {
    method: 'PUT',
    body: { enabled },
    schema: noticeSnackbarSettingsSchema,
  })
}

/**
 * 「저장된 문구나 URL이 비어 있어 켤 수 없음」(409)인가.
 *
 * 계약이 이 실패의 슬러그를 못 박지 않았다(「레포 관례대로」) — 이 경로의 409는 이것 하나뿐이라 상태 코드로 가른다.
 * 목은 admin-api 슬러그 관례대로 `notice-snackbar-empty`를 낸다.
 */
export function isNoticeSnackbarEmptyError(error: unknown): boolean {
  return error instanceof ApiError && error.status === 409
}

/** 서버가 입력을 받지 않았다(400) — 화면 검사를 지났는데도 서버 규칙에 걸린 경우다. */
export function isNoticeSnackbarInvalidError(error: unknown): boolean {
  return error instanceof ApiError && error.status === 400
}
