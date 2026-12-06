import { queryOptions } from '@tanstack/react-query'
import { shouldRetryCowatchQuery } from '@/api/cowatch-rooms'
import { apiRequest, isApiError } from '@/lib/api-client'
import type { OttProvider } from '@/lib/cowatch-ott'
import {
  scheduleSlotSchema,
  weekScheduleSchema,
  type ScheduleSlot,
} from '@/schemas/cowatch-schedule'
import { ERROR_TYPES } from '@/schemas/problem-detail'

/**
 * 같이보기 편성표 — 이번 주 편성 조회, 편성하기, 내 편성 취소. 짝: `schemas/cowatch-schedule.ts`,
 * 목: `mocks/cowatch-schedule.ts`.
 *
 * 조회는 비회원에게도 열려 인증을 싣지 않고, 편성하기·취소는 회원만 한다(한 사람당 한 주에 1개, 취소하면
 * 자리가 돌아온다).
 */

// STUB(FDH-380): `GET /v1/schedule`·`POST /v1/schedule/slots`·`DELETE /v1/schedule/slots/{slotId}`는 편성표
// 계약 v2(확정)대로 짰지만 cowatch-api에 아직 배포되지 않아 운영에서는 목 핸들러(`mocks/handlers.ts`의 같은
// 경로) 밖에서 동작하지 않는다. · 회수조건: cowatch-api 편성표 API가 배포되면 실제 응답을
// `weekScheduleSchema`·`scheduleSlotSchema`·취소 슬러그와 대조하고 이 주석을 지운다.

export function weekScheduleQueryOptions() {
  return queryOptions({
    queryKey: ['cowatch-schedule', 'week'] as const,
    queryFn: async ({ signal }) =>
      weekScheduleSchema.parse(
        await apiRequest('/v1/schedule', {
          auth: false,
          target: 'cowatch',
          signal,
        }),
      ),
    retry: shouldRetryCowatchQuery,
  })
}

/** 편성하기 본문 — 회차 범위는 방 만들기와 같은 꼴로 보낸다. */
export interface CreateScheduleSlotInput {
  cowatchTitleId: number
  startCowatchEpisodeId: number
  endCowatchEpisodeId: number
  /** ISO-8601 시작 시각 — `+09:00` 같은 오프셋도 된다. KST :00·:30이어야 한다. */
  startsAt: string
  /** 편성 OTT — 넷플릭스도 늘 싣는다(SD-23). */
  provider: OttProvider
}

export async function createScheduleSlot(
  input: CreateScheduleSlotInput,
): Promise<ScheduleSlot> {
  return scheduleSlotSchema.parse(
    await apiRequest('/v1/schedule/slots', {
      method: 'POST',
      body: {
        cowatchTitleId: input.cowatchTitleId,
        episodeRange: {
          startCowatchEpisodeId: input.startCowatchEpisodeId,
          endCowatchEpisodeId: input.endCowatchEpisodeId,
        },
        startsAt: input.startsAt,
        provider: input.provider,
      },
      auth: true,
      target: 'cowatch',
    }),
  )
}

/** 편성하기 거절 → 화면 갈래. */
export type ScheduleSlotError =
  | 'slotOverlap'
  | 'slotLimit'
  | 'slotStartInvalid'
  | 'animeNotSupported'
  | 'episodeRangeInvalid'
  | 'login'
  | 'forbidden'
  | 'unknown'

/**
 * 편성하기 오류를 화면 갈래로 — `type` 슬러그만 본다. 401은 래퍼가 재발급까지 해 보고 던진 것이라
 * 로그인이 필요하고, 403은 시스템 계정이다. 그 밖(400·5xx·네트워크·응답 모양 오류)은 `unknown`이다.
 */
export function scheduleSlotErrorOf(error: unknown): ScheduleSlotError {
  if (!isApiError(error)) return 'unknown'
  switch (error.type) {
    case ERROR_TYPES.slotOverlap:
      return 'slotOverlap'
    case ERROR_TYPES.slotLimit:
      return 'slotLimit'
    case ERROR_TYPES.slotStartInvalid:
      return 'slotStartInvalid'
    case ERROR_TYPES.animeNotSupported:
      return 'animeNotSupported'
    case ERROR_TYPES.episodeRangeInvalid:
      return 'episodeRangeInvalid'
    default:
      if (error.status === 401) return 'login'
      if (error.status === 403) return 'forbidden'
      return 'unknown'
  }
}

/**
 * 내 편성 취소(계약 v2) — 시작 1시간 전(봇이 방을 열기 전)까지만 받는다. 성공은 200 빈 몸통이고, 취소된
 * 편성은 조회에서 빠진다.
 */
export async function cancelScheduleSlot(slotId: string): Promise<void> {
  await apiRequest(`/v1/schedule/slots/${encodeURIComponent(slotId)}`, {
    method: 'DELETE',
    auth: true,
    target: 'cowatch',
  })
}

/** 편성 취소 거절 → 화면 갈래. */
export type CancelScheduleSlotError =
  'closed' | 'notMine' | 'notFound' | 'login' | 'unknown'

/**
 * 편성 취소 오류를 화면 갈래로 — `type` 슬러그만 본다. 방이 이어졌거나 1시간 안(409 `slot-cancel-closed`)은
 * `closed`, 남의·운영 편성(403 `slot-not-owner`)은 `notMine`, 없거나 이미 취소된 편성(404
 * `schedule-slot-not-found`)은 `notFound`다. 401은 로그인이 필요하고, 그 밖(시스템 계정 403·5xx·네트워크)은
 * `unknown`이다.
 */
export function cancelScheduleSlotErrorOf(
  error: unknown,
): CancelScheduleSlotError {
  if (!isApiError(error)) return 'unknown'
  switch (error.type) {
    case ERROR_TYPES.slotCancelClosed:
      return 'closed'
    case ERROR_TYPES.slotNotOwner:
      return 'notMine'
    case ERROR_TYPES.scheduleSlotNotFound:
      return 'notFound'
    default:
      return error.status === 401 ? 'login' : 'unknown'
  }
}
