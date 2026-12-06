import { infiniteQueryOptions } from '@tanstack/react-query'
import { apiRequest } from '@/lib/api-client'
import { visitorIdHeaders } from '@/lib/visitor-id'
import {
  eventCommentDeletedSchema,
  eventCommentPageSchema,
  eventCommentReportResultSchema,
  eventCommentSchema,
} from '@/schemas/event-kurumi'
import type { AuthScope } from '@/api/anime'

/**
 * 이벤트 공용 댓글 소비부 — `/v1/events/{eventKey}/comments`. 목: `mocks/event-comments.ts`.
 *
 * 쿠루미 훈수 댓글(`api/event-kurumi.ts`)과 같은 계약을 이벤트 이름으로 나눈 것이라 응답 모양(댓글·쪽·지움·신고)은
 * 같은 스키마로 읽는다. 회원·비회원 구분, 방문자 번호 헤더, 무효 토큰 401 재발급도 쿠루미와 같다. 서버가 아는 이벤트
 * 이름만 부른다(`EventCommentKey`) — 모르는 이름은 404다.
 */
export type EventCommentKey = 'hero-rank'

/** 한 쪽 크기 — 계약 기본값과 같다. */
const PAGE_SIZE = 20

function commentsPath(eventKey: EventCommentKey): string {
  return `/v1/events/${eventKey}/comments`
}

/** 쓴 사람의 게임 결과 — 게임 이름은 그 이벤트가 정한다. 서버는 글자 종류와 길이만 본다. */
export interface EventCommentResult {
  game: string
  code: string
}

/** 목록 queryKey 앞부분 — 이벤트마다, 그 안에서 인증 스코프로 가른다(스코프마다 `mine`이 다르다). */
export function eventCommentsKeyPrefix(eventKey: EventCommentKey) {
  return ['event-comments', eventKey] as const
}

export function eventCommentsQueryOptions(
  eventKey: EventCommentKey,
  authScope: AuthScope,
) {
  return infiniteQueryOptions({
    queryKey: [...eventCommentsKeyPrefix(eventKey), authScope] as const,
    queryFn: async ({ pageParam }) => {
      const searchParams: Record<string, string> = { limit: String(PAGE_SIZE) }
      if (pageParam !== null) searchParams.cursor = pageParam
      const body = await apiRequest(commentsPath(eventKey), {
        auth: true,
        searchParams,
      })
      return eventCommentPageSchema.parse(body)
    },
    initialPageParam: null as string | null,
    getNextPageParam: (lastPage) => lastPage.nextCursor,
    retry: false,
  })
}

/** 댓글 쓰기 — 회원은 `guestName`을 싣지 않는다(서버도 무시한다). 결과는 쓴 화면에 내 결과가 있을 때만 싣는다. */
export async function postEventComment(params: {
  eventKey: EventCommentKey
  content: string
  guestName: string | null
  result: EventCommentResult | null
}) {
  const body = await apiRequest(commentsPath(params.eventKey), {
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
export async function deleteEventComment(params: {
  eventKey: EventCommentKey
  commentId: number
}) {
  const body = await apiRequest(
    `${commentsPath(params.eventKey)}/${params.commentId}`,
    { method: 'DELETE', auth: true },
  )
  return eventCommentDeletedSchema.parse(body)
}

/** 신고 — 누구나. 같은 사람이 다시 신고해도 200이고 아무것도 바뀌지 않는다. */
export async function reportEventComment(params: {
  eventKey: EventCommentKey
  commentId: number
}) {
  const body = await apiRequest(
    `${commentsPath(params.eventKey)}/${params.commentId}/reports`,
    { method: 'POST', auth: true, headers: visitorIdHeaders() },
  )
  return eventCommentReportResultSchema.parse(body)
}
