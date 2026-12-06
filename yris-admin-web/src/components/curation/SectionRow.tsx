import { useRef } from 'react'
import type { DragEvent, KeyboardEvent, MouseEvent } from 'react'
import { Badge } from '@astryxdesign/core'
import type { CurationSection } from '@/schemas/curation'
import { ROW_CHANGE_LABELS } from './pending-composition'
import type { RowChange } from './pending-composition'
import {
  DRAGGING_ROW_CLASS,
  DRAG_HANDLE_CLASS,
  DRAG_HANDLE_TITLE,
  endRowDrag,
  startRowDrag,
} from './row-drag'

interface SectionRowProps {
  section: CurationSection
  /** 게시 구역이면 1부터 센 순번, 보관 구역이면 null이다. */
  order: number | null
  change: RowChange
  isSelected: boolean
  isDragging: boolean
  onSelect: () => void
  onStep: (direction: 'up' | 'down') => void
  onDragStart: () => void
  onDragEnd: () => void
  /** 끌고 있는 행이 이 행 위를 지나갔다 — 게시 구역이면 지나간 자리로 끼워 넣는다. */
  onDragOverRow: () => void
  /** 이 행 위에 놓았다 — 구역을 건너온 행이 이 자리로 들어온다. */
  onDropRow: (event: DragEvent<HTMLLIElement>) => void
}

/**
 * 게시 구성 패널의 한 행.
 *
 * 행을 끌어 놓는 것과 핸들에서 화살표를 누르는 것이 같은 규칙을 밟는다 — 마우스로만 되는
 * 조작을 남기지 않으려고 핸들을 버튼으로 두고 키를 받는다. 행 본문은 그 섹션을 편집기로
 * 여는 버튼이라 핸들과 겹치지 않는 형제로 둔다(버튼 중첩 금지).
 *
 * 끌기는 행 어디를 잡아도 시작한다 — 이 행에는 글자를 끌어 고를 입력칸이 없어 손잡이로
 * 좁힐 이유가 없다(입력칸을 안은 작품 행은 그래서 손잡이 전용으로 남는다). 대신 누른 것이
 * 여는 조작인지 끄는 조작인지는 끌기가 일어났는지로 가른다.
 */
export function SectionRow({
  section,
  order,
  change,
  isSelected,
  isDragging,
  onSelect,
  onStep,
  onDragStart,
  onDragEnd,
  onDragOverRow,
  onDropRow,
}: SectionRowProps) {
  const badgeLabel = change
    ? ROW_CHANGE_LABELS[change]
    : section.publishedOrder !== null
      ? '게시 중'
      : '보관'

  /**
   * 이번에 누른 것이 끌기였는지 — 끌고 나서 손을 뗄 때 따라 나오는 클릭을 걸러 낸다.
   *
   * 누를 때마다 접어 두므로 앞선 끌기의 흔적이 다음 클릭까지 남지 않는다. 키보드로 연
   * 클릭은 누름이 없어 이 표식을 지나치는데, 그쪽은 애초에 끌기가 아니라 그대로 열면 된다.
   */
  const didDrag = useRef(false)

  function handleHandleKeyDown(event: KeyboardEvent<HTMLButtonElement>) {
    if (event.key !== 'ArrowUp' && event.key !== 'ArrowDown') return
    event.preventDefault()
    onStep(event.key === 'ArrowUp' ? 'up' : 'down')
  }

  function handleDragOver(event: DragEvent<HTMLLIElement>) {
    event.preventDefault()
    onDragOverRow()
  }

  function handleDragStart(event: DragEvent<HTMLLIElement>) {
    didDrag.current = true
    onDragStart()
    startRowDrag(event, section.sectionId)
  }

  function handleDragEnd() {
    endRowDrag()
    onDragEnd()
  }

  function handleSelect(event: MouseEvent<HTMLButtonElement>) {
    if (didDrag.current && event.detail > 0) return
    onSelect()
  }

  const restingStyle = change
    ? 'border-brand-coral bg-brand-coral-soft'
    : isSelected
      ? 'border-brand-coral bg-surface'
      : 'border-border bg-surface'

  return (
    <li
      draggable
      onPointerDown={() => {
        didDrag.current = false
      }}
      onDragStart={handleDragStart}
      onDragEnd={handleDragEnd}
      onDragOver={handleDragOver}
      onDrop={onDropRow}
      className={`flex cursor-grab items-center gap-3 rounded-[10px] border px-3 py-2.5 active:cursor-grabbing ${
        isDragging ? DRAGGING_ROW_CLASS : restingStyle
      }`}
    >
      <span className="text-secondary w-4 shrink-0 text-center text-[12px]">
        {order ?? '—'}
      </span>

      <button
        type="button"
        // 행 본문에는 작품 수·슬러그가 붙어 있어, 편집기를 여는 이름은 제목만으로 짧게 둔다.
        aria-label={`${section.title.ko} 편집`}
        aria-pressed={isSelected}
        onClick={handleSelect}
        className="flex min-w-0 flex-1 flex-col gap-0.5 text-left"
      >
        <span className="text-primary truncate text-[13px] font-bold">
          {section.title.ko}
        </span>
        <span className="text-secondary truncate text-[11px]">
          {section.items.length}개 작품 · /{section.slug}
        </span>
      </button>

      <Badge
        variant={change ? 'orange' : 'neutral'}
        label={badgeLabel}
        className="shrink-0"
      />

      {/*
        손잡이는 이제 화살표 키의 초점 자리이자 눈에 보이는 표식이다. 끌기는 행이 받지만
        손잡이도 끌 수 있게 열어 둔다 — 폼 요소가 누름을 먼저 삼키면 조상까지 가지 않는다.
      */}
      <button
        type="button"
        draggable
        aria-label={`${section.title.ko} 순서 이동`}
        title={DRAG_HANDLE_TITLE}
        onKeyDown={handleHandleKeyDown}
        className={DRAG_HANDLE_CLASS}
      >
        ⠿
      </button>
    </li>
  )
}
