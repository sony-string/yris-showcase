import { useId, type ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { LockIcon } from '@/components/CowatchIcons'
import { useAnimeTitle } from '@/lib/anime-title'
import { formatEpisodeRange } from '@/lib/cowatch-room-labels'
import type { RoomSnapshot } from '@/schemas/cowatch'
import { RoomModalFrame } from './CowatchModalFrame'

interface PrivateRoomViewProps {
  room: RoomSnapshot
  /** 요약 아래 배너(시도 초과·일반 실패). */
  banner?: ReactNode
  /** 비밀번호 칸과 오류 문구, 버튼 줄. */
  children: ReactNode
  onClose: () => void
}

/**
 * 비번방 모달(3a~3c)의 틀 — 가운데 정렬 머리(자물쇠 배지 → 「비번방이에요」(모달 이름) → 안내) →
 * 요약 상자(방 제목 / 「작품 · 범위 · n명」) → 배너 → 비밀번호 칸·버튼 줄.
 *
 * 방장과 「지금 n화」는 없다 — 비번방에 참여하지 않은 사람에게는 서버가 진행 상태를 가려 보낸다.
 */
export function PrivateRoomView({
  room,
  banner,
  children,
  onClose,
}: PrivateRoomViewProps) {
  const { t } = useTranslation()
  const titleId = useId()
  const animeTitle = useAnimeTitle(room.anime.title)
  const summary = [
    animeTitle,
    formatEpisodeRange(room.episodeRange, t),
    t('cowatch.roomModal.people', { count: room.viewerCount }),
  ].join(' · ')

  return (
    <RoomModalFrame labelledBy={titleId} gapClass="gap-3.5" onClose={onClose}>
      <div className="flex flex-col items-center gap-2 text-center">
        <span className="bg-body flex size-14 items-center justify-center rounded-full">
          <LockIcon className="text-primary size-6" />
        </span>
        <h2 id={titleId} className="text-primary text-lg font-bold">
          {t('cowatch.join.privateTitle')}
        </h2>
        <p className="text-secondary text-base font-medium">
          {t('cowatch.join.privateHint')}
        </p>
      </div>
      <div className="bg-body flex flex-col gap-1 rounded-md px-4 py-3">
        <p
          data-clarity-mask="true"
          className="text-primary text-base font-bold wrap-anywhere"
        >
          {room.title}
        </p>
        <p className="text-secondary text-sm">{summary}</p>
      </div>
      {banner}
      {children}
    </RoomModalFrame>
  )
}
