import { useInfiniteQuery, useQueryClient } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { chatConversationsQueryOptions } from '@/api/chat'
import { guideQueryOptions } from '@/api/guide'
import { ChatButton } from '@/components/chat/ChatButton'
import { SpinnerIcon } from '@/components/chat/ChatIcons'
import { formatLastTurnTime } from '@/components/chat/chat-time'
import { useDisplayEpisode } from '@/hooks/use-display-episode'
import { useLanguage } from '@/hooks/use-language'
import type { ChatEpisodeRef } from '@/schemas/chat'

/**
 * 대화 목록 화면 (Figma `4058:1199` · 줄 `FDH12/ConversationRow` 4056:863 · SD-2).
 *
 * 줄마다 제목 · 그 대화의 기준 회차 · 마지막 시각을 보이고, 지금 열린 대화에는 표지를 붙인다.
 * 최근순이고, 더 있으면 맨 아래 버튼으로 이전 대화를 이어 붙인다. 삭제는 없다.
 */
export function ChatConversationList({
  animeId,
  current,
  activeConversationId,
  onSelect,
}: {
  animeId: number
  /** 지금 보는 회차 — 캡션의 작품 제목을 가이드 조회 캐시에서 읽는 키다. */
  current: ChatEpisodeRef
  activeConversationId: string | null
  onSelect: (conversationId: string) => void
}) {
  const { t } = useTranslation()
  const language = useLanguage()
  const queryClient = useQueryClient()
  const query = useInfiniteQuery(chatConversationsQueryOptions(animeId))
  const toDisplay = useDisplayEpisode(animeId)
  // 작품 제목은 가이드 화면이 이미 받아 둔 응답에 있다 — 캡션 한 줄을 위해 다시 조회하지 않는다.
  const animeTitle = queryClient.getQueryData(
    guideQueryOptions(language, animeId, current.season, current.episode)
      .queryKey,
  )?.anime.title

  if (query.isPending) {
    return (
      <p
        role="status"
        aria-label={t('common.loading')}
        className="text-secondary flex flex-1 items-center justify-center"
      >
        <SpinnerIcon className="size-5 motion-safe:animate-spin" />
      </p>
    )
  }
  if (query.isError) {
    return (
      <div className="flex flex-1 flex-col items-center justify-center gap-5 p-5 text-center">
        <p className="text-primary text-lg leading-6 font-medium">
          {t('chat.list.error')}
        </p>
        <ChatButton className="h-11" onClick={() => void query.refetch()}>
          {t('common.retry')}
        </ChatButton>
      </div>
    )
  }

  const conversations = query.data.pages.flatMap((page) => page.conversations)
  return (
    <div className="flex min-h-0 flex-1 flex-col overflow-y-auto">
      {animeTitle === undefined ? null : (
        <p className="border-border text-secondary border-b px-5 py-3 text-sm leading-5 font-medium">
          {t('chat.list.caption', { title: animeTitle })}
        </p>
      )}
      {conversations.length === 0 ? (
        <p className="text-secondary p-5 text-center text-sm leading-5 font-medium">
          {t('chat.list.empty')}
        </p>
      ) : (
        <ul>
          {conversations.map((conversation) => {
            const isActive =
              conversation.conversationId === activeConversationId
            const time =
              formatLastTurnTime(
                conversation.lastTurnAt,
                query.dataUpdatedAt,
                language,
              ) ?? t('chat.list.justNow')
            return (
              <li key={conversation.conversationId}>
                <button
                  type="button"
                  aria-current={isActive ? 'true' : undefined}
                  onClick={() => onSelect(conversation.conversationId)}
                  className="border-border bg-surface hover:bg-overlay-hover flex w-full flex-col gap-1.5 border-b px-5 py-3.5 text-left"
                >
                  <span className="flex w-full items-center gap-2">
                    <span className="text-primary min-w-0 flex-1 truncate text-base leading-5 font-medium">
                      {conversation.title}
                    </span>
                    {isActive ? (
                      <span className="bg-body text-secondary shrink-0 rounded-full px-2 py-1 text-sm leading-5 font-medium">
                        {t('chat.list.current')}
                      </span>
                    ) : null}
                  </span>
                  <span className="text-secondary text-sm leading-5 font-medium">
                    {conversation.answerBasis === null
                      ? time
                      : t('chat.list.meta', {
                          ...toDisplay(conversation.answerBasis),
                          time,
                        })}
                  </span>
                </button>
              </li>
            )
          })}
        </ul>
      )}
      {query.hasNextPage ? (
        <button
          type="button"
          onClick={() => void query.fetchNextPage()}
          disabled={query.isFetchingNextPage}
          className="text-primary w-full py-3.5 text-center text-sm leading-5 font-medium underline disabled:opacity-40"
        >
          {t('chat.list.more')}
        </button>
      ) : null}
    </div>
  )
}
