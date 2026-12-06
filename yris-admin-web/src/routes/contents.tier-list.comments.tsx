import { useCallback } from 'react'
import { createFileRoute } from '@tanstack/react-router'
import { useInfiniteQuery } from '@tanstack/react-query'
import { z } from 'zod'
import { deleteTierComment, tierCommentsQueryOptions } from '@/api/tier-list'
import { AreaError } from '@/components/AreaError'
import { useConfirm } from '@/components/confirm/use-confirm'
import { TIER_COMMENT_STATUSES } from '@/schemas/tier-list'
import type { TierComment } from '@/schemas/tier-list'
import { Banner, TableCard } from './-cowatch-titles/ui'
import { CommentTable } from './-tier-list/CommentTable'
import { DELETE_COMMENT_CONFIRM, TIER_MESSAGES } from './-tier-list/messages'
import { TierListHeader } from './-tier-list/TierListHeader'
import { LoadMoreButton, SearchField } from './-tier-list/ui'
import { useRowCommands } from './-tier-list/use-row-commands'

const commentsSearchSchema = z.object({
  status: z.enum(TIER_COMMENT_STATUSES).optional().catch(undefined),
  q: z.string().trim().min(1).max(100).optional().catch(undefined),
})

/**
 * 티어리스트 설정 › 댓글(시안 AdminComments, SPEC-FDH-392-admin-web §2 댓글 탭).
 *
 * 검색·상태는 서버 조건이다(주소가 원천). 최신순 50개씩 「더 보기」로 붙이고, 쪽 사이에 새 댓글이 끼어
 * 같은 댓글이 두 번 오면 한 번만 그린다. 관리자 삭제는 보고 있는 티어표에 밀어 보내지 않는다(LD-9).
 */
export const Route = createFileRoute('/contents/tier-list/comments')({
  validateSearch: commentsSearchSchema,
  component: TierCommentsPage,
})

function TierCommentsPage() {
  const search = Route.useSearch()
  const navigate = Route.useNavigate()
  const confirm = useConfirm()
  const list = useInfiniteQuery(
    tierCommentsQueryOptions({ q: search.q, status: search.status }),
  )
  const commands = useRowCommands()

  const comments = [
    ...new Map(
      (list.data?.pages ?? [])
        .flatMap((page) => page.comments)
        .map((comment) => [comment.id, comment]),
    ).values(),
  ]

  const handleQueryChange = useCallback(
    (q: string | undefined) =>
      void navigate({ search: (prev) => ({ ...prev, q }), replace: true }),
    [navigate],
  )

  async function handleDelete(comment: TierComment) {
    if (await confirm(DELETE_COMMENT_CONFIRM)) {
      await commands.run(comment.id, () => deleteTierComment(comment.id))
    }
  }

  return (
    <section className="flex flex-col gap-5">
      <TierListHeader description={TIER_MESSAGES.commentsDescription} />

      <div className="flex flex-wrap items-center gap-3">
        <SearchField
          label="댓글 검색"
          placeholder="댓글 내용·작성자로 찾기"
          value={search.q}
          onChange={handleQueryChange}
        />
        <label className="text-secondary flex items-center gap-2 text-[12px]">
          상태
          <select
            value={search.status ?? ''}
            onChange={(event) =>
              void navigate({
                search: (prev) => ({
                  ...prev,
                  status: TIER_COMMENT_STATUSES.find(
                    (status) => status === event.target.value,
                  ),
                }),
              })
            }
            className="border-border bg-surface text-primary h-[39px] rounded-[10px] border px-3 text-[12px] font-medium"
          >
            <option value="">전체</option>
            <option value="VISIBLE">게시 중</option>
            <option value="DELETED">삭제됨</option>
          </select>
        </label>
      </div>

      {commands.notice !== null && (
        <Banner tone="error" title={commands.notice} role="alert" />
      )}

      {list.data === undefined ? (
        list.isError ? (
          <div className="bg-surface rounded-[12px]">
            <AreaError area="댓글 목록" onRetry={() => void list.refetch()} />
          </div>
        ) : (
          <p className="text-secondary py-16 text-center text-[13px]">
            {TIER_MESSAGES.loading}
          </p>
        )
      ) : comments.length === 0 ? (
        <p
          role="status"
          className="bg-surface text-secondary rounded-[12px] px-6 py-12 text-center text-[13px]"
        >
          {TIER_MESSAGES.commentsEmpty}
        </p>
      ) : (
        <TableCard
          foot={
            list.hasNextPage ? (
              <LoadMoreButton
                isFetching={list.isFetchingNextPage}
                onClick={() => void list.fetchNextPage()}
              />
            ) : undefined
          }
        >
          <CommentTable
            comments={comments}
            busyIds={commands.busyIds}
            onDelete={(comment) => void handleDelete(comment)}
          />
        </TableCard>
      )}
    </section>
  )
}
