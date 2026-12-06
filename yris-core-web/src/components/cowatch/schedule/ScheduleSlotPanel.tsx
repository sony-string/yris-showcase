import { useEffect, useRef } from 'react'
import { useTranslation } from 'react-i18next'
import { useLanguage } from '@/hooks/use-language'
import { useAnimeTitle } from '@/lib/anime-title'
import { formatScheduleEpisodes } from '@/lib/cowatch-schedule-labels'
import {
  formatScheduleClock,
  formatScheduleDay,
} from '@/lib/cowatch-schedule-time'
import type { ScheduleSlot } from '@/schemas/cowatch-schedule'
import { ScheduleModalHead } from './ScheduleModalHead'
import { ScheduleSlotActions } from './ScheduleSlotActions'

interface ScheduleSlotPanelProps {
  /** 모달 이름이 되는 제목의 ID — 이 화면에서는 작품명이다. */
  titleId: string
  /** 누른 내 편성 — 편성표를 다시 받으면 새 값으로 바뀐다. */
  slot: ScheduleSlot
  now: number
  onBack: () => void
  /** 취소됐다 — 편성표는 이미 다시 받았다. */
  onCancelled: () => void
  /** 이미 없어진(또는 남의) 편성이라는 거절 — 편성표는 이미 다시 받았다. */
  onGone: () => void
  onClose: () => void
}

/**
 * 내 편성 화면 — 편성표에서 내 편성 블록을 누르면 편성하기 폼처럼 같은 모달 안에서 넘어온다. 맨 위 줄에
 * 「‹ 편성표」·닫기, 빨간 부제 「수 10/29 21:00~21:52」, 큰 제목은 작품명, 그 아래 「1~2화 · 내 편성」이다.
 * 아래는 지금 할 수 있는 일(취소·확인, 방이 열려 취소할 수 없다는 안내와 「방으로 가기」)이다.
 *
 * 누른 블록이 사라져 포커스를 잃으므로 처음 그릴 때 이 화면으로 포커스를 옮긴다.
 */
export function ScheduleSlotPanel({
  titleId,
  slot,
  now,
  onBack,
  onCancelled,
  onGone,
  onClose,
}: ScheduleSlotPanelProps) {
  const { t } = useTranslation()
  const language = useLanguage()
  const title = useAnimeTitle(slot.anime.title)
  const panelRef = useRef<HTMLDivElement>(null)
  const startsAt = Date.parse(slot.startsAt)
  const when = `${formatScheduleDay(startsAt, language)} ${formatScheduleClock(slot.startsAt) ?? ''}~${formatScheduleClock(slot.endsAt) ?? ''}`
  const episodes = formatScheduleEpisodes(slot.episodeRange, t)
  const mine = t('cowatch.schedule.mine')

  useEffect(() => {
    panelRef.current?.focus()
  }, [])

  return (
    <div
      ref={panelRef}
      tabIndex={-1}
      className="flex flex-col gap-5 outline-none"
    >
      <ScheduleModalHead
        titleId={titleId}
        title={title}
        kicker={when}
        onClose={onClose}
        onBack={onBack}
      />
      <p className="text-secondary -mt-3 text-base font-medium">
        {episodes === null
          ? mine
          : t('cowatch.schedule.slot.meta', { episodes, by: mine })}
      </p>
      <ScheduleSlotActions
        slot={slot}
        now={now}
        onCancelled={onCancelled}
        onGone={onGone}
      />
    </div>
  )
}
