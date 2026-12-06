import { z } from 'zod'

/**
 * 이벤트 목록 응답 계약 (GitHub #179 · 정본: 워크스페이스 `CONTRACT.md` 「core-api — 공개 조회」 · 짝:
 * `api/event-list.ts`).
 *
 * 카드 하나가 메인 공지 배너(FDH-391)의 사진 배너 하나다. 사진은 화면 폭으로 고르므로 PC(5:2)·모바일(4:3) 주소를
 * 둘 다 받는다. 문구 셋은 서버가 언어권 열에서 고르고 비었으면 `null`이다. `items`는 어드민이 저장한 순서 그대로다.
 */

export const eventListItemSchema = z.object({
  bannerId: z.number().int(),
  imagePcUrl: z.string().min(1),
  imageMobileUrl: z.string().min(1),
  linkUrl: z.string().min(1),
  title: z.string().nullable(),
  description: z.string().nullable(),
  ctaLabel: z.string().nullable(),
  isNew: z.boolean(),
})

export const eventListSchema = z.object({
  /** 카드 가운데 NEW를 켠 것이 하나라도 있는가 — 헤더 「이벤트」 칸의 N 배지. */
  hasNew: z.boolean(),
  items: z.array(eventListItemSchema),
})

export type EventList = z.infer<typeof eventListSchema>
export type EventListItem = z.infer<typeof eventListItemSchema>
