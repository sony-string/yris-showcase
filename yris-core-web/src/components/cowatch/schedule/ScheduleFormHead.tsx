import { useTranslation } from 'react-i18next'
import type { PickedAnime } from '@/hooks/use-create-room-form'
import { useLanguage } from '@/hooks/use-language'
import { useAnimeTitle } from '@/lib/anime-title'
import { scheduleColorClass } from '@/lib/cowatch-schedule-color'
import { formatSchedulePreviewMeta } from '@/lib/cowatch-schedule-labels'
import {
  formatScheduleClockAt,
  formatScheduleDay,
} from '@/lib/cowatch-schedule-time'
import type { EpisodeRange } from '@/schemas/cowatch'
import { ScheduleCoverThumb } from './ScheduleArt'
import { ScheduleModalHead } from './ScheduleModalHead'

interface ScheduleFormHeadProps {
  /** 모달 이름이 되는 제목의 ID. */
  titleId: string
  startsAt: number
  /** 고른 범위로 계산한 끝 시각 — 범위가 없거나 러닝타임을 모르면 null. */
  endsAt: number | null
  hasUnknownRuntime: boolean
  /** 고른 작품 — 고르기 전이면 null이고 미리보기를 그리지 않는다. */
  anime: PickedAnime | null
  /** 고른 회차 범위 — 아직 없으면 null. */
  episodeRange: EpisodeRange | null
  onBack: () => void
  onClose: () => void
}

/**
 * 편성하기 폼 머리 — 「‹ 편성표」·닫기, 빨간 부제 「수 10/29 21:00 시작 · 끝 21:52 예상」, 큰 제목 「편성하기」,
 * 그리고 작품을 고르면 그 작품 색의 미리보기 블록(Figma 337v2 N4). 시작은 고른 칸이라 바꿀 수 없고, 끝은
 * 회차를 고를 때마다 다시 계산한다. 러닝타임을 모르는 회차가 있으면 끝은 서버가 정한다고 적는다.
 */
export function ScheduleFormHead({
  titleId,
  startsAt,
  endsAt,
  hasUnknownRuntime,
  anime,
  episodeRange,
  onBack,
  onClose,
}: ScheduleFormHeadProps) {
  const { t } = useTranslation()
  const language = useLanguage()
  const startLabel = t('cowatch.schedule.form.startsAt', {
    day: formatScheduleDay(startsAt, language),
    time: formatScheduleClockAt(startsAt),
  })
  const endLabel =
    endsAt !== null
      ? t('cowatch.schedule.form.endsAt', {
          time: formatScheduleClockAt(endsAt),
        })
      : hasUnknownRuntime
        ? t('cowatch.schedule.form.endsUnknown')
        : null

  return (
    <>
      <ScheduleModalHead
        titleId={titleId}
        title={t('cowatch.schedule.form.title')}
        kicker={endLabel === null ? startLabel : `${startLabel} · ${endLabel}`}
        onClose={onClose}
        onBack={onBack}
      />
      {anime !== null && (
        <SchedulePreview
          anime={anime}
          startsAt={startsAt}
          endsAt={endsAt}
          episodeRange={episodeRange}
        />
      )}
    </>
  )
}

interface SchedulePreviewProps {
  anime: PickedAnime
  startsAt: number
  endsAt: number | null
  episodeRange: EpisodeRange | null
}

/**
 * 미리보기 블록 — 편성표에 들어갈 블록을 키운 모양(작품 색 단색, 각진 모서리)이다. 둘째 줄은 편성표
 * 블록과 달리 편성한 사람이 아니라 「1~2화 · 21:00~21:52」(회차 · 시각 범위)다. 고른 작품에 목록용 커버가
 * 있으면 글자 왼쪽에 16:9 썸네일을 둔다(없거나 불러오지 못하면 글자만).
 */
function SchedulePreview({
  anime,
  startsAt,
  endsAt,
  episodeRange,
}: SchedulePreviewProps) {
  const { t } = useTranslation()
  const title = useAnimeTitle(anime.title)

  return (
    <div
      className={`text-on-schedule flex min-h-[76px] items-start gap-3 px-4 pt-3.5 pb-1 ${scheduleColorClass(anime.cowatchTitleId)}`}
    >
      <ScheduleCoverThumb url={anime.coverAssetUrl ?? null} className="w-20" />
      <div className="flex min-w-0 flex-1 flex-col gap-px">
        <p className="truncate text-[18px] leading-[26px] font-bold">{title}</p>
        <p className="truncate text-base leading-5 font-medium opacity-90">
          {formatSchedulePreviewMeta(episodeRange, startsAt, endsAt, t)}
        </p>
      </div>
    </div>
  )
}
