import { useInfiniteQuery, useQueryClient } from '@tanstack/react-query'
import { tierBoardKey, tierCommentsInfiniteQueryOptions } from '@/api/tier-list'
import type { TierBoardSnapshot } from '@/schemas/tier-list'
import { useAuthStore } from '@/stores/auth-store'
import type { TierCommentsData } from './tier-comments'
import { useIsSignedIn } from './tier-identity'

/**
 * 댓글 쪽 조회 — 세션이 확정된 뒤에 받는다(로그인 여부가 `mine`을 바꾼다). 캐시 고치기(`patch`)와 댓글 수
 * 고치기(`shiftCount`)를 같이 준다.
 */
export function useTierComments(boardId: string) {
  const queryClient = useQueryClient()
  const isResolved = useAuthStore((state) => state.isSessionResolved)
  const authScope = useIsSignedIn() ? 'member' : 'anon'
  const options = tierCommentsInfiniteQueryOptions(boardId, authScope)
  const query = useInfiniteQuery({ ...options, enabled: isResolved })

  function patch(update: (data: TierCommentsData) => TierCommentsData) {
    queryClient.setQueryData<TierCommentsData>(
      options.queryKey,
      (data) => data && update(data),
    )
  }

  function shiftCount(delta: number) {
    queryClient.setQueryData<TierBoardSnapshot>(
      tierBoardKey(boardId),
      (current) =>
        current && {
          ...current,
          commentCount: Math.max(0, current.commentCount + delta),
        },
    )
  }

  function reload() {
    void queryClient.resetQueries({ queryKey: options.queryKey, exact: true })
  }

  return { query, patch, shiftCount, reload }
}
