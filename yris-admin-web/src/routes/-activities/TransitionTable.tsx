import { MetadataPagination } from '@/components/anime-metadata/MetadataPagination'
import type { TransitionPage } from '@/schemas/activities'
import { ACTIVITY_MESSAGES, formatCountLine } from './messages'
import { TransitionRow } from './TransitionRow'

interface TransitionTableProps {
  data: TransitionPage
  /** 이전 표를 흐리게 유지하는 재조회 중인가(`keepPreviousData`). */
  isStale: boolean
  onPageChange: (page: number) => void
}

const COLUMNS = [
  { label: '번호', width: 'w-[80px]' },
  { label: '발생 시각', width: 'w-[130px]' },
  { label: '원인', width: 'w-[150px]' },
  { label: '대상 뷰', width: 'w-[260px]' },
  { label: '상태 전이', width: '' },
  { label: '주체', width: 'w-[150px]' },
]

/**
 * 전이 표 — 서버가 준 순서(전이 번호 내림차순) 그대로. 빈 상태 둘·쪽 번호 줄·흐림은 명령 표와 같다.
 */
export function TransitionTable({
  data,
  isStale,
  onPageChange,
}: TransitionTableProps) {
  const rows = data.page.items

  if (data.summary.totalCount === 0) {
    return <EmptyState message={ACTIVITY_MESSAGES.emptyTransitions} />
  }
  if (rows.length === 0 && data.page.page === 1) {
    return <EmptyState message={ACTIVITY_MESSAGES.emptyFilteredTransitions} />
  }

  return (
    <div
      aria-busy={isStale}
      className={`flex flex-col ${isStale ? 'opacity-60' : ''}`}
    >
      <div className="overflow-x-auto">
        <table
          aria-label="전이 목록"
          className="w-full min-w-[1000px] table-fixed border-collapse"
        >
          <thead>
            <tr className="bg-muted border-border text-secondary border-t text-left text-[11px]">
              {COLUMNS.map((column, index) => (
                <th
                  key={column.label}
                  scope="col"
                  className={`${column.width} px-[14px] py-[9px] font-medium ${index === 0 ? 'pl-[22px]' : ''}`}
                >
                  {column.label}
                </th>
              ))}
            </tr>
          </thead>
          <tbody>
            {rows.map((row) => (
              <TransitionRow key={row.transitionId} row={row} />
            ))}
          </tbody>
        </table>
      </div>
      <MetadataPagination
        label="전이 목록 페이지"
        page={data.page.page}
        onPageChange={onPageChange}
        totalItems={data.page.totalCount}
        countLabel={formatCountLine(
          data.page.page,
          data.page.size,
          rows.length,
          data.page.totalCount,
          ACTIVITY_MESSAGES.transitionSortNote,
        )}
      />
    </div>
  )
}

function EmptyState({ message }: { message: string }) {
  return (
    <p
      role="status"
      className="border-border text-secondary border-t py-10 text-center text-[13px]"
    >
      {message}
    </p>
  )
}
