import { queryOptions } from '@tanstack/react-query'
import { z } from 'zod'
import { apiRequest } from '@/lib/fetch-client'
import {
  cowatchBotAccountListSchema,
  cowatchBotAccountSchema,
} from '@/schemas/cowatch-bot-accounts'

/**
 * 봇 시스템 계정 API 3개 (짝: `schemas/cowatch-bot-accounts.ts`).
 *
 * 경로·본문의 정본은 ARCH-FDH-336 §5 ①, 조회 키·캐시 처리는 SPEC-FDH-336-admin-fe §3.2다.
 *
 * - 명령은 봇 방 명령처럼 함수를 직접 부른다. 무효화는 부른 쪽(라우트·`use-bot-commands.ts`)이 한다.
 * - 계정 키는 봇 키 `['cowatch-bots']`와 접두가 겹치지 않아 따로 무효로 한다.
 */

const BASE = '/v1/cowatch-bot-accounts'

export const COWATCH_BOT_ACCOUNT_LIST_KEY = ['cowatch-bot-accounts'] as const

/**
 * 계정 목록 — 진입·「새로고침」·명령 뒤에만 받는다(SPEC-FDH-336-admin-fe §2 계정 목록 받기). 주기 다시 받기는
 * 없다.
 *
 * - `staleTime` 0: 들어올 때마다 받는다(전역 기본값 60초는 그대로 둔다).
 * - `retry` false: 실패 뒤 자동으로 다시 부르지 않는다 — 「다시 시도」 한 번이 GET 한 번이다.
 * - 포커스·재연결 재조회 없음: 이 조회는 감독 `GET /bots`를 부른다. GET은 사람이 부른 만큼만 나간다
 *   (선례 `members.ts` 상세 조회).
 */
export function cowatchBotAccountListQueryOptions() {
  return queryOptions({
    queryKey: COWATCH_BOT_ACCOUNT_LIST_KEY,
    queryFn: ({ signal }) =>
      apiRequest(BASE, { schema: cowatchBotAccountListSchema, signal }),
    staleTime: 0,
    retry: false,
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
  })
}

/** 만들기 — 닉네임은 입력값 그대로 보낸다(다듬지 않음, SD-2). 응답은 `bot` null. */
export function createCowatchBotAccount(nickname: string) {
  return apiRequest(BASE, {
    method: 'POST',
    body: { nickname },
    schema: cowatchBotAccountSchema,
  })
}

/** 지우기 — 돌고 있는 봇이 쓰는 계정이면 409 `cowatch-bot-account-running`. 200 `{}`. */
export function deleteCowatchBotAccount(uid: string) {
  return apiRequest(`${BASE}/${uid}`, {
    method: 'DELETE',
    schema: z.strictObject({}),
  })
}
