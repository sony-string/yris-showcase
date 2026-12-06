import { useMutation, useQueryClient } from '@tanstack/react-query'
import {
  deleteEventComment,
  eventCommentsKeyPrefix,
  postEventComment,
  reportEventComment,
} from '@/api/event-comments'
import type { EventCommentKey } from '@/api/event-comments'
import type { AuthScope } from '@/api/anime'
import { isApiError } from '@/lib/api-client'
import { useAuthStore } from '@/stores/auth-store'

/** 지금 보는 사람의 스코프 — 세션이 확정되고 토큰이 있으면 회원이다. */
export function useCommentAuthScope(): AuthScope {
  return useAuthStore((state) =>
    state.isSessionResolved && state.accessToken !== null ? 'member' : 'anon',
  )
}

/** 부팅 세션이 확정됐나 — 확정 전에 목록을 부르면 회원이 비회원 목록(`mine` 없음)을 받고 한 번 더 부른다. */
export function useIsCommentSessionResolved(): boolean {
  return useAuthStore((state) => state.isSessionResolved)
}

/** 없거나 이미 가려진 댓글(404)인가. */
export function isEventCommentGone(error: unknown): boolean {
  return isApiError(error) && error.status === 404
}

/**
 * 이벤트 공용 댓글 쓰기·지우기·신고 — 쿠루미 훈수 댓글 훅(`-event-kurumi/use-kurumi-comments.ts`)과 같은 규칙이다.
 * 쓰면 목록을 다시 읽고, 지우거나 신고로 가려졌거나 이미 없는 댓글이면 목록을 다시 읽어 화면에서 걷는다. 두 스코프의
 * 목록을 함께 덮는다 — 쓰고 지운 결과는 어느 스코프로 보든 같아야 한다.
 */
export function useEventCommentMutations(eventKey: EventCommentKey) {
  const queryClient = useQueryClient()
  const refresh = () =>
    queryClient.invalidateQueries({
      queryKey: eventCommentsKeyPrefix(eventKey),
    })
  const post = useMutation({
    mutationFn: postEventComment,
    onSuccess: () => refresh(),
  })
  const remove = useMutation({
    mutationFn: deleteEventComment,
    onSettled: (_data, error) => {
      if (error === null || isEventCommentGone(error)) void refresh()
    },
  })
  const report = useMutation({
    mutationFn: reportEventComment,
    onSettled: (data, error) => {
      if (data?.hidden === true || isEventCommentGone(error)) void refresh()
    },
  })
  return { post, remove, report }
}
