import { queryOptions } from '@tanstack/react-query'
import { apiRequest } from '@/lib/fetch-client'
import { nicknameAiThresholdsSchema } from '@/schemas/nickname-ai-thresholds'
import type { NicknameAiThresholdsUpdate } from '@/schemas/nickname-ai-thresholds'

/**
 * 닉네임 AI 판정 기준값 API (짝: `schemas/nickname-ai-thresholds.ts`).
 *
 * 조회와 변경이 같은 경로이고 응답도 같은 모양이다 — 변경 응답을 그대로 조회 캐시에 앉힌다.
 */

const NICKNAME_AI_THRESHOLDS_PATH = '/v1/nickname-ai/thresholds'

export function fetchNicknameAiThresholds(signal?: AbortSignal) {
  return apiRequest(NICKNAME_AI_THRESHOLDS_PATH, {
    schema: nicknameAiThresholdsSchema,
    signal,
  })
}

export function nicknameAiThresholdsQueryOptions() {
  return queryOptions({
    queryKey: ['nickname-ai-thresholds'] as const,
    queryFn: ({ signal }) => fetchNicknameAiThresholds(signal),
    /**
     * 들어올 때마다 다시 받는다. 다른 어드민이 그사이 바꿨을 수 있다 — 60초 캐시를 그대로 보이면 확인
     * 창의 「바꾸기 전」 값이 서버 값과 어긋난다.
     */
    staleTime: 0,
  })
}

/** 세 기준값을 한 번에 바꾼다 — 응답은 서버가 저장한 뒤의 조회 모양이다. */
export function saveNicknameAiThresholds(body: NicknameAiThresholdsUpdate) {
  return apiRequest(NICKNAME_AI_THRESHOLDS_PATH, {
    method: 'PUT',
    body,
    schema: nicknameAiThresholdsSchema,
  })
}
