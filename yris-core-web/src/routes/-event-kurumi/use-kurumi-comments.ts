import { useMutation, useQueryClient } from '@tanstack/react-query'
import {
  deleteEventKurumiComment,
  postEventKurumiComment,
  reportEventKurumiComment,
} from '@/api/event-kurumi'
import { isApiError } from '@/lib/api-client'
import { useAuthStore } from '@/stores/auth-store'
import type { AuthScope } from '@/api/anime'

/** 두 스코프의 목록을 함께 덮는 접두 — 쓰고 지운 결과는 어느 스코프로 보든 같아야 한다. */
const COMMENTS_KEY_PREFIX = ['event-kurumi', 'comments'] as const

/** 지금 보는 사람의 스코프 — 세션이 확정되고 토큰이 있으면 회원이다. */
export function useKurumiAuthScope(): AuthScope {
  return useAuthStore((state) =>
    state.isSessionResolved && state.accessToken !== null ? 'member' : 'anon',
  )
}

/**
 * 부팅 세션이 확정됐나 — 확정 전에 목록을 부르면 회원이 비회원 목록(`mine` 없음)을 받고 확정 뒤 한 번 더
 * 부른다. 결과 화면 안에서 목록을 그리므로 라우트에서 기다리지 않고 목록 요청만 확정 뒤로 미룬다.
 */
export function useIsKurumiSessionResolved(): boolean {
  return useAuthStore((state) => state.isSessionResolved)
}

/** 없거나 이미 가려진 댓글(404)인가. */
export function isKurumiCommentGone(error: unknown): boolean {
  return isApiError(error) && error.status === 404
}

/** 댓글 쓰기 — 성공하면 목록을 다시 읽어 새 댓글이 맨 위에 온다. */
export function usePostKurumiComment() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: postEventKurumiComment,
    onSuccess: () =>
      queryClient.invalidateQueries({ queryKey: COMMENTS_KEY_PREFIX }),
  })
}

/** 본인 댓글 지우기 — 이미 없는 댓글(404)이어도 목록을 다시 읽어 화면에서 걷는다. */
export function useDeleteKurumiComment() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: deleteEventKurumiComment,
    onSettled: (_data, error) => {
      if (error === null || isKurumiCommentGone(error)) {
        void queryClient.invalidateQueries({ queryKey: COMMENTS_KEY_PREFIX })
      }
    },
  })
}

/** 신고 — 가려졌거나(hidden) 이미 없는 댓글이면 목록을 다시 읽어 화면에서 걷는다. */
export function useReportKurumiComment() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: reportEventKurumiComment,
    onSettled: (data, error) => {
      if (data?.hidden === true || isKurumiCommentGone(error)) {
        void queryClient.invalidateQueries({ queryKey: COMMENTS_KEY_PREFIX })
      }
    },
  })
}
