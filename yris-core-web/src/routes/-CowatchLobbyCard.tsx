import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import { CowatchCover } from '@/components/CowatchCover'
import { CowatchGuideTag } from '@/components/CowatchGuideTag'
import { CowatchHostLine } from '@/components/CowatchHostLine'
import {
  CowatchNowChip,
  CowatchOttPill,
  CowatchPrivatePill,
  CowatchRoomStateBadge,
  CowatchViewerPill,
} from '@/components/CowatchRoomBadges'
import { useAnimeTitle } from '@/lib/anime-title'
import { useLobbyActions } from '@/lib/cowatch-lobby-actions'
import { formatEpisodeRange, formatNowEpisode } from '@/lib/cowatch-room-labels'
import type { RoomSummary } from '@/schemas/cowatch'

interface CowatchLobbyCardProps {
  room: RoomSummary
}

/**
 * 로비 방 카드 — 커버 위에 「LIVE」·잠금 표시·방 OTT(왼쪽)와 시청자 수(오른쪽), 본문에 방제 → 회차 줄 →
 * 작품명 줄 → 방장 줄 → 「참여하기」. 시작 전인 편성 방은 「LIVE」 자리에 「21:00 시작」을 그리고 방장 줄에서
 * 시작 시각을 뺀다.
 *
 * 작품명은 본문 한 줄(넘치면 말줄임)과 커버 자리표시에 쓴다. 커버 그림은 대체 텍스트를 비운다 — 바로
 * 아래 줄에 작품명이 있어 두 번 읽히지 않게. 방 종류 값은 열거를 닫지
 * 않으므로 `'PRIVATE'`일 때만 잠금 표시를 그린다. 「참여하기」의 이름에 방제를 넣어 카드마다 버튼을
 * 구별한다.
 */
export function CowatchLobbyCard({ room }: CowatchLobbyCardProps) {
  const { t } = useTranslation()
  const actions = useLobbyActions()
  const animeTitle = useAnimeTitle(room.anime.title)
  const nowEpisode = formatNowEpisode(room, t)
  const isPrivate = room.visibility === 'PRIVATE'

  return (
    <article className="border-border bg-surface flex h-full flex-col overflow-hidden rounded-lg border">
      <div className="relative">
        <CowatchCover
          url={room.anime.coverAssetUrl}
          animeTitle={animeTitle}
          className="aspect-video w-full"
          isDecorative
          hasPlaceholderLabel
        />
        <div className="absolute inset-x-3 top-3 flex items-start justify-between gap-1.5">
          <div className="flex gap-1.5">
            <CowatchRoomStateBadge scheduledStartsAt={room.scheduledStartsAt} />
            {isPrivate && <CowatchPrivatePill />}
            <CowatchOttPill provider={room.provider} />
          </div>
          <CowatchViewerPill count={room.viewerCount} />
        </div>
      </div>
      <div className="flex flex-1 flex-col gap-2.5 px-4 pt-3.5 pb-4">
        <h3
          data-clarity-mask="true"
          className="text-primary truncate text-[15px] font-bold"
        >
          {room.title}
        </h3>
        <div className="flex flex-wrap items-center gap-2">
          {nowEpisode !== null && <CowatchNowChip>{nowEpisode}</CowatchNowChip>}
          <span className="text-secondary text-sm">
            {formatEpisodeRange(room.episodeRange, t)}
          </span>
          {room.anime.animeId === null && <CowatchGuideTag hasGuide={false} />}
        </div>
        <p className="text-primary truncate text-sm font-medium">
          {animeTitle}
        </p>
        <p className="text-secondary text-sm">
          <CowatchHostLine room={room} />
        </p>
        <div className="mt-auto">
          <Button
            label={t('cowatch.room.joinLabel', { title: room.title })}
            variant="primary"
            width="100%"
            isDisabled={actions.isJoinPending}
            className="h-9 rounded-[10px] text-[13px] font-bold"
            onClick={() => actions.run({ kind: 'join', room })}
          >
            {t('cowatch.room.join')}
          </Button>
        </div>
      </div>
    </article>
  )
}
