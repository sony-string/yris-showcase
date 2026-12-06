import type { DragEvent, KeyboardEvent } from 'react'
import {
  DRAGGING_ROW_CLASS,
  DRAG_HANDLE_CLASS,
  DRAG_HANDLE_TITLE,
  endRowDrag,
  startRowDrag,
} from '@/components/curation/row-drag'
import type { TierItem } from '@/schemas/tier-list'
import { BUTTON, Pill, TABLE, TableCard } from '../-cowatch-titles/ui'
import { TIER_MESSAGES } from './messages'
import { DANGER_SMALL } from './ui'

interface ItemTableProps {
  /** 보이는 작품 — 지금 그릴 순서(임시 순서가 있으면 그 순서)다. */
  rows: TierItem[]
  draggingId: number | null
  /** 순서 저장 중 — 끌기·화살표를 받지 않는다. */
  isOrderLocked: boolean
  /** 명령이 도는 작품 — 그 행 단추만 끈다. */
  busyIds: ReadonlySet<number>
  onDragStart: (id: number) => void
  /** 끌고 있는 행이 이 자리(보이는 행 기준)를 지나갔다. */
  onDragOverRow: (index: number) => void
  onDragEnd: () => void
  /** 화살표 한 칸 — 옮기고 곧바로 저장한다. */
  onStep: (id: number, toIndex: number) => void
  onEdit: (item: TierItem) => void
  onToggleStatus: (item: TierItem) => void
  onDelete: (item: TierItem) => void
}

function handleId(id: number) {
  return `tier-item-handle-${id}`
}

/** 연결 칸 — 「장송의 프리렌 (#12)」, 이름을 못 받았으면 「#12」, 참조가 없으면 「연결 없음」. */
function guideLinkText(item: TierItem) {
  if (item.animeId === null) return TIER_MESSAGES.noLink
  return item.animeTitle === null
    ? `#${item.animeId}`
    : `${item.animeTitle} (#${item.animeId})`
}

/**
 * 작품 풀 표(시안 AdminTier) — 손잡이로 끌거나 손잡이에 초점을 두고 ↑·↓로 순서를 바꾼다(큐레이션 작품
 * 구성과 같은 끌기 규칙: 지나가는 자리로 곧바로 끼어든다).
 */
export function ItemTable({
  rows,
  draggingId,
  isOrderLocked,
  busyIds,
  onDragStart,
  onDragOverRow,
  onDragEnd,
  onStep,
  onEdit,
  onToggleStatus,
  onDelete,
}: ItemTableProps) {
  function handleKeyDown(
    event: KeyboardEvent<HTMLButtonElement>,
    id: number,
    index: number,
  ) {
    if (event.key !== 'ArrowUp' && event.key !== 'ArrowDown') return
    event.preventDefault()
    const target = index + (event.key === 'ArrowUp' ? -1 : 1)
    if (isOrderLocked || target < 0 || target >= rows.length) return
    onStep(id, target)
    // 아래로 옮기면 React가 이 행을 떼어 다시 붙여 초점이 빠진다 — 그린 뒤 손잡이로 돌려놓는다.
    requestAnimationFrame(() => document.getElementById(handleId(id))?.focus())
  }

  function handleDragStart(event: DragEvent<HTMLButtonElement>, id: number) {
    if (isOrderLocked) {
      event.preventDefault()
      return
    }
    onDragStart(id)
    startRowDrag(event, id)
  }

  return (
    <TableCard>
      <table className={TABLE.table} aria-label="작품 풀">
        <thead>
          <tr className={TABLE.headRow}>
            <th scope="col" className={`${TABLE.th} w-10`}>
              <span className="sr-only">순서</span>
            </th>
            <th scope="col" className={`${TABLE.th} w-14`}>
              포스터
            </th>
            <th scope="col" className={TABLE.th}>
              제목
            </th>
            <th scope="col" className={TABLE.th}>
              가이드 작품 연결
            </th>
            <th scope="col" className={`${TABLE.th} w-16`}>
              상태
            </th>
            <th scope="col" className={`${TABLE.th} text-right`}>
              관리
            </th>
          </tr>
        </thead>
        <tbody>
          {rows.map((item, index) => {
            const isArchived = item.status === 'ARCHIVED'
            const isBusy = busyIds.has(item.id)
            return (
              <tr
                key={item.id}
                aria-label={item.title}
                onDragOver={(event) => {
                  event.preventDefault()
                  onDragOverRow(index)
                }}
                onDrop={(event) => event.preventDefault()}
                className={`${TABLE.row} ${draggingId === item.id ? DRAGGING_ROW_CLASS : ''}`}
              >
                <td className={TABLE.td}>
                  <button
                    id={handleId(item.id)}
                    type="button"
                    draggable={!isOrderLocked}
                    aria-label={`${item.title} 순서 바꾸기`}
                    aria-disabled={isOrderLocked}
                    title={DRAG_HANDLE_TITLE}
                    onKeyDown={(event) => handleKeyDown(event, item.id, index)}
                    onDragStart={(event) => handleDragStart(event, item.id)}
                    onDragEnd={() => {
                      endRowDrag()
                      onDragEnd()
                    }}
                    className={DRAG_HANDLE_CLASS}
                  >
                    ⠿
                  </button>
                </td>
                <td className={TABLE.td}>
                  {item.posterUrl === null ? (
                    <span className="bg-muted block h-[50px] w-9 rounded-[4px]" />
                  ) : (
                    <img
                      src={item.posterUrl}
                      alt=""
                      className="bg-muted h-[50px] w-9 rounded-[4px] object-cover"
                    />
                  )}
                </td>
                <td className={`${TABLE.td} text-[12px] font-bold`}>
                  {item.title}
                </td>
                <td
                  className={`${TABLE.td} ${item.animeId === null ? 'text-secondary' : ''}`}
                >
                  {guideLinkText(item)}
                </td>
                <td className={TABLE.td}>
                  <Pill tone={isArchived ? 'gray' : 'green'}>
                    {isArchived ? '보관' : '노출'}
                  </Pill>
                </td>
                <td className={`${TABLE.td} text-right`}>
                  <div className="flex justify-end gap-1.5">
                    <button
                      type="button"
                      className={BUTTON.small}
                      disabled={isBusy}
                      onClick={() => onEdit(item)}
                    >
                      수정
                    </button>
                    <button
                      type="button"
                      className={BUTTON.small}
                      disabled={isBusy}
                      onClick={() => onToggleStatus(item)}
                    >
                      {isArchived ? '다시 노출' : '보관'}
                    </button>
                    <button
                      type="button"
                      className={DANGER_SMALL}
                      disabled={isBusy}
                      onClick={() => onDelete(item)}
                    >
                      삭제
                    </button>
                  </div>
                </td>
              </tr>
            )
          })}
        </tbody>
      </table>
    </TableCard>
  )
}
