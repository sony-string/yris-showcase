import { useState } from 'react'
import type { GlossaryEntry } from '@/schemas/glossary'
import { GlossaryRow } from './GlossaryRow'
import { OUTLINE_BUTTON } from './controls'
import { GLOSSARY_PAGE_SIZE, clampPage, pageSlice } from './filters'
import { GLOSSARY_MESSAGES } from './messages'

interface GlossaryTableProps {
  animeId: string
  /** 이미 좁혀진 행. 서버가 확정한 순서 그대로이며 화면이 다시 정렬하지 않는다. */
  rows: GlossaryEntry[]
  /** 좁히기 전 전량 건수 — 빈 화면의 문면을 가르는 값이다. */
  totalCount: number
  page: number
  onPageChange: (page: number) => void
}

/** 마지막 열은 조작 자리라 머리글이 없다(시안 `Row/Header`). */
const COLUMNS = [
  { label: '영어 표기', width: 'w-[168px]' },
  { label: '한국어 표기', width: '' },
  { label: '갈래', width: 'w-[72px]' },
  { label: '유래', width: 'w-[96px]' },
  { label: '노출 빈도', width: 'w-[86px]' },
  { label: '첫 등장', width: 'w-[96px]' },
  { label: '상태', width: 'w-[260px]' },
  { label: '', width: 'w-[150px]' },
]

/**
 * 등재 표 — 한 쪽에 50행.
 *
 * 빈 화면의 문면을 둘로 가른다. 「등재가 없습니다」와 「조건에 맞는 표기가 없습니다」가 같은
 * 문장이면 어드민은 데이터가 없는 것인지 필터가 좁은 것인지 알 수 없다.
 *
 * 교정 패널이 열린 행은 이 표가 든다 — 서버 상태가 아니라 화면 상태이고, 쪽을 옮기면 닫힌다.
 */
export function GlossaryTable({
  animeId,
  rows,
  totalCount,
  page,
  onPageChange,
}: GlossaryTableProps) {
  const [openEntityId, setOpenEntityId] = useState<string | null>(null)

  if (totalCount === 0) {
    return <EmptyState message={GLOSSARY_MESSAGES.emptyEntries} />
  }
  if (rows.length === 0) {
    return <EmptyState message={GLOSSARY_MESSAGES.emptyFiltered} />
  }

  const currentPage = clampPage(page, rows.length)
  const lastPage = Math.max(1, Math.ceil(rows.length / GLOSSARY_PAGE_SIZE))
  const visible = pageSlice(rows, currentPage)
  const firstRowNumber = (currentPage - 1) * GLOSSARY_PAGE_SIZE + 1

  function handlePageChange(next: number) {
    setOpenEntityId(null)
    onPageChange(next)
  }

  return (
    <>
      <table
        aria-label="표기 등재 목록"
        className="w-full table-fixed border-collapse"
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
          {visible.map((entry) => (
            <GlossaryRow
              key={entry.entityId}
              animeId={animeId}
              entry={entry}
              isOpen={openEntityId === entry.entityId}
              onToggle={setOpenEntityId}
            />
          ))}
        </tbody>
      </table>

      <div className="flex items-center justify-between px-[22px] py-4">
        <p className="text-secondary text-[12px]">
          {firstRowNumber}–{firstRowNumber + visible.length - 1} / {rows.length}
          건 · 노출 빈도 높은 순
        </p>
        <div className="flex items-center gap-2">
          <button
            type="button"
            className={OUTLINE_BUTTON}
            disabled={currentPage === 1}
            onClick={() => handlePageChange(currentPage - 1)}
          >
            이전
          </button>
          <span className="text-primary text-[12px] font-bold">
            {currentPage} / {lastPage}
          </span>
          <button
            type="button"
            className={OUTLINE_BUTTON}
            disabled={currentPage === lastPage}
            onClick={() => handlePageChange(currentPage + 1)}
          >
            다음
          </button>
        </div>
      </div>
    </>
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
