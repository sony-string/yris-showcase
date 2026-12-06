import { useEffect, useRef, useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { revealPageQueryOptions } from '@/api/name-reveals'
import { useConfirm } from '@/components/confirm/use-confirm'
import { PAGE_SIZE } from '@/lib/pagination'
import { workspaceTabLabel } from '@/lib/workspace-tabs'
import type { RevealGroupSummary } from '@/schemas/name-reveals'
import { RevealFilters } from './RevealFilters'
import { RevealSavedNotice } from './RevealSavedNotice'
import { RevealTable } from './RevealTable'
import type { RowNotice } from './RevealTable'
import { RevertDialog } from './RevertDialog'
import { REVEAL_MESSAGES } from './messages'
import type { RevealSearch } from './search-schema'

const SECTION_TITLE = workspaceTabLabel('/anime/$animeId/reveals')

interface RevealsPageProps {
  animeId: number
  search: RevealSearch
  onSearchChange: (next: Partial<RevealSearch>, replace: boolean) => void
}

/**
 * 공개 회차 탭 — 종류 전환·검색·목록·저장 안내를 배치한다.
 *
 * 열린 수정 칸은 화면 상태다. 어느 주소(종류·검색어·쪽)에서 연 칸인지 함께 들어, 주소가 바뀌면 — 뒤로
 * 가기로 바뀌어도 — 그 칸은 저절로 닫힌다. 입력이 있는 칸을 닫는 조작은 먼저 묻는다.
 */
export function RevealsPage({
  animeId,
  search,
  onSearchChange,
}: RevealsPageProps) {
  const list = useQuery(revealPageQueryOptions(animeId, search))
  const confirm = useConfirm()
  const searchKey = `${search.kind}|${search.q}|${search.page}`
  const [open, setOpen] = useState<{ key: string; groupRef: string } | null>(
    null,
  )
  const dirty = useRef(false)
  const [savedRevisit, setSavedRevisit] = useState<number | null>(null)
  const [rowNotice, setRowNotice] = useState<RowNotice | null>(null)
  const [revertTarget, setRevertTarget] = useState<RevealGroupSummary | null>(
    null,
  )

  const totalCount = list.data?.page.totalCount ?? 0
  const lastPage = Math.max(1, Math.ceil(totalCount / PAGE_SIZE))
  const isOutOfRange =
    list.data !== undefined && !list.isPlaceholderData && search.page > lastPage

  useEffect(() => {
    if (isOutOfRange) onSearchChange({ page: lastPage }, true)
  }, [isOutOfRange, lastPage, onSearchChange])

  /** 입력이 있는 수정 칸을 닫아도 되는가 — 없으면 묻지 않는다. */
  async function confirmDiscard() {
    if (!dirty.current) return true
    return confirm({
      title: REVEAL_MESSAGES.discardConfirm,
      confirmLabel: REVEAL_MESSAGES.discardAccept,
      cancelLabel: REVEAL_MESSAGES.discardKeep,
    })
  }

  function leaveCurrentView() {
    dirty.current = false
    setOpen(null)
    setSavedRevisit(null)
    setRowNotice(null)
  }

  async function handleFilterChange(
    next: Partial<Pick<RevealSearch, 'kind' | 'q'>>,
  ) {
    if (!(await confirmDiscard())) return
    leaveCurrentView()
    onSearchChange({ ...next, page: 1 }, true)
  }

  async function handlePageChange(page: number) {
    if (!(await confirmDiscard())) return
    leaveCurrentView()
    onSearchChange({ page }, false)
  }

  /** 닫기(취소)는 묻지 않는다 — 버리겠다는 조작 그 자체다. 다른 줄을 여는 것만 묻는다. */
  async function handleOpen(groupRef: string | null) {
    if (groupRef !== null && !(await confirmDiscard())) return
    dirty.current = false
    setRowNotice(null)
    setOpen(groupRef === null ? null : { key: searchKey, groupRef })
  }

  function handleSaved(adminEdited: number) {
    dirty.current = false
    setOpen(null)
    setSavedRevisit(adminEdited)
  }

  function handleGone(notice: RowNotice) {
    dirty.current = false
    setOpen(null)
    setRowNotice(notice)
  }

  return (
    <section aria-label={SECTION_TITLE} className="flex flex-col gap-4">
      <div className="flex flex-col gap-1">
        <h2 className="text-primary text-[22px] font-bold">{SECTION_TITLE}</h2>
        <p className="text-secondary text-[13px]">
          {REVEAL_MESSAGES.description}
        </p>
      </div>

      <RevealFilters
        search={search}
        kindCounts={list.data?.kindCounts}
        onChange={(next) => {
          void handleFilterChange(next)
        }}
      />

      {savedRevisit !== null && (
        <RevealSavedNotice animeId={animeId} adminEdited={savedRevisit} />
      )}

      <RevealTable
        animeId={animeId}
        search={search}
        list={list}
        openGroupRef={open?.key === searchKey ? open.groupRef : null}
        rowNotice={rowNotice}
        onOpen={(groupRef) => {
          void handleOpen(groupRef)
        }}
        onDirtyChange={(next) => {
          dirty.current = next
        }}
        onSaved={handleSaved}
        onGone={handleGone}
        onRevert={setRevertTarget}
        onPageChange={(page) => {
          void handlePageChange(page)
        }}
      />

      {revertTarget && (
        <RevertDialog
          animeId={animeId}
          group={revertTarget}
          onClose={() => setRevertTarget(null)}
          onRejected={(notice) => {
            setRevertTarget(null)
            setRowNotice(notice)
          }}
        />
      )}
    </section>
  )
}
