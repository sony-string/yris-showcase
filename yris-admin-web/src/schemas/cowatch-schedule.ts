import { z } from 'zod'

/**
 * 같이보기 편성표 어드민 계약 (짝: `api/cowatch-schedule.ts`, 목: `mocks/cowatch-schedule-handlers.ts`).
 *
 * 칸 이름은 admin-api 담당(S2)이 알린 어드민 응답 꼴 그대로다(10-29) — 화면이 이름을 새로 짓지 않는다.
 *
 * - `strictObject`가 아니라 `object`다. 계약 v2에서 칸이 더해질 예정이라, 서버가 칸을 늘려도 화면은
 *   그대로 서야 한다. 대신 없는 값은 생략이 아니라 null로 오므로 null 가능 칸도 키는 있어야 한다.
 * - `status`는 열거를 닫지 않는다 — 모르는 값이 와도 편성표 전체가 영역 오류로 떨어지지 않고 원문으로 그린다.
 * - 시각은 UTC(`Z`) 문자열이다. 한 주는 월요일 00:00 ~ 다음 월요일 00:00(KST)이다.
 */

const timestamp = z.iso.datetime({ offset: true })

/** 범위 한 끝 회차 — 시즌·화 번호는 못 읽으면 null이다. */
export const cowatchScheduleEpisodeRefSchema = z.object({
  cowatchEpisodeId: z.number().int(),
  season: z.number().int().nullable(),
  episode: z.number().int().nullable(),
})

export const cowatchScheduleSlotSchema = z.object({
  slotId: z.string(),
  startsAt: timestamp,
  /** 시작 + 회차 러닝타임 합. 다음 주로 넘어갈 수 있다. */
  endsAt: timestamp,
  /** 시작 1시간 전 — 봇이 방을 여는 시각이자 운영 편성을 지울 수 있는 마감이다. */
  opensAt: timestamp,
  anime: z.object({
    cowatchTitleId: z.number().int(),
    /** 작품 이름 한 줄 — 못 읽으면 null로 다룬다. */
    title: z.string().nullable(),
    coverAssetUrl: z.string().nullable(),
  }),
  episodeRange: z.object({
    start: cowatchScheduleEpisodeRefSchema,
    end: cowatchScheduleEpisodeRefSchema,
  }),
  /**
   * 편성 OTT — `NETFLIX`·`TVING`·`COUPANG_PLAY`(SPEC-FDH-409-admin §3.6). 값 목록 칸이라 `z.string()`이고 모르는 값은 원문으로
   * 그린다(US-7.4).
   */
  provider: z.string(),
  /** 편성한 회원. null이면 운영 편성이고, 닉네임을 못 읽으면 칸 안 값이 null이다. */
  scheduledBy: z
    .object({
      userId: z.string(),
      nickname: z.string().nullable(),
      nicknameCode: z.string().nullable(),
    })
    .nullable(),
  /** `SCHEDULED`(방 여는 시각 전) · `OPEN`(방 열림~시작) · `LIVE`(시작~끝) · `ENDED`(끝 지남). */
  status: z.string(),
  /** 이어진 방(`r_` + 32자리 16진수) — `OPEN`·`LIVE`일 때만 값이 있다. */
  roomId: z.string().nullable(),
  /** 운영 편성이고 방 여는 시각 전이면 참 — 서버가 계산한다. */
  deletable: z.boolean(),
})

export const cowatchScheduleWeekSchema = z.object({
  /** 이번 주 월요일 00:00 KST. */
  weekStart: timestamp,
  /** 다음 주 월요일 00:00 KST. */
  weekEnd: timestamp,
  /** 시작 시각 순. 취소한 편성은 없고, 지난 주에 시작해 아직 안 끝난 편성은 들어 있다. */
  slots: z.array(cowatchScheduleSlotSchema),
})

export type CowatchScheduleEpisodeRef = z.infer<
  typeof cowatchScheduleEpisodeRefSchema
>
export type CowatchScheduleSlot = z.infer<typeof cowatchScheduleSlotSchema>
export type CowatchScheduleWeek = z.infer<typeof cowatchScheduleWeekSchema>
