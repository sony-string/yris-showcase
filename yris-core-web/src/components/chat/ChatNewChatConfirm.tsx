import { useId } from 'react'
import { useTranslation } from 'react-i18next'
import { ChatButton } from '@/components/chat/ChatButton'
import { ChatOverlay } from '@/components/chat/ChatOverlay'
import { useDisplayEpisode } from '@/hooks/use-display-episode'
import type { ChatEpisodeRef } from '@/schemas/chat'

/**
 * 「새 대화」 확인 (Figma `2465:130`) — 확인하면 다음 질문이 새 대화로 가고 기준이 지금 보는 회차에서
 * 다시 시작한다. 이전 대화는 목록에 남는다(SD-2).
 */
export function ChatNewChatConfirm({
  current,
  onConfirm,
  onClose,
}: {
  current: ChatEpisodeRef
  onConfirm: () => void
  onClose: () => void
}) {
  const { t } = useTranslation()
  const toDisplay = useDisplayEpisode()
  const titleId = useId()
  return (
    <ChatOverlay labelledBy={titleId} onClose={onClose}>
      <h3 id={titleId} className="text-primary text-lg leading-6 font-medium">
        {t('chat.newChat.title')}
      </h3>
      <p className="text-secondary text-sm leading-5 font-medium">
        {t('chat.newChat.description', toDisplay(current))}
      </p>
      <div className="flex gap-2">
        <ChatButton className="h-11 flex-1" onClick={onClose}>
          {t('chat.newChat.cancel')}
        </ChatButton>
        <ChatButton
          variant="primary"
          className="h-11 flex-1"
          onClick={onConfirm}
        >
          {t('chat.newChat.confirm')}
        </ChatButton>
      </div>
    </ChatOverlay>
  )
}
