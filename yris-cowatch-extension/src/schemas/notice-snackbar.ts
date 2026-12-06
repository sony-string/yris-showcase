import { z } from 'zod'

/**
 * 설문 공지 응답 — core-api 공개 조회 `GET /v1/notice-snackbar`(core-web #237 · 웹 `schemas/notice-snackbar.ts`와 같은
 * 모양). 켜짐이면 200 `{ id, message, url, updatedAt }`, 꺼짐·빈 문구·빈 주소면 204 본문 없음이다.
 *
 * - `message`는 서버 값 그대로 그린다(번역하지 않는다 — 한국어 한 칸).
 * - `url`은 새 탭으로 여는 바깥 주소라 `http(s)`만 받는다 — 다른 스킴이면 계약 위반으로 보고 띄우지 않는다.
 * - `updatedAt`은 문구·주소가 실제로 바뀐 저장 시각이다(켜기/끄기로는 안 바뀐다). 닫힘 기억은 `id`와 함께 본다.
 */
export const noticeSnackbarSchema = z.object({
  id: z.number().int(),
  message: z.string().min(1),
  url: z.url({ protocol: /^https?$/ }),
  updatedAt: z.string().min(1),
})

export type NoticeSnackbar = z.infer<typeof noticeSnackbarSchema>
