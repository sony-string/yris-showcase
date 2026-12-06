import { useId } from 'react'
import { useTranslation } from 'react-i18next'
import { ChatButton } from '@/components/chatbot/ChatButton'
import { ChatOverlay } from '@/components/chatbot/ChatOverlay'
import { useDisplayEpisode } from '@/lib/chatbot/display-episode'
import type { ChatEpisodeRef } from '@/schemas/chatbot'

/**
 * 「새 대화」 확인 (Figma `2465:130`) — 확인하면 다음 질문이 새 대화로 가고 기준이 지금 보는 회차에서
 * 다시 시작한다. 이전 대화는 목록에 남는다(SD-2).
 */
export function ChatNewChatConfirm({
  animeId,
  current,
  onConfirm,
  onClose,
}: {
  /** 안내 문구의 회차를 표시 번호로 적을 회차 목록의 작품(FDH-371). */
  animeId: number
  current: ChatEpisodeRef
  onConfirm: () => void
  onClose: () => void
}) {
  const { t } = useTranslation()
  const toDisplay = useDisplayEpisode(animeId)
  const titleId = useId()
  return (
    <ChatOverlay labelledBy={titleId} onClose={onClose}>
      <h3 id={titleId} className="text-primary text-lg leading-6 font-medium">
        {t('chatbot.newChat.title')}
      </h3>
      <p className="text-secondary text-sm leading-5 font-medium">
        {t('chatbot.newChat.description', toDisplay(current))}
      </p>
      <div className="flex gap-2">
        <ChatButton className="h-11 flex-1" onClick={onClose}>
          {t('chatbot.newChat.cancel')}
        </ChatButton>
        <ChatButton
          variant="primary"
          className="h-11 flex-1"
          onClick={onConfirm}
        >
          {t('chatbot.newChat.confirm')}
        </ChatButton>
      </div>
    </ChatOverlay>
  )
}
