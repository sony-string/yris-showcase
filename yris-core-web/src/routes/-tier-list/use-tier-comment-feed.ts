import { useCallback, useState } from 'react'
import { useQueryClient } from '@tanstack/react-query'
import { tierBoardKey } from '@/api/tier-list'
import type { TierBoardSnapshot, TierCommentEvent } from '@/schemas/tier-list'
import { bumpReplyCount, type TierCommentsData } from './tier-comments'

/**
 * 실시간 `comment` 이벤트를 댓글 화면 값으로 바꾼다(SPEC-FDH-392-social-web §2 「새 댓글」) — 댓글 수 +1, 최상위면
 * 새 댓글 대기에 넣고, 답글이면 목록에 있는 부모의 답글 수를 올린다. 로그인 범위가 갈린 캐시를 모두 고친다.
 */
export function useTierCommentFeed(boardId: string) {
  const queryClient = useQueryClient()
  const [unseen, setUnseen] = useState<ReadonlySet<number>>(() => new Set())

  const handleCommentEvent = useCallback(
    (event: TierCommentEvent) => {
      queryClient.setQueryData<TierBoardSnapshot>(
        tierBoardKey(boardId),
        (current) =>
          current && { ...current, commentCount: current.commentCount + 1 },
      )
      const { parentId } = event
      if (parentId === null) {
        setUnseen((previous) => new Set(previous).add(event.id))
        return
      }
      queryClient.setQueriesData<TierCommentsData>(
        { queryKey: ['tier-comments', boardId] },
        (data) => data && bumpReplyCount(data, parentId),
      )
    },
    [boardId, queryClient],
  )

  const clearUnseen = useCallback(() => setUnseen(new Set()), [])

  return { unseen, handleCommentEvent, clearUnseen }
}

export type TierCommentFeed = ReturnType<typeof useTierCommentFeed>
