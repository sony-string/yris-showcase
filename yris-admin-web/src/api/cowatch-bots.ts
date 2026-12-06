import { queryOptions } from '@tanstack/react-query'
import { z } from 'zod'
import { ApiError, apiRequest } from '@/lib/fetch-client'
import {
  cowatchBotDetailResultSchema,
  cowatchBotDetailSchema,
  cowatchBotEventListSchema,
  cowatchBotListSchema,
} from '@/schemas/cowatch-bots'
import type {
  CowatchBotApplyMode,
  CowatchBotSettings,
} from '@/schemas/cowatch-bots'
import { DASHBOARD_POLL_INTERVAL_MS } from './polling'

/**
 * 같이보기 시계 봇 관리 API 8개 (짝: `schemas/cowatch-bots.ts`).
 *
 * 경로·본문의 정본은 ARCH-FDH-307 §5 ①, 봇 추가·실행 본문은 ARCH-FDH-336 §5 ①, 조회 키·캐시 처리는
 * SPEC-FDH-307-admin-fe §3.2다.
 *
 * 명령은 화면이 함수를 직접 부르고 무효화도 부른 쪽이 한다. 봇 추가·실행·중지·지우기 뒤에는 봇 키와 함께
 * 계정 목록 키도 무효로 한다(SPEC-FDH-336-admin-fe §3.2).
 *
 * 요청에 `signal` 제한 시간을 두지 않는다 — 명령은 감독 응답을 끝까지 기다려야 결과를 안다(§3.2).
 */

const BASE = '/v1/cowatch-bots'

/** 목록·상세·기록 조회의 공통 접두 — 명령 뒤 무효화에 쓴다. */
export const COWATCH_BOT_LIST_KEY = ['cowatch-bots'] as const

export function cowatchBotKey(botId: string) {
  return ['cowatch-bot', botId] as const
}

/** 404면 다시 받기를 멈춘다 — 지웠거나 봇 서버가 다시 시작됐다(§3.2). */
function pollUnlessNotFound(query: {
  state: { error: unknown }
}): number | false {
  const error = query.state.error
  return error instanceof ApiError && error.type === 'cowatch-bot-not-found'
    ? false
    : DASHBOARD_POLL_INTERVAL_MS
}

export function cowatchBotListQueryOptions() {
  return queryOptions({
    queryKey: COWATCH_BOT_LIST_KEY,
    queryFn: ({ signal }) =>
      apiRequest(BASE, { schema: cowatchBotListSchema, signal }),
    refetchInterval: DASHBOARD_POLL_INTERVAL_MS,
  })
}

export function cowatchBotQueryOptions(botId: string) {
  return queryOptions({
    queryKey: cowatchBotKey(botId),
    queryFn: ({ signal }) =>
      apiRequest(`${BASE}/${botId}`, {
        schema: cowatchBotDetailResultSchema,
        signal,
      }),
    refetchInterval: (query) => pollUnlessNotFound(query),
    // 404는 다시 시도로 회복되지 않는다 — 「봇을 찾을 수 없어요」가 그만큼 늦어질 뿐이다.
    retry: false,
  })
}

export function cowatchBotEventsQueryOptions(botId: string) {
  return queryOptions({
    queryKey: [...cowatchBotKey(botId), 'events'] as const,
    queryFn: ({ signal }) =>
      apiRequest(`${BASE}/${botId}/events`, {
        schema: cowatchBotEventListSchema,
        signal,
      }),
    refetchInterval: (query) => pollUnlessNotFound(query),
    retry: false,
  })
}

/**
 * 봇 추가 — 고른 시스템 계정과 방 설정으로 만들고 바로 실행한다(LD-27). 성공이면 `run.status` `OPENING`.
 * 토큰은 어드민 서버가 core에서 받아 봇 서버에 넘긴다 — 화면은 계정 `uid`만 보낸다(ARCH-FDH-336 §5 ①).
 */
export function createCowatchBot(
  accountUid: string,
  settings: CowatchBotSettings,
) {
  return apiRequest(BASE, {
    method: 'POST',
    body: { accountUid, settings },
    schema: cowatchBotDetailSchema,
  })
}

/** 실행 — 본문은 빈 객체. 봇의 계정 그대로 시작한다. 시작이 바로 실패하면 200 `OFF`·`CRASHED`. */
export function runCowatchBot(botId: string) {
  return apiRequest(`${BASE}/${botId}/run`, {
    method: 'POST',
    body: {},
    schema: cowatchBotDetailSchema,
  })
}

/** 중지 — 본문은 빈 객체. 안 도는 봇도 200(멱등). */
export function stopCowatchBot(botId: string) {
  return apiRequest(`${BASE}/${botId}/stop`, {
    method: 'POST',
    body: {},
    schema: cowatchBotDetailSchema,
  })
}

export interface SaveCowatchBotSettingsBody {
  settings: CowatchBotSettings
  /** 돌고 있는 봇은 고른 값, 꺼진 봇은 null. */
  applyMode: CowatchBotApplyMode | null
}

export function saveCowatchBotSettings(
  botId: string,
  body: SaveCowatchBotSettingsBody,
) {
  return apiRequest(`${BASE}/${botId}/settings`, {
    method: 'PUT',
    body: { settings: body.settings, applyMode: body.applyMode },
    schema: cowatchBotDetailSchema,
  })
}

/** 지우기 — 꺼진 봇만. 200 `{}`. */
export function deleteCowatchBot(botId: string) {
  return apiRequest(`${BASE}/${botId}`, {
    method: 'DELETE',
    schema: z.strictObject({}),
  })
}
