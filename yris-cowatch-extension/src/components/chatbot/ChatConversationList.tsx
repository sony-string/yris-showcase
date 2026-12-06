import { useInfiniteQuery } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { chatConversationsQueryOptions } from '@/lib/chatbot/api'
import { ChatButton } from '@/components/chatbot/ChatButton'
import { SpinnerIcon } from '@/components/chatbot/ChatIcons'
import { formatLastTurnTime } from '@/components/chatbot/chat-time'
import { useDisplayEpisode } from '@/lib/chatbot/display-episode'
import { useLanguage } from '@/hooks/use-language'

/**
 * 대화 목록 화면 (Figma `4058:1199` · 줄 `FDH12/ConversationRow` 4056:863 · SD-2).
 *
 * 줄마다 제목 · 그 대화의 기준 회차 · 마지막 시각을 보이고, 지금 열린 대화에는 표지를 붙인다.
 * 최근순이고, 더 있으면 맨 아래 버튼으로 이전 대화를 이어 붙인다. 삭제는 없다.
 */
export function ChatConversationList({
  animeId,
  animeTitle,
  activeConversationId,
  onSelect,
}: {
  animeId: number
  /** 캡션의 작품 제목 — 방 스냅샷 `anime.title`에서 패널 언어로 고른 값이다. 없으면 빈 문자열. */
  animeTitle: string
  activeConversationId: string | null
  onSelect: (conversationId: string) => void
}) {
  const { t } = useTranslation()
  const { language } = useLanguage()
  const query = useInfiniteQuery(chatConversationsQueryOptions(animeId))
  const toDisplay = useDisplayEpisode(animeId)

  if (query.isPending) {
    return (
      <p
        role="status"
        aria-label={t('chatbot.common.loading')}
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
          {t('chatbot.list.error')}
        </p>
        <ChatButton className="h-11" onClick={() => void query.refetch()}>
          {t('chatbot.common.retry')}
        </ChatButton>
      </div>
    )
  }

  const conversations = query.data.pages.flatMap((page) => page.conversations)
  return (
    <div className="flex min-h-0 flex-1 flex-col overflow-y-auto">
      {animeTitle === '' ? null : (
        <p className="border-border text-secondary border-b px-5 py-3 text-sm leading-5 font-medium">
          {t('chatbot.list.caption', { title: animeTitle })}
        </p>
      )}
      {conversations.length === 0 ? (
        <p className="text-secondary p-5 text-center text-sm leading-5 font-medium">
          {t('chatbot.list.empty')}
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
              ) ?? t('chatbot.list.justNow')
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
                        {t('chatbot.list.current')}
                      </span>
                    ) : null}
                  </span>
                  <span className="text-secondary text-sm leading-5 font-medium">
                    {conversation.answerBasis === null
                      ? time
                      : t('chatbot.list.meta', {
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
          {t('chatbot.list.more')}
        </button>
      ) : null}
    </div>
  )
}
