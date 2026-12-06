import type { DragEvent, KeyboardEvent } from 'react'
import { Badge, Button, TextArea } from '@astryxdesign/core'
import { CURATION_MESSAGES } from './messages'
import {
  DRAGGING_ROW_CLASS,
  DRAG_HANDLE_CLASS,
  DRAG_HANDLE_TITLE,
  endRowDrag,
  startRowDrag,
} from './row-drag'
import { TEXT_LIMITS } from './section-form'
import type { SectionFormItem } from './section-form'

interface ItemRowProps {
  item: SectionFormItem
  /** 위에서부터 메인 카드 순서 — 저장 본문의 배열 순서와 같다. */
  order: number
  error?: string
  isDragging: boolean
  onReasonChange: (patch: Partial<SectionFormItem>) => void
  onStep: (direction: 'up' | 'down') => void
  onRemove: () => void
  onDragStart: () => void
  onDragEnd: () => void
  /** 끌고 있는 행이 이 행 위를 지나갔다 — 지나간 자리로 곧바로 끼워 넣는다. */
  onDragOverRow: () => void
}

function describeMeta(item: SectionFormItem) {
  const parts = [item.genreCode, `anime_id ${item.animeId}`]
  if (item.totalEpisodes !== null) parts.push(`총 ${item.totalEpisodes}화`)
  return parts.filter(Boolean).join(' · ')
}

/** 카드는 한 문단이다 — 줄바꿈은 붙여 쓴 것과 같게 공백으로 눕힌다. */
function flatten(value: string) {
  return value.replace(/\n/g, ' ')
}

/**
 * 작품 구성의 한 행 — 순서·추천 이유·제거를 폼 상태로만 들고 있다가 저장에 실어 보낸다.
 *
 * 왼쪽 절반이 무엇을 넣었는지(순번·표지·제목), 오른쪽 절반이 그 작품에 무엇을 쓸지(추천 이유)다.
 * 끌기는 손잡이에서만 시작한다 — 행 전체를 끌 수 있게 두면 추천 이유 칸에서 글자를 끌어
 * 고르는 동작이 행 끌기로 먹혀 텍스트를 선택할 수 없다.
 */
export function ItemRow({
  item,
  order,
  error,
  isDragging,
  onReasonChange,
  onStep,
  onRemove,
  onDragStart,
  onDragEnd,
  onDragOverRow,
}: ItemRowProps) {
  function handleHandleKeyDown(event: KeyboardEvent<HTMLButtonElement>) {
    if (event.key !== 'ArrowUp' && event.key !== 'ArrowDown') return
    event.preventDefault()
    onStep(event.key === 'ArrowUp' ? 'up' : 'down')
  }

  function handleDragOver(event: DragEvent<HTMLLIElement>) {
    event.preventDefault()
    onDragOverRow()
  }

  return (
    <li
      onDragOver={handleDragOver}
      onDrop={(event) => event.preventDefault()}
      className={`grid grid-cols-[auto_minmax(150px,0.8fr)_minmax(230px,1fr)_auto] items-center gap-4 rounded-[10px] border px-3 py-3 ${
        isDragging ? DRAGGING_ROW_CLASS : 'border-border bg-surface'
      }`}
    >
      <div className="flex shrink-0 items-center gap-1.5">
        <span className="bg-muted text-secondary grid h-7 w-7 place-items-center rounded-lg text-[11px]">
          {order}
        </span>
        <button
          type="button"
          draggable
          aria-label={`${item.displayTitle} 순서 이동`}
          title={DRAG_HANDLE_TITLE}
          onKeyDown={handleHandleKeyDown}
          onDragStart={(event) => {
            onDragStart()
            startRowDrag(event, item.animeId)
          }}
          onDragEnd={() => {
            endRowDrag()
            onDragEnd()
          }}
          className={DRAG_HANDLE_CLASS}
        >
          ⠿
        </button>
      </div>

      <div className="flex min-w-0 items-center gap-2.5">
        {item.coverUrl ? (
          <img
            src={item.coverUrl}
            alt=""
            className="bg-muted h-14 w-11 shrink-0 rounded-md object-cover"
          />
        ) : (
          <span className="bg-muted h-14 w-11 shrink-0 rounded-md" />
        )}
        <div className="flex min-w-0 flex-col gap-1">
          <div className="flex min-w-0 items-center gap-1.5">
            <span className="text-primary truncate text-[13px] font-bold">
              {item.displayTitle}
            </span>
            {!item.isOpened && (
              <Badge variant="orange" label={CURATION_MESSAGES.hiddenBadge} />
            )}
          </div>
          <p className="text-secondary truncate text-[11px]">
            {describeMeta(item)}
          </p>
          {!item.isOpened && (
            <p className="text-brand-coral text-[11px]">
              {CURATION_MESSAGES.hiddenItemNote}
            </p>
          )}
        </div>
      </div>

      <div className="flex min-w-0 flex-col gap-1.5">
        <div className="flex items-baseline justify-between gap-2">
          <span className="text-primary text-[11px] font-bold">추천 이유</span>
          <span className="text-secondary shrink-0 text-[11px]">
            {item.reasonKo.length}/{TEXT_LIMITS.reasonKo}
          </span>
        </div>
        <TextArea
          label={`${item.displayTitle} 추천 이유(한국어)`}
          isLabelHidden
          size="sm"
          rows={2}
          width="100%"
          value={item.reasonKo}
          placeholder="메인 카드에 두 줄까지 노출됩니다"
          status={error ? { type: 'error' } : undefined}
          onChange={(value) => onReasonChange({ reasonKo: flatten(value) })}
        />
        <TextArea
          label={`${item.displayTitle} 추천 이유(영문)`}
          isLabelHidden
          size="sm"
          rows={2}
          width="100%"
          value={item.reasonEn}
          placeholder="Recommendation reason"
          onChange={(value) => onReasonChange({ reasonEn: flatten(value) })}
        />
        {error && <p className="text-brand-coral text-[11px]">{error}</p>}
      </div>

      <Button
        variant="secondary"
        size="sm"
        label="제거"
        aria-label={`${item.displayTitle} 제거`}
        onClick={onRemove}
      />
    </li>
  )
}
