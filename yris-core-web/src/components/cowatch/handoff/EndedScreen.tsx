import { useEffect, useState } from 'react'
import { Link, useNavigate } from '@tanstack/react-router'
import { useQuery } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { Icon } from '@astryxdesign/core/Icon'
import { Skeleton } from '@astryxdesign/core/Skeleton'
import {
  cowatchSuggestionsQueryOptions,
  ENDED_SUGGESTION_COUNT,
} from '@/api/cowatch-suggestions'
import { useHandoffRoom } from '@/hooks/use-handoff-room'
import {
  LobbyActionsContext,
  useCowatchActions,
} from '@/lib/cowatch-lobby-actions'
import { parseHandoffTarget } from '@/lib/cowatch-handoff-target'
import { CowatchLobbyCard } from '@/routes/-CowatchLobbyCard'
import type { HandoffSearch } from '@/routes/-cowatch-handoff-search'
import { HandoffLayout } from './HandoffLayout'
import { PRIMARY_LINK } from './handoff-styles'

/**
 * `/cowatch/ended` 본문(W12) — 들어가려던 방이 끝났다는 안내와 같은 작품 공개방 추천 0~2개.
 *
 * 방을 받아 끝난 방이면 그 작품의 공개방을 시청자순으로 한 번 받는다. 방이 아직 진행 중이면 방 모달로
 * 옮긴다. 방을 받지 못했거나(없음·오류·회원도 비회원도 아님) 대상이 방이 아니거나 추천 조회가 실패하면 카드 없이
 * 제목과 「같이보기 목록으로」만 보인다. 카드의 「참여하기」는 로비 밖 참여다.
 */
export function EndedScreen({ search }: { search: HandoffSearch }) {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const [target] = useState(() => parseHandoffTarget(search))
  const roomId = target.kind === 'room' ? target.roomId : null
  const room = useHandoffRoom(roomId)
  const endedRoom = room.snapshot?.status === 'ENDED' ? room.snapshot : null
  const suggestions = useQuery({
    ...cowatchSuggestionsQueryOptions(
      endedRoom?.anime.cowatchTitleId ?? 0,
      roomId ?? '',
    ),
    enabled: endedRoom !== null,
  })
  const cards = suggestions.data ?? []
  const isLoading =
    room.state === 'loading' || (endedRoom !== null && suggestions.isPending)
  const actions = useCowatchActions('main', cards.length > 0)

  useEffect(() => {
    if (room.state !== 'ready' || roomId === null) return
    void navigate({
      to: '/cowatch/rooms/$roomId',
      params: { roomId },
      replace: true,
    })
  }, [navigate, room.state, roomId])

  return (
    <LobbyActionsContext value={actions}>
      <HandoffLayout
        icon={<Icon icon="clock" size="lg" />}
        title={t('cowatch.ended.title')}
        body={t(
          isLoading || cards.length > 0
            ? 'cowatch.ended.body'
            : 'cowatch.ended.bodyNoRooms',
        )}
        focusKey="ended"
        target={
          (isLoading || cards.length > 0) && (
            <section
              aria-label={t('cowatch.ended.others')}
              className="flex w-full flex-col gap-2 text-left"
            >
              <p className="text-secondary text-sm font-bold">
                {t('cowatch.ended.others')}
              </p>
              {isLoading ? (
                <SuggestionSkeletons />
              ) : (
                <ul className="m-0 grid list-none grid-cols-1 gap-4 p-0 sm:grid-cols-2">
                  {cards.map((card) => (
                    <li key={card.roomId}>
                      <CowatchLobbyCard room={card} />
                    </li>
                  ))}
                </ul>
              )}
            </section>
          )
        }
        actions={
          <Link to="/cowatch" className={PRIMARY_LINK}>
            {t('cowatch.handoffTarget.toList')}
          </Link>
        }
      />
    </LobbyActionsContext>
  )
}

/** 추천 카드 자리표시 2개. */
function SuggestionSkeletons() {
  const { t } = useTranslation()

  return (
    <div
      role="status"
      aria-label={t('cowatch.lobby.loading')}
      className="grid grid-cols-1 gap-4 sm:grid-cols-2"
    >
      {Array.from({ length: ENDED_SUGGESTION_COUNT }, (_, index) => (
        <div
          key={index}
          aria-hidden
          className="border-border bg-surface flex flex-col gap-2.5 rounded-lg border p-4"
        >
          <Skeleton width="70%" height={16} index={index} />
          <Skeleton width="50%" height={12} index={index} />
          <Skeleton height={36} index={index} />
        </div>
      ))}
    </div>
  )
}
