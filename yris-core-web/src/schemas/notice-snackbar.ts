import { z } from 'zod'

/**
 * 설문 공지 스낵바 응답 계약 (GitHub #237 · 짝: `api/notice-snackbar.ts`, 목: `mocks/notice-snackbar.ts`).
 *
 * core-api 공개 조회 `GET /v1/notice-snackbar`의 확정 계약이다.
 * - 켜짐: 200 `{ id, message, url, updatedAt }` · 꺼짐: 204(본문 없음 → `null`).
 * - `message`는 서버 값 그대로 그린다(번역하지 않는다).
 * - `url`은 새 탭으로 여는 바깥 주소라 `http(s)`만 받는다 — 어드민이 다른 스킴을 적으면 계약 위반으로 던져 공지가 뜨지
 *   않는다.
 * - 닫힘 기억은 `id`와 `updatedAt`을 함께 본다 — 같은 칸이라도 문구·주소를 고쳐 저장하면 다시 뜬다.
 */

export const noticeSnackbarSchema = z.object({
  id: z.number().int(),
  message: z.string().min(1),
  url: z.url({ protocol: /^https?$/ }),
  updatedAt: z.string().min(1),
})

export const noticeSnackbarResponseSchema = noticeSnackbarSchema.nullable()

export type NoticeSnackbar = z.infer<typeof noticeSnackbarSchema>
