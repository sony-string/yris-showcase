import type { UseQueryResult } from '@tanstack/react-query'
import { MetadataPagination } from '@/components/anime-metadata/MetadataPagination'
import type { RevealGroupSummary, RevealPage } from '@/schemas/name-reveals'
import { RevealRow } from './RevealRow'
import { ListError, ListMessage, TableCard } from './RevealListState'
import { REVEAL_MESSAGES, formatCountLine } from './messages'
import type { RevealSearch } from './search-schema'

/** 수정 칸이 닫히며 그 줄 자리에 남기는 안내 — 묶음이 사라졌으면 표 머리에 선다. */
export interface RowNotice {
  groupRef: string
  message: string
}

interface RevealTableProps {
  animeId: number
  search: RevealSearch
  list: UseQueryResult<RevealPage>
  openGroupRef: string | null
  rowNotice: RowNotice | null
  onOpen: (groupRef: string | null) => void
  onDirtyChange: (dirty: boolean) => void
  onSaved: (adminEdited: number) => void
  onGone: (notice: RowNotice) => void
  onRevert: (group: RevealGroupSummary) => void
  onPageChange: (page: number) => void
}

const COLUMNS = [
  { label: REVEAL_MESSAGES.columnName, width: '' },
  { label: REVEAL_MESSAGES.columnMasked, width: 'w-[150px]' },
  { label: REVEAL_MESSAGES.columnFirst, width: 'w-[136px]' },
  { label: REVEAL_MESSAGES.columnReveal, width: 'w-[300px]' },
  { label: '', width: 'w-[96px]' },
]

/**
 * 이름 목록 표 — 서버가 정한 순서 그대로 한 쪽 20개다. 다시 받는 동안 앞 쪽을 흐리게 둔다.
 *
 * 빈 화면의 문면을 둘로 가른다: 검색어가 없는데 비면 「가리는 이름이 없습니다」, 검색어로 비면
 * 「조건에 맞는 이름이 없습니다」다.
 */
export function RevealTable({
  animeId,
  search,
  list,
  openGroupRef,
  rowNotice,
  onOpen,
  onDirtyChange,
  onSaved,
  onGone,
  onRevert,
  onPageChange,
}: RevealTableProps) {
  const { data, isPending, isError, isPlaceholderData, refetch } = list

  if (isPending) return <ListMessage message={REVEAL_MESSAGES.loading} />
  if (isError && !data) {
    return (
      <ListError
        onRetry={() => {
          void refetch()
        }}
      />
    )
  }

  const { items, totalCount } = data.page
  if (totalCount === 0) {
    return (
      <ListMessage
        isStatus
        message={
          search.q.trim() === ''
            ? REVEAL_MESSAGES.emptyAll
            : REVEAL_MESSAGES.emptyFiltered
        }
      />
    )
  }

  const from = (data.page.page - 1) * data.page.size + 1
  const orphanNotice =
    rowNotice !== null &&
    !items.some((item) => item.groupRef === rowNotice.groupRef)
      ? rowNotice
      : null

  return (
    <TableCard>
      <table
        aria-label={REVEAL_MESSAGES.tableLabel}
        aria-busy={isPlaceholderData}
        className={`w-full table-fixed border-collapse ${isPlaceholderData ? 'opacity-60' : ''}`}
      >
        <thead>
          <tr className="text-secondary text-left text-[12px]">
            {COLUMNS.map((column, index) => (
              <th
                key={column.label === '' ? 'actions' : column.label}
                scope="col"
                className={`${column.width} px-[12px] py-[12px] font-medium ${index === 0 ? 'pl-[24px]' : ''}`}
              >
                {column.label}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {orphanNotice && (
            <tr className="border-border border-t">
              <td colSpan={COLUMNS.length} className="px-[24px] py-3">
                <p role="status" className="text-brand-coral text-[12.5px]">
                  {orphanNotice.message}
                </p>
              </td>
            </tr>
          )}
          {items.map((group) => (
            <RevealRow
              key={group.groupRef}
              animeId={animeId}
              group={group}
              columnCount={COLUMNS.length}
              isOpen={openGroupRef === group.groupRef}
              notice={
                rowNotice?.groupRef === group.groupRef
                  ? rowNotice.message
                  : null
              }
              onOpen={onOpen}
              onDirtyChange={onDirtyChange}
              onSaved={onSaved}
              onGone={onGone}
              onRevert={onRevert}
            />
          ))}
        </tbody>
      </table>
      {items.length > 0 && (
        <MetadataPagination
          label="공개 회차 쪽"
          page={data.page.page}
          onPageChange={onPageChange}
          totalItems={totalCount}
          countLabel={formatCountLine(
            from,
            from + items.length - 1,
            totalCount,
          )}
        />
      )}
      <p className="border-border text-primary border-t px-[24px] py-[13px] text-[12.5px]">
        {REVEAL_MESSAGES.pinnedFooter}
      </p>
    </TableCard>
  )
}
