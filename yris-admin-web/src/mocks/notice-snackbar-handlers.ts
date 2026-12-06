import { HttpResponse, http } from 'msw'
import type { RequestHandler } from 'msw'
import {
  NOTICE_MESSAGE_MAX,
  isNoticeUrl,
  noticeMessageLength,
} from '@/schemas/notice-snackbar'
import type { NoticeSnackbarSettings } from '@/schemas/notice-snackbar'

/**
 * 설문 공지 스낵바 설정 목 — #237 레포 사이 계약 admin-api(`GET`·`PUT /v1/notice-snackbar`,
 * `PUT /v1/notice-snackbar/enabled`)를 흉내 낸다.
 *
 * 서버처럼 설정 하나를 메모리에 들고 저장이 그 값을 바꾼다. 처음은 켜짐 예시(계약 예시 문구·URL)다 — dev 화면이 바로
 * 미리보기를 그리게. 서버 첫 행(꺼짐·빈 문구·빈 URL)은 `resetNoticeSnackbarMocks(EMPTY_NOTICE_SNACKBAR)`로 세운다.
 *
 * - 문구·URL 저장: 문구 앞뒤 공백을 지워 1~200자, URL은 http(s) 절대 주소·2048자 이하가 아니면 400 `invalid-request`.
 *   둘 중 하나라도 실제로 바뀌면 `contentUpdatedAt`을 지금으로 바꾼다.
 * - 켜기/끄기: 켜려는데 저장된 문구나 URL이 비어 있으면 409 `notice-snackbar-empty`. `contentUpdatedAt`은 안 바꾼다.
 * - `updatedAt`은 모든 저장에서 지금으로 바뀐다.
 */

const PATH = '*/v1/notice-snackbar'
const ENABLED_PATH = '*/v1/notice-snackbar/enabled'

export const SAMPLE_NOTICE_SNACKBAR: NoticeSnackbarSettings = {
  enabled: true,
  message: 'Yris를 쓰면서 느낀 점을 들려주세요. 3분이면 끝나요!',
  url: 'https://forms.gle/example',
  contentUpdatedAt: '2026-11-16T12:00:00Z',
  updatedAt: '2026-11-16T12:05:00Z',
}

/** 서버 첫 행(V38 초기 행) — 꺼짐·빈 문구·빈 URL. */
export const EMPTY_NOTICE_SNACKBAR: NoticeSnackbarSettings = {
  enabled: false,
  message: '',
  url: '',
  contentUpdatedAt: '2026-11-16T09:00:00Z',
  updatedAt: '2026-11-16T09:00:00Z',
}

let settings: NoticeSnackbarSettings = { ...SAMPLE_NOTICE_SNACKBAR }

export function resetNoticeSnackbarMocks(
  initial: NoticeSnackbarSettings = SAMPLE_NOTICE_SNACKBAR,
): void {
  settings = { ...initial }
}

function problem(status: number, type: string, detail: string) {
  return HttpResponse.json({ type, title: type, status, detail }, { status })
}

export const noticeSnackbarHandlers: RequestHandler[] = [
  http.get(PATH, () => HttpResponse.json(settings)),

  http.put(PATH, async ({ request }) => {
    const body: unknown = await request.json().catch(() => null)
    const record =
      typeof body === 'object' && body !== null
        ? (body as Record<string, unknown>)
        : {}
    const { message, url } = record
    if (typeof message !== 'string' || typeof url !== 'string') {
      return problem(400, 'invalid-request', 'message and url are required')
    }
    const trimmed = message.trim()
    const length = noticeMessageLength(trimmed)
    if (length === 0 || length > NOTICE_MESSAGE_MAX) {
      return problem(400, 'invalid-request', 'message must be 1-200 characters')
    }
    if (!isNoticeUrl(url)) {
      return problem(
        400,
        'invalid-request',
        'url must be an absolute http(s) URL up to 2048 characters',
      )
    }
    const now = new Date().toISOString()
    const changed = trimmed !== settings.message || url !== settings.url
    settings = {
      ...settings,
      message: trimmed,
      url,
      contentUpdatedAt: changed ? now : settings.contentUpdatedAt,
      updatedAt: now,
    }
    return HttpResponse.json(settings)
  }),

  http.put(ENABLED_PATH, async ({ request }) => {
    const body: unknown = await request.json().catch(() => null)
    const enabled =
      typeof body === 'object' && body !== null && 'enabled' in body
        ? body.enabled
        : undefined
    if (typeof enabled !== 'boolean') {
      return problem(400, 'invalid-request', 'enabled must be a boolean')
    }
    if (enabled && (settings.message === '' || settings.url === '')) {
      return problem(
        409,
        'notice-snackbar-empty',
        'message and url must be saved before enabling',
      )
    }
    settings = { ...settings, enabled, updatedAt: new Date().toISOString() }
    return HttpResponse.json(settings)
  }),
]
