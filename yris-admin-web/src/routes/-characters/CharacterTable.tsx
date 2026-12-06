import type { ReactNode } from 'react'
import type { CharacterList, CharacterRow } from '@/schemas/characters'
import { OUTLINE_BUTTON } from '../-glossary/controls'
import { CharacterTableRow } from './CharacterTableRow'
import type { OpenDialog } from './DialogHost'
import { CHARACTER_MESSAGES } from './messages'

interface CharacterTableProps {
  list: CharacterList
  /** 좁힌 행 — 서버 순서 그대로다. */
  rows: CharacterRow[]
  expandedId: string | null
  onToggle: (rootEntityId: string) => void
  onOpenDialog: (dialog: OpenDialog) => void
  onResetFilters: () => void
}

/** 열 여덟 — 이름과 순서는 SPEC §3.2 표다. 마지막 「결정」 머리는 화면 낭독기에만 읽힌다. */
const COLUMNS = [
  { label: '초상', width: 'w-[76px]' },
  { label: '인물', width: '' },
  { label: '이름 · 공개 회차', width: '' },
  { label: '함께 묶인 인물', width: '' },
  { label: '출연 목록 짝', width: '' },
  { label: '초상 공개', width: '' },
  { label: '신호', width: '' },
  { label: '결정', width: 'w-[112px]' },
]

function TableCard({ children }: { children: ReactNode }) {
  return (
    <div className="border-border bg-surface overflow-x-auto rounded-[14px] border">
      {children}
    </div>
  )
}

/**
 * 인물 표 — 한 사람이 한 행이고, 함께 묶인 인물은 그 행 안에 나온다.
 *
 * 빈 화면의 문면을 둘로 가른다: 인물이 아예 없으면 생성 뒤에 생긴다는 안내, 좁히기로 비면 그 사실과 초기화.
 */
export function CharacterTable({
  list,
  rows,
  expandedId,
  onToggle,
  onOpenDialog,
  onResetFilters,
}: CharacterTableProps) {
  if (list.characters.length === 0 || rows.length === 0) {
    const isFiltered = list.characters.length > 0
    return (
      <TableCard>
        <div className="flex flex-col items-center gap-3 px-[22px] py-10">
          <p role="status" className="text-secondary text-[13px]">
            {isFiltered
              ? CHARACTER_MESSAGES.emptyFiltered
              : CHARACTER_MESSAGES.emptyAll}
          </p>
          {isFiltered && (
            <button
              type="button"
              className={OUTLINE_BUTTON}
              onClick={onResetFilters}
            >
              {CHARACTER_MESSAGES.resetFilters}
            </button>
          )}
        </div>
      </TableCard>
    )
  }

  return (
    <TableCard>
      <table
        aria-label={CHARACTER_MESSAGES.tableLabel}
        className="w-full min-w-[1120px] border-collapse"
      >
        <thead>
          <tr className="text-secondary text-left text-[12px]">
            {COLUMNS.map((column, index) => (
              <th
                key={column.label}
                scope="col"
                className={`${column.width} px-[12px] py-[12px] font-medium ${index === 0 ? 'pl-[20px]' : ''}`}
              >
                {index === COLUMNS.length - 1 ? (
                  <span className="sr-only">{column.label}</span>
                ) : (
                  column.label
                )}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {rows.map((row) => (
            <CharacterTableRow
              key={row.rootEntityId}
              row={row}
              list={list}
              columnCount={COLUMNS.length}
              isOpen={row.rootEntityId === expandedId}
              onToggle={() => onToggle(row.rootEntityId)}
              onOpenDialog={onOpenDialog}
            />
          ))}
        </tbody>
      </table>
    </TableCard>
  )
}
