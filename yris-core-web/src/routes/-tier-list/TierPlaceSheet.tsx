import { useEffect, useId, useState, type RefObject } from 'react'
import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import { TIERS, type Lane, type TierItem } from '@/schemas/tier-list'
import { TierDialogFrame } from './CommentDialogs'
import { locate, type Lanes } from './tier-board-state'
import { TIER_BG } from './TierLanes'

interface TierPlaceSheetProps {
  /** 작품 카드(`data-tier-item`)를 품은 판 — 누름을 여기서 한 번에 받는다. */
  containerRef: RefObject<HTMLElement | null>
  lanes: Lanes
  onPlace: (itemId: number, lane: Lane) => void
}

/**
 * 휴대폰 줄 고르기 — 작품을 끌지 않고 짧게 누르면 어느 줄에 놓을지 묻는 시트를 띄운다(#199). 끌기가 시작된 누름은
 * @dnd-kit이 뒤따르는 click을 막아 여기 오지 않으므로 길게 눌러 끌기는 그대로다. 작품이 사라지면(스냅샷에서 빠짐)
 * 시트도 닫힌다.
 */
export function TierPlaceSheet({
  containerRef,
  lanes,
  onPlace,
}: TierPlaceSheetProps) {
  const { t } = useTranslation()
  const [itemId, setItemId] = useState<number | null>(null)
  const questionId = useId()
  const at = itemId === null ? null : locate(lanes, itemId)
  const item = at === null ? undefined : lanes[at.lane][at.index]?.item

  useEffect(() => {
    const container = containerRef.current
    if (container === null) return
    function handleCardClick(event: MouseEvent) {
      const card =
        event.target instanceof Element
          ? event.target.closest('[data-tier-item]')
          : null
      if (card !== null) setItemId(Number(card.getAttribute('data-tier-item')))
    }
    container.addEventListener('click', handleCardClick)
    return () => container.removeEventListener('click', handleCardClick)
  }, [containerRef])

  if (itemId === null || item === undefined) return null

  function handleClose() {
    setItemId(null)
  }

  function handlePlace(lane: Lane) {
    if (itemId !== null) onPlace(itemId, lane)
    handleClose()
  }

  return (
    <TierDialogFrame isSheet titleId={questionId} onClose={handleClose}>
      <div className="flex items-center gap-3">
        <div className="bg-cover-under-text relative h-25 w-18 shrink-0 overflow-hidden rounded-md">
          {item.posterUrl !== null && (
            <img
              src={item.posterUrl}
              alt=""
              className="absolute inset-0 size-full object-cover"
            />
          )}
        </div>
        <div className="flex min-w-0 flex-col gap-0.5">
          <p className="text-primary text-lg leading-snug font-bold break-keep">
            {item.title}
          </p>
          <AiredLine item={item} />
        </div>
      </div>
      <p id={questionId} className="text-primary text-base font-medium">
        {t('tierList.place.question')}
      </p>
      <div className="grid grid-cols-5 gap-2">
        {TIERS.map((tier) => (
          <button
            key={tier}
            type="button"
            aria-label={t('tierList.board.row', { tier })}
            aria-current={at?.lane === tier ? 'true' : undefined}
            disabled={at?.lane === tier}
            onClick={() => handlePlace(tier)}
            className={`${TIER_BG[tier]} text-on-tier h-14 rounded-lg text-2xl font-bold ${at?.lane === tier ? 'ring-primary opacity-60 ring-2 ring-inset' : ''}`}
          >
            {tier}
          </button>
        ))}
      </div>
      <div className="flex gap-2">
        {at?.lane !== 'U' && (
          <Button
            label={t('tierList.place.toUnranked')}
            variant="secondary"
            size="lg"
            className="h-11 flex-1"
            onClick={() => handlePlace('U')}
          />
        )}
        <Button
          label={t('tierList.place.close')}
          variant="secondary"
          size="lg"
          className="h-11 flex-1"
          onClick={handleClose}
        />
      </div>
    </TierDialogFrame>
  )
}

/** 「2025년 3분기」 — 아는 만큼만 적는다. */
function AiredLine({ item }: { item: TierItem }) {
  const { t } = useTranslation()
  const year = item.firstAiredYear
  const quarter = item.firstAiredQuarter
  if (year === null) return null
  return (
    <p className="text-secondary text-base">
      {quarter === null
        ? t('tierList.place.airedYear', { year })
        : t('tierList.place.airedQuarter', { year, quarter })}
    </p>
  )
}
