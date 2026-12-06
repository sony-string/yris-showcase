import { infiniteQueryOptions, queryOptions } from '@tanstack/react-query'
import { apiRequest } from '@/lib/api-client'
import { visitorIdHeaders } from '@/lib/visitor-id'
import {
  eventCommentDeletedSchema,
  eventCommentPageSchema,
  eventCommentReportResultSchema,
  eventCommentSchema,
  kurumiMarketSchema,
  type EventCommentResultInput,
} from '@/schemas/event-kurumi'
import type { AuthScope } from '@/api/anime'

/**
 * 쿠루미 이벤트 훈수 댓글 소비부 — 짝: `schemas/event-kurumi.ts`, 목: `mocks/event-kurumi.ts`.
 *
 * 회원·비회원이 같은 경로를 부른다. AT가 있으면 `Authorization`이 실려 회원이 되고(`auth: true`는
 * 토큰이 없으면 헤더를 붙이지 않는다), 없으면 방문자 번호(쿠키 · `X-Yris-Visitor-Id`)로 비회원이 된다.
 * 쓰기·신고는 같은 사람을 가려야 해서(30초 1개 · 1인 1회 신고) 쿠키와 함께 번호 사본을 헤더로도 싣는다 —
 * 가이드 요청 비회원 흐름과 같은 출처(`lib/visitor-id.ts`)다. 번호가 아예 없으면 core-api가 새로 정해
 * 응답 헤더로 준다(번호 없음 400은 없다). 예전 번호 넘겨받기(`withVisitorHandover`)는 가이드 요청
 * 전용이라 쓰지 않는다.
 *
 * 쓰기·신고에 실린 토큰이 무효면 401 `unauthenticated`이고 공용 래퍼가 재발급 뒤 1회 다시 보낸다.
 * 목록은 무효 토큰을 비회원으로 본다(`mine`이 모두 false).
 */

const COMMENTS_PATH = '/v1/events/kurumi/comments'

/** 한 쪽 크기 — 계약 기본값과 같다. */
export const EVENT_COMMENTS_PAGE_SIZE = 20

/**
 * 목록 queryKey — 인증 스코프로 가른다. `mine`이 스코프마다 달라서, 로그인·로그아웃 뒤 이전
 * 스코프의 목록을 그대로 쓰면 지울 수 없는 댓글에 삭제 버튼이 남는다.
 */
export function eventKurumiCommentsQueryKey(authScope: AuthScope) {
  return ['event-kurumi', 'comments', authScope] as const
}

export async function fetchEventKurumiComments(cursor: string | null) {
  const searchParams: Record<string, string> = {
    limit: String(EVENT_COMMENTS_PAGE_SIZE),
  }
  if (cursor !== null) searchParams.cursor = cursor
  const body = await apiRequest(COMMENTS_PATH, { auth: true, searchParams })
  return eventCommentPageSchema.parse(body)
}

export function eventKurumiCommentsQueryOptions(authScope: AuthScope) {
  return infiniteQueryOptions({
    queryKey: eventKurumiCommentsQueryKey(authScope),
    queryFn: ({ pageParam }) => fetchEventKurumiComments(pageParam),
    initialPageParam: null as string | null,
    getNextPageParam: (lastPage) => lastPage.nextCursor,
    retry: false,
  })
}

/**
 * 댓글 쓰기 — 회원은 `guestName`을 싣지 않는다(서버도 무시한다). 게임 결과는 쓴 화면에 내 결과가 있을 때만
 * 싣는다(친구 결과 화면에서는 빠진다).
 */
export async function postEventKurumiComment(params: {
  content: string
  guestName: string | null
  result: EventCommentResultInput | null
}) {
  const body = await apiRequest(COMMENTS_PATH, {
    method: 'POST',
    auth: true,
    headers: visitorIdHeaders(),
    body: {
      content: params.content,
      ...(params.guestName !== null && { guestName: params.guestName }),
      ...(params.result !== null && { result: params.result }),
    },
  })
  return eventCommentSchema.parse(body)
}

/** 본인 댓글 지우기 — 회원만. */
export async function deleteEventKurumiComment(commentId: number) {
  const body = await apiRequest(`${COMMENTS_PATH}/${commentId}`, {
    method: 'DELETE',
    auth: true,
  })
  return eventCommentDeletedSchema.parse(body)
}

/** 신고 — 누구나. 같은 사람이 다시 신고해도 200이고 아무것도 바뀌지 않는다. */
export async function reportEventKurumiComment(commentId: number) {
  const body = await apiRequest(`${COMMENTS_PATH}/${commentId}/reports`, {
    method: 'POST',
    auth: true,
    headers: visitorIdHeaders(),
  })
  return eventCommentReportResultSchema.parse(body)
}

/**
 * 「오늘의 시장」 — 성향 테스트 첫 화면의 코스피·코스닥. 서버가 1분씩 들고 있는 값이라 그만큼만 새 값으로
 * 본다. 실패하면 다시 시도하지 않는다 — 화면은 숫자 없이 고정 문구로 곧바로 넘어가고, 시작 버튼은 기다리지
 * 않는다.
 */
export function eventKurumiMarketQueryOptions() {
  return queryOptions({
    queryKey: ['event-kurumi', 'market'] as const,
    queryFn: async () =>
      kurumiMarketSchema.parse(await apiRequest('/v1/events/kurumi/market')),
    staleTime: 60_000,
    retry: false,
  })
}
