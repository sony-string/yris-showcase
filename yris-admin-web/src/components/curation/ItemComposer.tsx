import { useState } from 'react'
import type { AnimeSearchItem } from '@/schemas/anime'
import { ItemPicker } from './ItemPicker'
import { ItemRow } from './ItemRow'
import { CURATION_MESSAGES } from './messages'
import { MAX_ITEMS, addItem, moveItem, placeItemAt } from './section-form'
import type { SectionFormItem } from './section-form'

interface ItemComposerProps {
  items: SectionFormItem[]
  /** 추천 이유 상한을 넘은 행의 오류 — 키는 `animeId`다. */
  errors: Record<number, string>
  onItemsChange: (items: SectionFormItem[]) => void
}

/**
 * 작품 구성 — 검색해 채우고, 끌어 순서를 바꾸고, 빼는 자리.
 *
 * 조작은 전부 폼 상태로만 남았다가 저장에 실려 나간다. 제거는 저장 시 물리 삭제라
 * 추천 이유가 함께 사라진다는 사실을 목록 아래에 상시 붙여 둔다.
 */
export function ItemComposer({
  items,
  errors,
  onItemsChange,
}: ItemComposerProps) {
  const [notice, setNotice] = useState<string | null>(null)
  const [draggingId, setDraggingId] = useState<number | null>(null)

  function handleAdd(candidate: AnimeSearchItem) {
    const result = addItem(items, candidate)
    setNotice(result.error)
    if (!result.error) onItemsChange(result.items)
  }

  function handleRemove(animeId: number) {
    setNotice(null)
    onItemsChange(items.filter((item) => item.animeId !== animeId))
  }

  function handleReasonChange(
    animeId: number,
    patch: Partial<SectionFormItem>,
  ) {
    onItemsChange(
      items.map((item) =>
        item.animeId === animeId ? { ...item, ...patch } : item,
      ),
    )
  }

  /**
   * 끌고 있는 행을 지나가는 자리로 곧바로 끼워 넣는다 — 놓기 전에 결과 순서가 눈에 보인다.
   *
   * 끼운 직후에는 커서가 자기 행 위에 놓이므로 다시 불려도 첫 줄에서 되돌아 나간다. 그래서
   * 같은 자리를 오가며 순서가 떨리지 않는다.
   */
  function handleDragOverRow(index: number) {
    if (draggingId === null || items[index]?.animeId === draggingId) return
    onItemsChange(placeItemAt(items, draggingId, index))
  }

  return (
    <div className="flex flex-col gap-3">
      <div className="flex items-start justify-between gap-4">
        <div className="flex flex-col gap-1">
          <h3 className="text-primary text-[14px] font-bold">작품 구성</h3>
          <p className="text-secondary text-[12px]">
            위에서부터 메인 카드로 노출됩니다. 같은 작품은 한 번만 추가할 수
            있습니다.
          </p>
        </div>
        <p className="text-secondary shrink-0 text-[12px]">
          {items.length}개 · 최대 {MAX_ITEMS}개
        </p>
      </div>

      <ItemPicker
        existingAnimeIds={items.map((item) => item.animeId)}
        onAdd={handleAdd}
      />

      {notice && (
        <p role="status" className="text-brand-coral text-[12px]">
          {notice}
        </p>
      )}

      <ul aria-label="작품 구성 목록" className="flex flex-col gap-2">
        {items.map((item, index) => (
          <ItemRow
            key={item.animeId}
            item={item}
            order={index + 1}
            error={errors[item.animeId]}
            isDragging={draggingId === item.animeId}
            onReasonChange={(patch) => handleReasonChange(item.animeId, patch)}
            onStep={(direction) =>
              onItemsChange(moveItem(items, item.animeId, direction))
            }
            onRemove={() => handleRemove(item.animeId)}
            onDragStart={() => setDraggingId(item.animeId)}
            onDragEnd={() => setDraggingId(null)}
            onDragOverRow={() => handleDragOverRow(index)}
          />
        ))}
      </ul>

      <p className="text-secondary text-[11px]">
        {CURATION_MESSAGES.itemRemoveNote}
      </p>
    </div>
  )
}
