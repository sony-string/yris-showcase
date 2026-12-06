import { useEffect, useRef, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { usePhoneLayout } from '@/hooks/use-phone-layout'
import type { ScheduleSlot } from '@/schemas/cowatch-schedule'
import { WeekStripCard } from './WeekStripCard'
import { WeekStripRailArrow } from './WeekStripRailArrow'
import { WeekStripScheduleCard } from './WeekStripScheduleCard'
import { useDragScroll } from './use-drag-scroll'

interface WeekStripRailProps {
  slots: ScheduleSlot[]
  activeId: string
  now: number
  onActiveChange: (slotId: string) => void
}

/** 오른쪽에 더 넘길 카드가 남았는가 — 소수점 폭 오차를 감안해 몇 px은 끝으로 친다. */
function hasMoreRight(el: HTMLElement): boolean {
  return el.scrollWidth - el.clientWidth - el.scrollLeft > 4
}

/** 왼쪽으로 되돌아갈 카드가 있는가 — 한 번이라도 넘겼으면. */
function hasMoreLeft(el: HTMLElement): boolean {
  return el.scrollLeft > 4
}

/**
 * 띠의 카드 줄 — 편성 카드를 가로로 넘기고 끝에 「편성하기」 카드를 둔다. 넓은 폭은 더 넘길 카드가 있으면 오른쪽에
 * 「›」, 넘긴 뒤에는 왼쪽에 「‹」 버튼을 띄우고, 마우스를 누른 채 좌우로 끌어도 넘어간다(`useDragScroll` — 끄는
 * 동안은 지나가는 카드에 마우스가 올라도 고른 편성을 바꾸지 않는다). 휴대폰은 카드가 한 장씩 멈추며(scroll-snap)
 * 멈춘 카드가 고른 편성이 된다(마우스가 없으니 올리기 대신). 휴대폰 줄 아래 점은 지금 몇 번째인지 보이는 꾸밈이다.
 */
export function WeekStripRail({
  slots,
  activeId,
  now,
  onActiveChange,
}: WeekStripRailProps) {
  const { t } = useTranslation()
  const isPhone = usePhoneLayout()
  const railRef = useRef<HTMLUListElement>(null)
  const [canScrollRight, setCanScrollRight] = useState(false)
  const [canScrollLeft, setCanScrollLeft] = useState(false)
  const { isDragging, handlers: dragHandlers } = useDragScroll(railRef)
  const activeIndex = slots.findIndex((slot) => slot.slotId === activeId)

  useEffect(() => {
    const el = railRef.current
    if (el === null) return
    setCanScrollRight(hasMoreRight(el))
    setCanScrollLeft(hasMoreLeft(el))
  }, [slots.length])

  function handleRailScroll() {
    const el = railRef.current
    if (el === null) return
    setCanScrollRight(hasMoreRight(el))
    setCanScrollLeft(hasMoreLeft(el))
    if (!isPhone) return
    const [first, second] = el.children
    if (!(first instanceof HTMLElement) || !(second instanceof HTMLElement)) {
      return
    }
    const step = second.offsetLeft - first.offsetLeft
    const index = Math.min(slots.length - 1, Math.round(el.scrollLeft / step))
    const slot = slots[index]
    if (slot !== undefined && slot.slotId !== activeId) {
      onActiveChange(slot.slotId)
    }
  }

  function handleNextClick() {
    const el = railRef.current
    el?.scrollBy({ left: el.clientWidth * 0.8, behavior: 'smooth' })
  }

  function handlePrevClick() {
    const el = railRef.current
    el?.scrollBy({ left: -el.clientWidth * 0.8, behavior: 'smooth' })
  }

  function handleCardActivate(slotId: string) {
    if (!isDragging) onActiveChange(slotId)
  }

  return (
    <div className="relative flex flex-col gap-2.5">
      <ul
        ref={railRef}
        onScroll={handleRailScroll}
        {...dragHandlers}
        className={`flex snap-x snap-mandatory scroll-px-3.5 [scrollbar-width:none] gap-2.5 overflow-x-auto px-3.5 py-1 md:snap-none md:gap-3.5 md:px-7 [&::-webkit-scrollbar]:hidden ${isDragging ? 'cursor-grabbing select-none' : 'md:cursor-grab'}`}
      >
        {slots.map((slot) => (
          <WeekStripCard
            key={slot.slotId}
            slot={slot}
            now={now}
            isActive={slot.slotId === activeId}
            onActivate={() => handleCardActivate(slot.slotId)}
          />
        ))}
        <WeekStripScheduleCard />
      </ul>
      {canScrollLeft && (
        <WeekStripRailArrow
          direction="prev"
          label={t('cowatch.lobby.weekStrip.prev')}
          onClick={handlePrevClick}
        />
      )}
      {canScrollRight && (
        <WeekStripRailArrow
          direction="next"
          label={t('cowatch.lobby.weekStrip.next')}
          onClick={handleNextClick}
        />
      )}
      <div aria-hidden className="flex justify-center gap-1.5 md:hidden">
        {slots.map((slot, index) => (
          <span
            key={slot.slotId}
            className={`h-1.5 rounded-full ${index === activeIndex ? 'bg-on-schedule w-4' : 'bg-on-schedule/50 w-1.5'}`}
          />
        ))}
      </div>
    </div>
  )
}
