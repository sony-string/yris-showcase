import { useCallback, useState } from 'react'
import { createFileRoute } from '@tanstack/react-router'
import { useInfiniteQuery } from '@tanstack/react-query'
import { z } from 'zod'
import {
  deleteTierBoard,
  renameTierBoardToDefault,
  tierBoardsQueryOptions,
} from '@/api/tier-list'
import { AreaError } from '@/components/AreaError'
import { useConfirm } from '@/components/confirm/use-confirm'
import type { TierBoard } from '@/schemas/tier-list'
import { Banner, TableCard } from './-cowatch-titles/ui'
import { BoardTable } from './-tier-list/BoardTable'
import { BoardTitleDialog } from './-tier-list/BoardTitleDialog'
import {
  TIER_MESSAGES,
  boardDeletedText,
  defaultTitleConfirm,
  deleteBoardConfirm,
  renamedText,
} from './-tier-list/messages'
import { TierListHeader } from './-tier-list/TierListHeader'
import { LoadMoreButton, SearchField } from './-tier-list/ui'
import { useRowCommands } from './-tier-list/use-row-commands'

const boardsSearchSchema = z.object({
  q: z.string().trim().min(1).max(100).optional().catch(undefined),
})

/**
 * 티어리스트 설정 › 티어표(SPEC-FDH-392-admin-web §2 티어표 탭) — 부적절한 제목을 사후 검수로 고치거나 티어표를 지운다.
 *
 * 검색은 서버 조건이다(제목 부분 일치 또는 공개 식별자 정확 일치, 주소가 원천). 최신순 50개씩 「더 보기」로 붙인다.
 * 제목 바꾸기와 삭제는 보고 있는 티어표에 밀어 보내지 않는다 — 다시 열 때 보인다(LD-9·LD-18).
 */
export const Route = createFileRoute('/contents/tier-list/boards')({
  validateSearch: boardsSearchSchema,
  component: TierBoardsPage,
})

function TierBoardsPage() {
  const search = Route.useSearch()
  const navigate = Route.useNavigate()
  const confirm = useConfirm()
  const list = useInfiniteQuery(tierBoardsQueryOptions({ q: search.q }))
  const commands = useRowCommands<string>()
  const [editing, setEditing] = useState<TierBoard | null>(null)
  const [result, setResult] = useState<string | null>(null)

  const boards = [
    ...new Map(
      (list.data?.pages ?? [])
        .flatMap((page) => page.boards)
        .map((board) => [board.boardId, board]),
    ).values(),
  ]

  const handleQueryChange = useCallback(
    (q: string | undefined) =>
      void navigate({ search: (prev) => ({ ...prev, q }), replace: true }),
    [navigate],
  )

  async function handleDefaultTitle(board: TierBoard) {
    if (!(await confirm(defaultTitleConfirm(board.title)))) return
    setResult(null)
    await commands.run(board.boardId, async () => {
      const updated = await renameTierBoardToDefault(board.boardId)
      setResult(renamedText(board.title, updated.title))
    })
  }

  async function handleDelete(board: TierBoard) {
    if (!(await confirm(deleteBoardConfirm(board.title)))) return
    setResult(null)
    await commands.run(board.boardId, async () => {
      await deleteTierBoard(board.boardId)
      setResult(boardDeletedText(board.title))
    })
  }

  return (
    <section className="flex flex-col gap-5">
      <TierListHeader description={TIER_MESSAGES.boardsDescription} />

      <SearchField
        label="티어표 검색"
        placeholder="제목이나 티어표 식별자(t_…)로 찾기"
        value={search.q}
        onChange={handleQueryChange}
      />

      {commands.notice !== null && (
        <Banner tone="error" title={commands.notice} role="alert" />
      )}
      {result !== null && <Banner tone="ok" title={result} role="status" />}

      {list.data === undefined ? (
        list.isError ? (
          <div className="bg-surface rounded-[12px]">
            <AreaError area="티어표 목록" onRetry={() => void list.refetch()} />
          </div>
        ) : (
          <p className="text-secondary py-16 text-center text-[13px]">
            {TIER_MESSAGES.loading}
          </p>
        )
      ) : boards.length === 0 ? (
        <p
          role="status"
          className="bg-surface text-secondary rounded-[12px] px-6 py-12 text-center text-[13px]"
        >
          {TIER_MESSAGES.boardsEmpty}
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
          <BoardTable
            boards={boards}
            busyIds={commands.busyIds}
            onDefaultTitle={(board) => void handleDefaultTitle(board)}
            onInputTitle={(board) => {
              setResult(null)
              setEditing(board)
            }}
            onDelete={(board) => void handleDelete(board)}
          />
        </TableCard>
      )}

      {editing !== null && (
        <BoardTitleDialog
          board={editing}
          onClose={() => setEditing(null)}
          onRenamed={(from, to) => setResult(renamedText(from, to))}
        />
      )}
    </section>
  )
}
