import type { PointerEvent } from 'react'
import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import { BellIcon } from '@/components/cowatch/schedule/BellIcon'
import { ScheduleOttPill } from '@/components/CowatchRoomBadges'
import { ScheduleCoverThumb } from '@/components/cowatch/schedule/ScheduleArt'
import { useDiscordAlarmUrl } from '@/hooks/use-discord-alarm-url'
import { useLanguage } from '@/hooks/use-language'
import { useOpenScheduledRoom } from '@/hooks/use-open-schedule-modal'
import { track } from '@/lib/analytics'
import { useAnimeTitle } from '@/lib/anime-title'
import { scheduleColorClass } from '@/lib/cowatch-schedule-color'
import {
  formatStripEpisodes,
  formatStripWhen,
  isJoinableSlot,
} from '@/lib/cowatch-week-strip'
import type { ScheduleSlot } from '@/schemas/cowatch-schedule'

/**
 * 작품명이 남겨 둘 최소 폭 — 40px(13~14px 굵은 글씨 세 글자)(SPEC-FDH-409-web §3.6, SD-26). 작품명과 편성 OTT 칩은
 * 줄바꿈 있는 한 묶음이고, 묶음 폭이 「이 폭 + 간격 + 칩」보다 좁으면 칩만 작품명 아래 줄로 내려간다.
 */
const TITLE_MIN_BASIS = 'basis-10'

/** 카드 아래 버튼 — 휴대폰 손가락 크기(44px)에 맞춘다. */
const ACTION = 'h-11 w-full rounded-sm px-2 text-[13px] font-bold'

interface WeekStripCardProps {
  slot: ScheduleSlot
  now: number
  isActive: boolean
  /** 이 카드를 띠의 고른 편성으로 — 마우스를 올리거나 카드 안 버튼에 포커스가 오면. */
  onActivate: () => void
}

/**
 * 편성 카드 — 흰 면에 16:9 커버(왼쪽 아래 시각 글자), 작품명(바로 오른쪽에 편성 OTT 알약, SD-26), 회차, 그리고 할 일
 * 하나. 방송 중·입장 가능
 * 편성은 「바로 입장」(방 주소 모달로), 예정 편성은 「디스코드로 알림 받기」(편성표 블록의 종과 같은 링크)다.
 * 알림 링크가 없는 예정 편성(영어 화면·이벤트가 아직 없는 편성)은 버튼 없이 보이기만 한다. 고른 카드는 흰 테두리로
 * 띄운다.
 */
export function WeekStripCard({
  slot,
  now,
  isActive,
  onActivate,
}: WeekStripCardProps) {
  const { t } = useTranslation()
  const language = useLanguage()
  const title = useAnimeTitle(slot.anime.title)
  const alarmUrl = useDiscordAlarmUrl(slot)
  const openRoom = useOpenScheduledRoom()
  const when = formatStripWhen(slot, now, language, t)

  function handlePointerEnter(event: PointerEvent) {
    if (event.pointerType === 'mouse') onActivate()
  }

  function renderAction() {
    if (isJoinableSlot(slot)) {
      const { roomId } = slot
      return (
        <Button
          label={t('cowatch.lobby.weekStrip.join')}
          variant="primary"
          className={ACTION}
          onClick={() => openRoom(roomId)}
        />
      )
    }
    if (alarmUrl === null) return null
    return (
      <Button
        href={alarmUrl.href}
        target={alarmUrl.target}
        rel={alarmUrl.rel}
        variant="secondary"
        label={t('cowatch.lobby.weekStrip.alarm')}
        aria-label={t('cowatch.lobby.weekStrip.alarmFor', { title, when })}
        icon={<BellIcon className="size-4" aria-hidden />}
        className={`${ACTION} border-discord text-discord border-[1.5px] bg-transparent`}
        onClick={() => track('discord_click', { click_from: 'week_strip' })}
      />
    )
  }

  return (
    <li
      onPointerEnter={handlePointerEnter}
      onFocus={onActivate}
      className={`bg-surface text-primary flex w-[148px] shrink-0 snap-start flex-col gap-1.5 rounded-md p-1.5 md:w-[196px] md:gap-2 md:p-2 ${isActive ? 'ring-on-schedule shadow-lg ring-[3px]' : 'shadow-sm'}`}
    >
      <div
        className={`${scheduleColorClass(slot.anime.cowatchTitleId)} relative aspect-video overflow-hidden rounded-sm`}
      >
        <ScheduleCoverThumb
          url={slot.anime.coverAssetUrl ?? slot.anime.bannerAssetUrl}
          className="w-full rounded-none"
          isEager
        />
        <span className="absolute bottom-1.5 left-1.5 rounded-[5px] bg-black/85 px-1.5 text-[11px] leading-[18px] font-bold text-white">
          {when}
        </span>
      </div>
      <div className="flex min-w-0 flex-col px-0.5">
        {/* 작품명과 편성 OTT 칩 — 흰 면이라 칩에 테두리를 더한다. 자리가 없으면 칩만 작품명 아래 줄로 내려간다. */}
        <div className="flex min-w-0 flex-wrap items-center gap-x-1.5 gap-y-0.5">
          <p
            className={`max-w-max min-w-0 grow ${TITLE_MIN_BASIS} truncate text-[13px] font-bold md:text-[14px]`}
          >
            {title}
          </p>
          <ScheduleOttPill
            provider={slot.provider}
            className="ring-border ring-1"
          />
        </div>
        <p className="text-secondary truncate text-[11px] md:text-[12px]">
          {formatStripEpisodes(slot.episodeRange, t)}
        </p>
      </div>
      <div className="mt-auto">{renderAction()}</div>
    </li>
  )
}
