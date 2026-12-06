import { queryOptions } from '@tanstack/react-query'
import { apiRequest } from '@/lib/api-client'
import {
  recallQuotaSchema,
  recallSnapshotSchema,
  type RecallMessageRequest,
  type RecallSnapshot,
} from '@/schemas/episode-recall'

/**
 * 회차 추론 (SPEC-FDH-112-web §3.3 · ARCH-FDH-112 §5 · 짝: `schemas/episode-recall.ts`).
 *
 * 주소는 core-api와 **같은 호스트의 경로**다(LD-11) — `API_BASE_URL` 그대로이고 ALB가
 * `/v1/episode-recall/*`를 chatbot-api로 보낸다. 로컬 dev 프록시도 같은 접두를 따로 넘긴다.
 *
 * 전송·조회는 TanStack Query가 아니다: 조회 루프는 순번·상태 순위·복구 정보와 얽혀 있어
 * `useRecallChat` 안의 반복이 소유한다(§3.3). 한도만 서버 상태 캐시로 둔다.
 */

export async function postRecallMessage(
  chatId: string,
  body: RecallMessageRequest,
  signal?: AbortSignal,
): Promise<RecallSnapshot> {
  return recallSnapshotSchema.parse(
    await apiRequest(`/v1/episode-recall/chats/${chatId}/messages`, {
      method: 'POST',
      auth: true,
      body,
      signal,
    }),
  )
}

export async function fetchRecallChat(
  chatId: string,
  signal?: AbortSignal,
): Promise<RecallSnapshot> {
  return recallSnapshotSchema.parse(
    await apiRequest(`/v1/episode-recall/chats/${chatId}`, {
      auth: true,
      signal,
    }),
  )
}

export const recallQuotaQueryKey = ['episode-recall', 'quota'] as const

/**
 * 남은 대화 — 로그인 사용자가 패널을 열었을 때만 조회한다(호출부의 `enabled`). 값은 스냅샷의
 * `quota`가 덮어쓰고 따로 재조회하지 않는다(ARCH §5 소비 관점) — 그래서 `staleTime` 0이어도
 * 패널을 열 때 한 번뿐이다.
 */
export function recallQuotaQueryOptions() {
  return queryOptions({
    queryKey: recallQuotaQueryKey,
    queryFn: async () =>
      recallQuotaSchema.parse(
        await apiRequest('/v1/episode-recall/quota', { auth: true }),
      ),
    staleTime: 0,
    // 창 포커스로 다시 묻지 않는다 — 갱신 원천은 스냅샷과 충전 시각 도래(§2.3 5) 둘뿐이다.
    refetchOnWindowFocus: false,
    // 실패하면 게이지를 숨기고 입력은 막지 않는다(§2.3 7) — 재시도로 게이지를 늦게 띄우지 않는다.
    retry: false,
  })
}
