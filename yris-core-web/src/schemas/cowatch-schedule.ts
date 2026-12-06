import { z } from 'zod'
import {
  episodeRangeSchema,
  roomAnimeSchema,
  roomProviderSchema,
} from '@/schemas/cowatch'

/**
 * 같이보기 편성표 응답 스키마 — 짝: `api/cowatch-schedule.ts`, 목: `mocks/cowatch-schedule.ts`.
 *
 * 같이보기 계약이라 `schemas/cowatch.ts`와 같은 규칙이다 — 비엄격 `z.object`이고 열거값을 닫지 않으며,
 * 없는 값은 생략이 아니라 null로 와서 nullable 필드도 키는 필수다. 시각은 UTC(`Z`) 문자열로 온다.
 * 한 주는 월요일 00:00 ~ 다음 월요일 00:00(KST)이다.
 */

/** 편성 상태 — 서버가 조회 때마다 계산한다. 스키마는 이 밖의 값도 받는다. */
export const SCHEDULE_SLOT_STATUSES = [
  'SCHEDULED',
  'OPEN',
  'LIVE',
  'ENDED',
] as const

export type ScheduleSlotStatus = (typeof SCHEDULE_SLOT_STATUSES)[number]

export function isScheduleSlotStatus(
  value: string,
): value is ScheduleSlotStatus {
  return (SCHEDULE_SLOT_STATUSES as readonly string[]).includes(value)
}

export const scheduleSlotSchema = z.object({
  slotId: z.string(),
  startsAt: z.iso.datetime({ offset: true }),
  /** 시작 + 회차 러닝타임 합. 다음 주로 넘어갈 수 있다. */
  endsAt: z.iso.datetime({ offset: true }),
  /** 방 응답의 `anime`·`episodeRange`와 같은 칸·같은 꼴이다. */
  anime: roomAnimeSchema,
  episodeRange: episodeRangeSchema,
  /**
   * 편성한 회원. null이면 운영 편성이고, 닉네임을 못 읽으면 닉네임·코드가 null이다. `userId`(회원 uid, AT
   * `sub`)는 늘 있다 — 내 편성(취소 버튼)을 이 값으로 가린다(계약 v2).
   */
  scheduledBy: z
    .object({
      userId: z.string(),
      nickname: z.string().nullable(),
      nicknameCode: z.string().nullable(),
    })
    .nullable(),
  /**
   * `SCHEDULED`(이어진 방 없음·끝 전), `OPEN`(방이 살아 있고 시작 전), `LIVE`(방이 살아 있고 시작
   * 지남), `ENDED`(끝 시각 지남 또는 방이 끝남). 모르는 값도 파싱한다.
   */
  status: z.string(),
  /** 이어진 방 ID — `OPEN`·`LIVE`일 때만 값이 있다. */
  roomId: z.string().nullable(),
  /**
   * 이 편성의 디스코드 서버 이벤트 ID(SPEC-FDH-404) — 맞추기 작업이 아직 안 만들었거나 만들지 않는 편성은
   * null이다. 편성표의 알림 링크가 `{초대 링크}?event={ID}`로 쓴다. 키가 없는 응답(이 칸을 싣기 전 서버)도 null로
   * 받는다 — 웹이 서버보다 먼저 배포돼도 편성표가 깨지지 않게.
   */
  discordEventId: z.string().nullable().default(null),
  /** 편성 OTT — 편성표 블록 둘째 줄 끝에 이름을 붙인다(SD-23). 없음·null은 넷플릭스(`roomOtt()`). */
  provider: roomProviderSchema,
})

export const weekScheduleSchema = z.object({
  /** 이번 주 월요일 00:00 KST. */
  weekStart: z.iso.datetime({ offset: true }),
  /** 다음 주 월요일 00:00 KST. */
  weekEnd: z.iso.datetime({ offset: true }),
  /** 시작 시각 순. 지난 주에 시작해 아직 안 끝난 편성도 들어 있다. */
  slots: z.array(scheduleSlotSchema),
})

export type ScheduleSlot = z.infer<typeof scheduleSlotSchema>
export type WeekSchedule = z.infer<typeof weekScheduleSchema>
