import type { ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import { Skeleton } from '@astryxdesign/core/Skeleton'
import { CowatchCover } from '@/components/CowatchCover'
import {
  CowatchLiveBadge,
  CowatchNowChip,
  CowatchPrivatePill,
  CowatchViewerPill,
} from '@/components/CowatchRoomBadges'
import type { HandoffRoom } from '@/hooks/use-handoff-room'
import { useLanguage } from '@/hooks/use-language'
import { useAnimeTitle } from '@/lib/anime-title'
import {
  formatEpisodeRange,
  formatHostLine,
  formatNowEpisode,
} from '@/lib/cowatch-room-labels'
import type { RoomSnapshot } from '@/schemas/cowatch'
import { SECONDARY_SURFACE } from '../modal-styles'
import { HANDOFF_BUTTON } from './handoff-styles'

/** 대상 칸 — 위에 칸 이름(「들어가려던 방」·「만들던 방」), 아래에 내용. */
export function HandoffTargetSlot({
  label,
  children,
}: {
  label: string
  children: ReactNode
}) {
  return (
    <div className="flex w-full max-w-md flex-col gap-2 text-left">
      <p className="text-secondary text-sm font-bold">{label}</p>
      {children}
    </div>
  )
}

interface TargetRoomSlotProps {
  room: HandoffRoom
}

/**
 * 들어가려던 방 칸 — 받는 중이면 자리표시, 받았으면 방 카드, 실패면 안내와 「다시 시도」.
 *
 * 대상이 방이 아니거나 회원도 비회원도 아니거나 방이 끝났·없으면 칸을 그리지 않는다.
 */
export function TargetRoomSlot({ room }: TargetRoomSlotProps) {
  const { t } = useTranslation()

  if (room.state === 'none' || room.state === 'gone') return null
  return (
    <HandoffTargetSlot label={t('cowatch.handoffTarget.room')}>
      {room.state === 'loading' && (
        <div
          role="status"
          aria-label={t('cowatch.lobby.loading')}
          className="border-border bg-surface flex flex-col gap-2.5 rounded-lg border p-4"
        >
          <Skeleton width="60%" height={16} />
          <Skeleton width="40%" height={12} />
          <Skeleton width="50%" height={12} />
        </div>
      )}
      {room.state === 'failed' && (
        <div className="border-border bg-surface flex flex-col items-center gap-3 rounded-lg border p-5 text-center">
          <p className="text-secondary text-sm">
            {t('cowatch.handoffTarget.loadFailed')}
          </p>
          <Button
            type="button"
            variant="secondary"
            label={t('cowatch.handoffTarget.retry')}
            className={`${HANDOFF_BUTTON} ${SECONDARY_SURFACE}`}
            onClick={room.retry}
          />
        </div>
      )}
      {room.state === 'ready' && room.snapshot !== null && (
        <TargetRoomCard room={room.snapshot} />
      )}
    </HandoffTargetSlot>
  )
}

/**
 * 들어가려던 방 카드 — 커버, LIVE·잠금 표시, 시청자 수, 방 제목, 작품명, 회차 줄, 방장 줄.
 *
 * 「참여하기」는 없다 — 입장은 설치 확인 화면의 버튼이 한다. 비번방 비참여자에게 가려진 칸(지금 회차)은
 * 그 줄을 빼고 그린다.
 */
export function TargetRoomCard({ room }: { room: RoomSnapshot }) {
  const { t } = useTranslation()
  const language = useLanguage()
  const animeTitle = useAnimeTitle(room.anime.title)
  const nowEpisode = formatNowEpisode(
    { episodeRange: room.episodeRange, nowEpisode: room.sync?.episode ?? null },
    t,
  )

  return (
    <article className="border-border bg-surface flex gap-4 rounded-lg border p-4">
      <CowatchCover
        url={room.anime.coverAssetUrl}
        animeTitle={animeTitle}
        className="aspect-video w-28 shrink-0 rounded-md"
        isEager
      />
      <div className="flex min-w-0 flex-1 flex-col gap-1.5">
        <div className="flex items-start justify-between gap-2">
          <div className="flex shrink-0 gap-1.5">
            {room.status === 'LIVE' && <CowatchLiveBadge />}
            {room.visibility === 'PRIVATE' && <CowatchPrivatePill />}
          </div>
          <CowatchViewerPill count={room.viewerCount} />
        </div>
        <h2
          data-clarity-mask="true"
          className="text-primary text-[15px] font-bold"
        >
          {room.title}
        </h2>
        <p className="text-primary text-sm">{animeTitle}</p>
        <div className="flex flex-wrap items-center gap-2">
          {nowEpisode !== null && <CowatchNowChip>{nowEpisode}</CowatchNowChip>}
          <span className="text-secondary text-sm">
            {formatEpisodeRange(room.episodeRange, t)}
          </span>
        </div>
        <p className="text-secondary text-sm">
          {formatHostLine(room, language, t)}
        </p>
      </div>
    </article>
  )
}
