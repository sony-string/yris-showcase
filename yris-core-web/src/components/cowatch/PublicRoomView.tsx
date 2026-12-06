import { useId, type ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { CowatchLiveTag, CowatchNowChip } from '@/components/CowatchRoomBadges'
import { useLanguage } from '@/hooks/use-language'
import { useAnimeTitle } from '@/lib/anime-title'
import { formatNowEpisode, formatRoomDetail } from '@/lib/cowatch-room-labels'
import type { RoomSnapshot } from '@/schemas/cowatch'
import { RoomModalFrame } from './CowatchModalFrame'

interface PublicRoomViewProps {
  room: RoomSnapshot
  /** 요약 아래 배너(일반 실패). */
  banner?: ReactNode
  /** 안내 줄 — 참여 전 안내, 인계 완료 안내, 활성화 만료면 없음. */
  hint: ReactNode
  /** 버튼 줄 — 「목록으로」와 주 버튼. */
  actions: ReactNode
  onClose: () => void
}

/**
 * 공개방 모달(4a)의 틀 — 인계 완료(3e)·활성화 만료도 같은 틀을 쓴다.
 *
 * 윗줄 LIVE 태그와 「n명 시청 중 · 작품명」 → 방 제목(모달 이름) → 「지금 n화」 칩과 「범위 · 방장
 * 닉네임 · 시작 시각」 → 안내 → 버튼 줄. 「지금 n화」는 진행 회차가 있을 때만이다. 방장은 닉네임만
 * 보이고(코드 없음), 닉네임이 없으면 방장 조각째 뺀다.
 */
export function PublicRoomView({
  room,
  banner,
  hint,
  actions,
  onClose,
}: PublicRoomViewProps) {
  const { t } = useTranslation()
  const language = useLanguage()
  const titleId = useId()
  const animeTitle = useAnimeTitle(room.anime.title)
  const now = formatNowEpisode(
    { episodeRange: room.episodeRange, nowEpisode: room.sync?.episode ?? null },
    t,
  )
  const detailLine = formatRoomDetail(room, room.host.nickname, language, t)

  return (
    <RoomModalFrame labelledBy={titleId} gapClass="gap-3" onClose={onClose}>
      <p className="flex items-center gap-2">
        <CowatchLiveTag />
        <span className="text-secondary text-[13px] font-medium">
          {t('cowatch.roomModal.watching', { count: room.viewerCount })} ·{' '}
          {animeTitle}
        </span>
      </p>
      <h2
        data-clarity-mask="true"
        id={titleId}
        className="text-primary text-[18px] font-bold wrap-anywhere"
      >
        {room.title}
      </h2>
      <p className="flex flex-wrap items-center gap-2">
        {now !== null && <CowatchNowChip>{now}</CowatchNowChip>}
        <span data-clarity-mask="true" className="text-secondary text-[13px]">
          {detailLine}
        </span>
      </p>
      {banner}
      {hint}
      <div className="flex gap-2">{actions}</div>
    </RoomModalFrame>
  )
}
