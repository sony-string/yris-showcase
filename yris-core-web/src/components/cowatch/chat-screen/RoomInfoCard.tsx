import { useId } from 'react'
import { useTranslation } from 'react-i18next'
import { CowatchCover } from '@/components/CowatchCover'
import { CowatchLiveTag } from '@/components/CowatchRoomBadges'
import { useChatRoomContext } from '@/components/cowatch/chat/ChatRoom'
import { useLanguage } from '@/hooks/use-language'
import { useAnimeTitle } from '@/lib/anime-title'
import { formatRoomDetail } from '@/lib/cowatch-room-labels'
import { useRoomState } from '@/lib/cowatch/room/room-state'
import { useChatScreen } from './chat-screen-context'

/**
 * PC 배치 왼쪽 열의 방 정보(시안 PcChat) — 작품 포스터(목록용, 없으면 배너), LIVE와 「n명 시청 중 · 작품명」, 방 제목, 「범위 · 방장 ·
 * 시작」. 시청자 수와 방장은 방 상태를 따라간다.
 */
export function RoomInfoCard() {
  const { t } = useTranslation()
  const language = useLanguage()
  const titleId = useId()
  const { roomId, room } = useChatScreen()
  const { viewerCount } = useChatRoomContext()
  const roomState = useRoomState(roomId)
  const animeTitle = useAnimeTitle(room.anime.title)
  const host = roomState?.hostDisplay?.nickname ?? room.host.nickname

  return (
    <section
      aria-labelledby={titleId}
      className="border-border bg-surface flex items-start gap-5 rounded-lg border px-6 py-[22px]"
    >
      <CowatchCover
        url={room.anime.coverAssetUrl ?? room.anime.bannerAssetUrl}
        animeTitle={animeTitle}
        className="aspect-[2/3] w-[72px] shrink-0 rounded-md"
        isEager
        hasPlaceholderLabel={false}
      />
      <div className="flex min-w-0 flex-col gap-2">
        <p className="flex flex-wrap items-center gap-2">
          <CowatchLiveTag />
          <span className="text-secondary text-[13px]">
            {t('cowatch.roomModal.watching', {
              count: viewerCount ?? room.viewerCount,
            })}{' '}
            · {animeTitle}
          </span>
        </p>
        <h1
          id={titleId}
          data-clarity-mask="true"
          className="text-primary text-2xl leading-[1.35] font-bold wrap-anywhere"
        >
          {room.title}
        </h1>
        <p data-clarity-mask="true" className="text-secondary text-[13.5px]">
          {formatRoomDetail(room, host, language, t)}
        </p>
      </div>
    </section>
  )
}
