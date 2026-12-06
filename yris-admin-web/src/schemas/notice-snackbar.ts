import { z } from 'zod'

/**
 * 설문 공지 스낵바 설정 계약 (짝: `api/notice-snackbar.ts` · 목: `mocks/notice-snackbar-handlers.ts` · core-web #237).
 *
 * 계약 정본은 #237 레포 사이 계약(admin-api `GET`·`PUT /v1/notice-snackbar`, `PUT /v1/notice-snackbar/enabled`)이다.
 * 슬롯은 하나다 — 설명 문구·이동 URL·켜기/끄기. 한국어 한 칸만 둔다(영어 화면에도 같은 문구가 나간다).
 *
 * - `contentUpdatedAt`은 문구나 URL이 실제로 바뀐 저장에서만 바뀐다 — 사용자 웹이 X로 닫은 공지를 다시 띄우는 기준이다.
 * - `updatedAt`은 켜기/끄기를 포함한 모든 저장에서 바뀐다.
 * - 처음 행은 꺼짐·빈 문구·빈 URL이다. 빈 채로는 켤 수 없다(409).
 */
export const noticeSnackbarSettingsSchema = z.object({
  enabled: z.boolean(),
  message: z.string(),
  url: z.string(),
  contentUpdatedAt: z.string(),
  updatedAt: z.string(),
})

export type NoticeSnackbarSettings = z.infer<
  typeof noticeSnackbarSettingsSchema
>

/** `PUT /v1/notice-snackbar` 본문 — 문구·URL만 바꾼다. 켜기/끄기는 따로 간다. */
export interface NoticeSnackbarContent {
  message: string
  url: string
}

/** 서버 안전 상한 — 앞뒤 공백을 지운 문구 200자(DB `char_length` 검사와 같은 글자 단위). */
export const NOTICE_MESSAGE_MAX = 200
/** URL 상한 2048자(DB 검사와 같다). */
export const NOTICE_URL_MAX = 2048

/** 글자 수 — 앞뒤 공백을 지우고 코드 포인트로 센다(DB `char_length`와 같은 단위 — 이모지 하나가 한 글자). */
export function noticeMessageLength(message: string): number {
  return Array.from(message.trim()).length
}

/**
 * 이동 URL 모양 — `http://`·`https://` 절대 주소, 호스트가 있고 공백이 없으며 2048자 이하. admin-api 검사와 같은
 * 규칙이라 MSW 목도 이것으로 400을 낸다. 앞뒤 공백은 부르는 쪽이 지운다.
 */
export function isNoticeUrl(value: string): boolean {
  if (value.length === 0 || value.length > NOTICE_URL_MAX) return false
  if (/\s/.test(value)) return false
  try {
    const parsed = new URL(value)
    return (
      (parsed.protocol === 'https:' || parsed.protocol === 'http:') &&
      parsed.hostname !== '' &&
      /^https?:\/\//i.test(value)
    )
  } catch {
    return false
  }
}

export type NoticeMessageError = 'empty' | 'too-long'
export type NoticeUrlError = 'empty' | 'invalid' | 'too-long'

export interface NoticeContentErrors {
  message?: NoticeMessageError
  url?: NoticeUrlError
}

/** 저장 전 검사 — 서버 400 규칙(문구 1~200자, URL은 http(s) 절대 주소 · 2048자 이하)을 화면에서 먼저 밟는다. */
export function validateNoticeContent({
  message,
  url,
}: NoticeSnackbarContent): NoticeContentErrors {
  const errors: NoticeContentErrors = {}
  const length = noticeMessageLength(message)
  if (length === 0) errors.message = 'empty'
  else if (length > NOTICE_MESSAGE_MAX) errors.message = 'too-long'
  const trimmedUrl = url.trim()
  if (trimmedUrl === '') errors.url = 'empty'
  else if (trimmedUrl.length > NOTICE_URL_MAX) errors.url = 'too-long'
  else if (!isNoticeUrl(trimmedUrl)) errors.url = 'invalid'
  return errors
}
