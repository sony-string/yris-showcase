import { useQuery } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import { discordQueryOptions } from '@/api/discord'
import { BellIcon } from '@/components/cowatch/schedule/BellIcon'
import { SquarePlusIcon } from '@/components/cowatch/schedule/SquarePlusIcon'
import { useLanguage } from '@/hooks/use-language'
import {
  ensureScheduleMember,
  useOpenScheduleModal,
} from '@/hooks/use-open-schedule-modal'
import { track } from '@/lib/analytics'
import { isCowatchEnabled } from '@/lib/cowatch-launch'
import type { ScheduleSlot } from '@/schemas/cowatch-schedule'

/** 바탕 모자이크 칸 수 — 4열 3줄. 커버가 모자라면 돌려 채운다. */
const MOSAIC_TILES = 12

/** 이번 주 편성(끝난 것 포함)의 서로 다른 커버 — 바탕 모자이크 재료. */
function mosaicCovers(slots: readonly ScheduleSlot[]): string[] {
  const covers = [
    ...new Set(
      slots.flatMap((slot) => {
        const url = slot.anime.coverAssetUrl ?? slot.anime.bannerAssetUrl
        return url === null ? [] : [url]
      }),
    ),
  ]
  if (covers.length === 0) return []
  return Array.from(
    { length: MOSAIC_TILES },
    (_, index) => covers[index % covers.length],
  )
}

interface WeekStripEmptyProps {
  /** 이번 주 편성표 — 남은 편성은 없고, 끝난 편성이 있으면 그 커버를 바탕에 깐다. */
  slots: readonly ScheduleSlot[]
}

/**
 * 남은 편성이 없는 띠 — 「이번 주 같이보기 편성이 아직 비어 있어요」와 「편성하기」, 한국어 화면이면 「디스코드에서
 * 새 편성 소식 받기」(헤더 아이콘과 같은 초대 링크)다. 편성이 없어도 디스코드로 데려올 길을 남긴다. 바탕은 디스코드
 * 색 면이고, 이번 주에 끝난 편성의 커버가 있으면 비스듬한 모자이크로 오른쪽에 비친다.
 */
export function WeekStripEmpty({ slots }: WeekStripEmptyProps) {
  const { t } = useTranslation()
  const language = useLanguage()
  const openSchedule = useOpenScheduleModal()
  const inviteUrl =
    useQuery({ ...discordQueryOptions(), enabled: isCowatchEnabled() }).data
      ?.inviteUrl ?? null
  const covers = mosaicCovers(slots)

  async function handleScheduleClick() {
    if (await ensureScheduleMember()) openSchedule()
  }

  return (
    <section
      aria-labelledby="cowatch-week-strip-title"
      className="bg-discord text-on-schedule relative isolate flex overflow-hidden rounded-md px-4 py-6 md:px-10 md:py-10"
    >
      {covers.length > 0 && (
        <span
          aria-hidden
          className="absolute -top-5 -right-10 -z-10 grid w-[70%] -rotate-6 grid-cols-4 gap-2"
        >
          {covers.map((url, index) => (
            <img
              // 같은 커버가 되풀이되므로 자리 번호로 가른다.
              key={index}
              src={url}
              alt=""
              loading="lazy"
              className="aspect-video w-full rounded-sm object-cover"
            />
          ))}
        </span>
      )}
      <span
        aria-hidden
        className="from-discord via-discord/90 to-discord/55 absolute inset-0 -z-10 bg-linear-to-r from-35% via-55%"
      />
      <div className="flex max-w-lg flex-col gap-3">
        <h2
          id="cowatch-week-strip-title"
          className="text-xl leading-snug font-bold text-balance md:text-[28px]"
        >
          {t('cowatch.lobby.weekStrip.emptyTitle')}
        </h2>
        <p className="text-[14px] leading-relaxed font-medium md:text-[15px]">
          {t('cowatch.lobby.weekStrip.emptyBody')}
        </p>
        <div className="mt-1 flex flex-wrap gap-2.5">
          <Button
            label={t('cowatch.lobby.weekStrip.schedule')}
            variant="secondary"
            icon={<SquarePlusIcon className="size-5" aria-hidden />}
            className="bg-schedule-pill text-on-schedule-pill h-11 rounded-sm border-0 px-5 text-[15px] font-bold"
            onClick={() => void handleScheduleClick()}
          />
          {inviteUrl !== null && language === 'ko' && (
            <Button
              href={inviteUrl}
              target="_blank"
              rel="noopener noreferrer"
              label={t('cowatch.lobby.weekStrip.emptyDiscord')}
              variant="secondary"
              icon={<BellIcon className="size-4" aria-hidden />}
              className="border-on-schedule/80 text-on-schedule h-11 rounded-sm border-[1.5px] bg-transparent px-4 text-[14px] font-bold"
              onClick={() =>
                track('discord_click', { click_from: 'week_strip' })
              }
            />
          )}
        </div>
      </div>
    </section>
  )
}
