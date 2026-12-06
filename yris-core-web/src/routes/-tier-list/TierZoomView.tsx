import { useEffect, useRef } from 'react'
import { rectSortingStrategy, SortableContext } from '@dnd-kit/sortable'
import { Icon } from '@astryxdesign/core/Icon'
import { IconButton } from '@astryxdesign/core/IconButton'
import { useTranslation } from 'react-i18next'
import type { Tier } from '@/schemas/tier-list'
import type { LaneEntry } from './tier-board-state'
import { SortableTierItem } from './TierItemCard'
import { TIER_BG } from './TierLanes'
import { useLockPageScroll } from './use-lock-page-scroll'

interface TierZoomViewProps {
  tier: Tier
  entries: LaneEntry[]
  dragMarks: ReadonlyMap<number, string | null>
  onClose: () => void
}

/**
 * 휴대폰 줄 크게 보기 — 한 줄의 작품만 화면 가득 큰 카드로 보여 준다. 눌러서 줄 고르기(`TierPlaceSheet`)로 다른 줄로
 * 옮기고, 길게 눌러 끌면 이 줄 안에서만 순서를 바꾼다(다른 줄은 가려져 있어 `TierBoardDnd`가 놓을 자리에서 뺀다).
 */
export function TierZoomView({
  tier,
  entries,
  dragMarks,
  onClose,
}: TierZoomViewProps) {
  const { t } = useTranslation()
  const closeRef = useRef<HTMLButtonElement>(null)
  useLockPageScroll(true)

  useEffect(() => {
    const opener = document.activeElement
    closeRef.current?.focus()
    return () => {
      if (opener instanceof HTMLElement) opener.focus()
    }
  }, [])

  return (
    <section
      role="dialog"
      aria-modal
      aria-label={t('tierList.board.zoomOpen', { tier })}
      className="bg-surface fixed inset-0 z-30 flex flex-col"
    >
      <header className="border-border flex items-center gap-3 border-b px-4 pt-[calc(0.5rem+env(safe-area-inset-top))] pb-2">
        <span
          aria-hidden
          className={`${TIER_BG[tier]} text-on-tier flex size-10 items-center justify-center rounded-md text-2xl font-bold`}
        >
          {tier}
        </span>
        <span className="text-secondary flex-1 text-base font-medium">
          {t('tierList.board.zoomCount', { count: entries.length })}
        </span>
        <IconButton
          ref={closeRef}
          size="lg"
          label={t('tierList.board.zoomClose')}
          icon={<Icon icon="close" />}
          onClick={onClose}
        />
      </header>
      <SortableContext
        id={`zoom:${tier}`}
        items={entries.map((entry) => entry.item.id)}
        strategy={rectSortingStrategy}
      >
        <div
          role="group"
          aria-label={t('tierList.board.row', { tier })}
          className="grid min-h-0 flex-1 grid-cols-[repeat(auto-fill,6rem)] content-start justify-between gap-y-3 overflow-y-auto overscroll-contain px-4 pt-4 pb-[calc(1.5rem+env(safe-area-inset-bottom))]"
        >
          {entries.map((entry) => (
            <SortableTierItem
              key={entry.item.id}
              item={entry.item}
              lane={tier}
              size="phoneLarge"
              mover={dragMarks.get(entry.item.id)}
            />
          ))}
          {entries.length === 0 && (
            <p className="text-secondary col-span-full py-10 text-center text-base">
              {t('tierList.board.zoomEmpty')}
            </p>
          )}
        </div>
      </SortableContext>
    </section>
  )
}
