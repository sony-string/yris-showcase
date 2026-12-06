import { MetadataPagination } from '@/components/anime-metadata/MetadataPagination'
import type { CommandPage } from '@/schemas/activities'
import { CommandRow } from './CommandRow'
import { ACTIVITY_MESSAGES, formatCountLine } from './messages'

interface CommandTableProps {
  data: CommandPage
  /** 이전 표를 흐리게 유지하는 재조회 중인가(`keepPreviousData`). */
  isStale: boolean
  onPageChange: (page: number) => void
}

/** 마지막 열은 조작 자리라 머리글이 없다. */
const COLUMNS = [
  { label: '적재 시각', width: 'w-[130px]' },
  { label: '적재자', width: 'w-[100px]' },
  { label: '유형', width: 'w-[150px]' },
  { label: '대상', width: 'w-[220px]' },
  { label: '내용', width: '' },
  { label: '상태', width: 'w-[120px]' },
  { label: '', width: 'w-[110px]' },
]

/**
 * 명령 표 — 서버가 준 순서 그대로 그리고, 쪽 번호 줄은 필터 결과 건수로 선다(20행/페이지 — 서버와 같다).
 *
 * 빈 상태가 둘이다 — 작품에 명령이 한 건도 없으면 「기록 없음」, 조건에 걸리는 것만 없으면 「조건에 맞는
 * 명령이 없습니다」. 데이터가 없는지 조건이 좁은지 어드민이 알아야 한다(US-1.7).
 */
export function CommandTable({
  data,
  isStale,
  onPageChange,
}: CommandTableProps) {
  const rows = data.page.items

  if (data.summary.totalCount === 0) {
    return <EmptyState message={ACTIVITY_MESSAGES.emptyCommands} />
  }
  if (rows.length === 0 && data.page.page === 1) {
    return <EmptyState message={ACTIVITY_MESSAGES.emptyFiltered} />
  }

  return (
    <div
      aria-busy={isStale}
      className={`flex flex-col ${isStale ? 'opacity-60' : ''}`}
    >
      <div className="overflow-x-auto">
        <table
          aria-label="명령 목록"
          className="w-full min-w-[1100px] table-fixed border-collapse"
        >
          <thead>
            <tr className="bg-muted border-border text-secondary border-t text-left text-[11px]">
              {COLUMNS.map((column, index) => (
                <th
                  key={column.label === '' ? `actions-${index}` : column.label}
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
              <CommandRow key={row.commandId} row={row} />
            ))}
          </tbody>
        </table>
      </div>
      <MetadataPagination
        label="명령 목록 페이지"
        page={data.page.page}
        onPageChange={onPageChange}
        totalItems={data.page.totalCount}
        countLabel={formatCountLine(
          data.page.page,
          data.page.size,
          rows.length,
          data.page.totalCount,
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
