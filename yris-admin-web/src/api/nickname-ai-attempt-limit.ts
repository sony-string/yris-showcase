import { queryOptions } from '@tanstack/react-query'
import { apiRequest } from '@/lib/fetch-client'
import { nicknameAiAttemptLimitSchema } from '@/schemas/nickname-ai-attempt-limit'
import type { NicknameAiAttemptLimitUpdate } from '@/schemas/nickname-ai-attempt-limit'

/**
 * 닉네임 거절 시도 한도 API (짝: `schemas/nickname-ai-attempt-limit.ts`).
 *
 * 조회와 변경이 같은 경로이고 응답도 같은 모양이다 — 변경 응답을 그대로 이 키의 캐시에 앉힌다. 기준값
 * 캐시(`nickname-ai-thresholds`)와 키가 갈려 한쪽 저장이 다른 쪽을 건드리지 않는다.
 */

const NICKNAME_AI_ATTEMPT_LIMIT_PATH = '/v1/nickname-ai/attempt-limit'

export function fetchNicknameAiAttemptLimit(signal?: AbortSignal) {
  return apiRequest(NICKNAME_AI_ATTEMPT_LIMIT_PATH, {
    schema: nicknameAiAttemptLimitSchema,
    signal,
  })
}

export function nicknameAiAttemptLimitQueryOptions() {
  return queryOptions({
    queryKey: ['nickname-ai-attempt-limit'] as const,
    queryFn: ({ signal }) => fetchNicknameAiAttemptLimit(signal),
    /**
     * 들어올 때마다 다시 받는다 — 다른 어드민이 그사이 바꿨을 수 있다. 캐시를 그대로 보이면 확인 창의
     * 「바꾸기 전」이 서버 값과 어긋난다(기준값과 같은 규칙).
     */
    staleTime: 0,
  })
}

/** 두 칸을 한 번에 바꾼다 — 응답은 서버가 저장한 뒤의 조회 모양이다. */
export function saveNicknameAiAttemptLimit(body: NicknameAiAttemptLimitUpdate) {
  return apiRequest(NICKNAME_AI_ATTEMPT_LIMIT_PATH, {
    method: 'PUT',
    body,
    schema: nicknameAiAttemptLimitSchema,
  })
}
