import { queryOptions } from '@tanstack/react-query'
import { z } from 'zod'
import type { Provider } from '@/lib/cowatch-links'
import { apiRequest } from '@/lib/fetch-client'
import {
  cowatchScheduleSlotSchema,
  cowatchScheduleWeekSchema,
} from '@/schemas/cowatch-schedule'
import { DASHBOARD_POLL_INTERVAL_MS } from './polling'

/**
 * 같이보기 편성표 어드민 API 3개 (짝: `schemas/cowatch-schedule.ts`).
 *
 * 경로·본문·오류 슬러그는 admin-api 담당(S2)이 알린 계약 그대로다(10-29). 인증은 봇 방 API처럼 관리자 세션이다.
 * 계약 v2에서 경로·본문이 움직이면 S2가 다시 알린다 — 그때 이 파일과 스키마만 고친다.
 *
 * 경로·본문 꼴·슬러그는 이 파일에만 둔다. 화면은 도메인 함수(`createOperatorSlot` 등)와 슬러그 상수만 부르고
 * 와이어 꼴을 모른다. 명령 뒤 무효화는 부른 쪽이 한다.
 */

const BASE = '/v1/cowatch-schedule'

export const COWATCH_SCHEDULE_KEY = ['cowatch-schedule'] as const

/** 오류 슬러그(ProblemDetail `type`) — 화면은 HTTP 상태가 아니라 이 이름으로만 가른다. */
export const COWATCH_SCHEDULE_ERROR = {
  /** 400 — 본문 꼴이 틀림. */
  invalidRequest: 'invalid-request',
  /** 422 — :00·:30이 아님 · 지난 시각 · 5분 안 · 이번 주 밖. */
  startInvalid: 'cowatch-schedule-start-invalid',
  /** 422 — 작품이 없거나 공개 전. */
  animeUnavailable: 'cowatch-schedule-anime-unavailable',
  /** 422 — 회차 없음 · 범위 뒤집힘 · 고른 OTT 링크 없음 · 러닝타임 모름 · 3시간 넘음. */
  episodeInvalid: 'cowatch-schedule-episode-invalid',
  /** 409 — 다른 편성과 겹침. */
  slotOverlap: 'cowatch-schedule-slot-overlap',
  /** 404 — 없거나 이미 취소한 편성(지우기). */
  slotNotFound: 'cowatch-schedule-slot-not-found',
  /** 409 — 회원 편성은 지울 수 없음. */
  slotNotOperator: 'cowatch-schedule-slot-not-operator',
  /** 409 — 방 여는 시각(`opensAt`)이 지나 지울 수 없음. */
  slotOpened: 'cowatch-schedule-slot-opened',
  /** 503 — 같이보기 DB에 닿지 못함. */
  upstreamUnavailable: 'upstream-unavailable',
} as const

/**
 * 이번 주 편성표 — 상태가 시각에 따라 바뀌므로(방 열림·방송 중·끝남) 대시보드와 같은 주기로 다시 받는다.
 */
export function cowatchScheduleQueryOptions() {
  return queryOptions({
    queryKey: COWATCH_SCHEDULE_KEY,
    queryFn: ({ signal }) =>
      apiRequest(BASE, { schema: cowatchScheduleWeekSchema, signal }),
    refetchInterval: DASHBOARD_POLL_INTERVAL_MS,
  })
}

export interface CreateOperatorSlotInput {
  /** 편성 OTT — 늘 싣는다(서버는 없거나 null이면 넷플릭스로 본다, SPEC-FDH-409-admin §3.6). */
  provider: Provider
  cowatchTitleId: number
  startCowatchEpisodeId: number
  endCowatchEpisodeId: number
  /** 시작 시각(밀리초). 보낼 때 KST 오프셋 문자열로 바꾼다. */
  startsAtMs: number
}

const KST_OFFSET_MS = 9 * 60 * 60_000

function pad(value: number): string {
  return String(value).padStart(2, '0')
}

/** `2026-10-28T21:00:00+09:00` — 계약은 KST 오프셋을 붙인 시각을 받는다. KST는 서머타임이 없어 늘 +09:00이다. */
function toKstOffsetString(ms: number): string {
  const kst = new Date(ms + KST_OFFSET_MS)
  const date = `${kst.getUTCFullYear()}-${pad(kst.getUTCMonth() + 1)}-${pad(kst.getUTCDate())}`
  const time = `${pad(kst.getUTCHours())}:${pad(kst.getUTCMinutes())}:${pad(kst.getUTCSeconds())}`
  return `${date}T${time}+09:00`
}

/** 운영 편성 넣기 — 회원 편성과 같은 본문이다. 회원의 한 주 1개 제한은 받지 않는다. 201은 편성 하나(`scheduledBy` null). */
export function createOperatorSlot(input: CreateOperatorSlotInput) {
  return apiRequest(`${BASE}/slots`, {
    method: 'POST',
    body: {
      cowatchTitleId: input.cowatchTitleId,
      episodeRange: {
        startCowatchEpisodeId: input.startCowatchEpisodeId,
        endCowatchEpisodeId: input.endCowatchEpisodeId,
      },
      startsAt: toKstOffsetString(input.startsAtMs),
      provider: input.provider,
    },
    schema: cowatchScheduleSlotSchema,
  })
}

/** 운영 편성 지우기 — 방 여는 시각 전의 운영 편성만. 200 `{}`(칸이 더해져도 받는다). */
export function deleteOperatorSlot(slotId: string) {
  return apiRequest(`${BASE}/slots/${slotId}`, {
    method: 'DELETE',
    schema: z.object({}),
  })
}
