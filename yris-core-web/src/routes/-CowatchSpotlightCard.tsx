import { Link } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import { CowatchCover } from '@/components/CowatchCover'
import { CowatchHostLine } from '@/components/CowatchHostLine'
import {
  CowatchNowChip,
  CowatchOttPill,
  CowatchRoomStateBadge,
  CowatchViewerPill,
} from '@/components/CowatchRoomBadges'
import { track } from '@/lib/analytics'
import { useAnimeTitle } from '@/lib/anime-title'
import { useLobbyActions } from '@/lib/cowatch-lobby-actions'
import { formatNowEpisode } from '@/lib/cowatch-room-labels'
import type { RoomSummary } from '@/schemas/cowatch'

/**
 * 메인 공지 배너의 방 장 — 배너 포스터가 카드 전체를 덮고 그 위에 글씨를 얹는다.
 *
 * 두 모양이 있다. `hero`(lg 이상)는 카드 본문이 방 주소 링크이고, 「참여하기」는 그 링크 밖의 형제
 * 버튼을 오른쪽 아래에 겹쳐 둔다 — 링크 안의 버튼은 대화형 요소가 겹친다. `compact`(lg 미만)는 링크
 * 없이 카드 전체가 즉시 참여 버튼 하나다. 메인에는 공개방만 오므로 잠금 표시·회차 범위·「가이드 없음」은
 * 없다.
 *
 * 두 모양 모두 배너용 포스터(5:2)를 그린다. 배너가 없는 작품은 서버가 목록용 주소를 넣어 주므로 여기서
 * 목록용 포스터로 대체하지 않는다 — 배너 칸이 null이면 자리표시다.
 */

export type SpotlightCardVariant = 'hero' | 'compact'

const VARIANT_CLASSES = {
  hero: {
    padding: 'p-7',
    title: 'truncate text-[28px]',
    meta: 'text-base',
    button: 'right-7 bottom-7',
  },
  compact: {
    padding: 'px-[18px] py-4',
    title: 'line-clamp-2 text-[18px]',
    meta: 'text-sm',
    button: '',
  },
} as const

interface SpotlightCardProps {
  room: RoomSummary
  variant: SpotlightCardVariant
  /** 캐러셀에서 몇 번째 장인가(1부터) — 방문 분석만 쓴다. */
  position: number
  /** 카드 위 머리 문구(SPEC-FDH-391 §6) — `hero`는 「LIVE」 줄 오른쪽, `compact`는 아래 글씨 묶음 맨 위(시안). */
  eyebrow: string
}

export function SpotlightCard({
  room,
  variant,
  position,
  eyebrow,
}: SpotlightCardProps) {
  const { t } = useTranslation()
  const actions = useLobbyActions()
  const animeTitle = useAnimeTitle(room.anime.title)
  const classes = VARIANT_CLASSES[variant]
  const joinLabel = t('cowatch.room.joinLabel', { title: room.title })

  function trackClick() {
    track('home_card_click', {
      card_type: 'main_banner_cowatch',
      anime_id: room.anime.animeId ?? undefined,
      position,
    })
  }

  function handleJoin() {
    trackClick()
    actions.run({ kind: 'join', room })
  }

  const body = (
    <>
      <CowatchCover
        url={room.anime.bannerAssetUrl}
        animeTitle={animeTitle}
        className="absolute inset-0"
        isEager={variant === 'hero'}
        hasPlaceholderLabel={false}
        hasTextOverlay
      />
      {variant === 'hero' && (
        <span
          aria-hidden
          className="absolute inset-0 bg-[linear-gradient(to_bottom,rgba(0,0,0,0.05),rgba(0,0,0,0.35)_45%,rgba(0,0,0,0.82))]"
        />
      )}
      <SpotlightCardText
        room={room}
        variant={variant}
        animeTitle={animeTitle}
        eyebrow={eyebrow}
      />
    </>
  )

  if (variant === 'compact') {
    return (
      <button
        type="button"
        aria-label={joinLabel}
        disabled={actions.isJoinPending}
        onClick={handleJoin}
        className="relative block size-full overflow-hidden rounded-lg text-left"
      >
        {body}
      </button>
    )
  }

  return (
    <div className="relative size-full overflow-hidden rounded-lg">
      {/* 메인에는 로비 조건이 없어 search 없이 간다 — 메인의 search를 옮겨 싣지 않는다. 방 모달에서 참여해도
          메인에서 시작한 참여로 센다(방문 분석). */}
      <Link
        to="/cowatch/rooms/$roomId"
        params={{ roomId: room.roomId }}
        state={{ cowatchJoinFrom: 'home' }}
        aria-label={room.title}
        onClick={trackClick}
        className="absolute inset-0 block"
      >
        {body}
      </Link>
      <div className={`absolute z-10 ${classes.button}`}>
        <Button
          label={joinLabel}
          variant="secondary"
          isDisabled={actions.isJoinPending}
          className="bg-surface text-primary h-10 rounded-[10px] border-0 px-5.5 text-base font-bold"
          onClick={handleJoin}
        >
          {t('cowatch.room.join')}
        </Button>
      </div>
    </div>
  )
}

/** 카드 위 글씨 — 위에 「LIVE」·방 OTT·시청자 수, 아래에 현재 회차 칩 + 작품명 → 방제 → 방장 줄. */
function SpotlightCardText({
  room,
  variant,
  animeTitle,
  eyebrow,
}: Pick<SpotlightCardProps, 'room' | 'variant' | 'eyebrow'> & {
  animeTitle: string
}) {
  const { t } = useTranslation()
  const nowEpisode = formatNowEpisode(room, t)
  const classes = VARIANT_CLASSES[variant]
  const isCompact = variant === 'compact'

  return (
    <span
      className={`relative flex size-full flex-col justify-between text-white ${classes.padding}`}
    >
      <span className="flex items-center gap-2.5">
        <CowatchRoomStateBadge scheduledStartsAt={room.scheduledStartsAt} />
        <CowatchOttPill provider={room.provider} />
        <CowatchViewerPill count={room.viewerCount} />
        {!isCompact && (
          <span className="truncate text-sm opacity-90">{eyebrow}</span>
        )}
      </span>
      <span className="flex min-w-0 flex-col gap-2">
        {isCompact && <span className="text-[13px] opacity-90">{eyebrow}</span>}
        <span className="flex items-center gap-2">
          {nowEpisode !== null && <CowatchNowChip>{nowEpisode}</CowatchNowChip>}
          <span className={`truncate font-medium ${classes.meta}`}>
            {animeTitle}
          </span>
        </span>
        <span data-clarity-mask="true" className={`font-bold ${classes.title}`}>
          {room.title}
        </span>
        <span className={classes.meta}>
          <CowatchHostLine room={room} />
        </span>
      </span>
    </span>
  )
}
