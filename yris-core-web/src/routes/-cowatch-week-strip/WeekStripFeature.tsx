import { useTranslation } from 'react-i18next'
import {
  ScheduleLivePill,
  ScheduleOttPill,
} from '@/components/CowatchRoomBadges'
import { useLanguage } from '@/hooks/use-language'
import { useAnimeTitle } from '@/lib/anime-title'
import {
  formatStripEpisodes,
  formatStripRange,
  formatStripWhen,
} from '@/lib/cowatch-week-strip'
import type { ScheduleSlot } from '@/schemas/cowatch-schedule'

/**
 * 작품명이 남겨 둘 최소 폭 — 84px(28px 굵은 글씨 세 글자)(SPEC-FDH-409-web §3.6, SD-26). 작품명과 편성 OTT 칩은 줄바꿈
 * 있는 한 묶음이고, 묶음 폭이 「이 폭 + 간격 + 칩」보다 좁으면 칩만 작품명 아래 줄로 내려간다.
 */
const TITLE_MIN_BASIS = 'basis-21'

interface WeekStripFeatureProps {
  slot: ScheduleSlot
  now: number
}

/**
 * 띠 소개 줄 — 바탕 그림이 된 편성을 크게 말한다. 방송 중이면 「● LIVE」와 「지금 방송중」, 아니면 「오늘 20:00
 * 시작」 알약, 그 아래 작품명(바로 오른쪽에 편성 OTT 알약, SD-26)과 회차 · 시각 범위다. 휴대폰은 위쪽에 그림이 보이게 한 단 내려 둔다.
 *
 * 고른 카드가 바뀌면 글이 바뀐다 — 화면 읽기는 카드 자체를 읽으므로 따로 알리지 않는다.
 */
export function WeekStripFeature({ slot, now }: WeekStripFeatureProps) {
  const { t } = useTranslation()
  const language = useLanguage()
  const title = useAnimeTitle(slot.anime.title)
  const range = formatStripRange(slot, language)
  const episodes = formatStripEpisodes(slot.episodeRange, t)

  return (
    <div className="flex max-w-xl flex-col gap-1 px-3.5 pt-14 md:px-7 md:pt-0">
      {slot.status === 'LIVE' ? (
        <span className="flex items-center gap-1.5">
          <ScheduleLivePill />
          <span className="text-[12px] font-bold">
            {t('cowatch.lobby.weekStrip.onAir')}
          </span>
        </span>
      ) : (
        <span className="bg-schedule-pill text-on-schedule-pill self-start rounded-full px-2 py-px text-[11px] font-bold">
          {t('cowatch.lobby.weekStrip.startsAt', {
            when: formatStripWhen(slot, now, language, t),
          })}
        </span>
      )}
      {/* 작품명과 편성 OTT 칩 — 자리가 없으면 칩만 작품명 아래 줄로 내려간다. */}
      <div className="flex min-w-0 flex-wrap items-center gap-x-2 gap-y-1">
        <p
          className={`max-w-max min-w-0 grow ${TITLE_MIN_BASIS} truncate text-xl font-bold md:text-[28px] md:leading-9`}
        >
          {title}
        </p>
        <ScheduleOttPill provider={slot.provider} />
      </div>
      <p className="text-on-schedule/92 text-[13px] font-medium md:text-[14px]">
        {range === null ? episodes : `${episodes} · ${range}`}
      </p>
    </div>
  )
}
