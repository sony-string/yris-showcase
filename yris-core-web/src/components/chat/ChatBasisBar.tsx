import { useTranslation } from 'react-i18next'
import { ChatButton } from '@/components/chat/ChatButton'
import { useDisplayEpisode } from '@/hooks/use-display-episode'
import type { ChatEpisodeRef } from '@/schemas/chat'

/**
 * 기준 줄 — 「해당 화 내용까지 답변 N」과 「회차 변경」(Figma `FDH12/BasisBar` 2461:40 · SD-11).
 * 숫자는 실효 기준 회차의 표시 번호다(시즌은 헤더 배지가 보인다).
 */
export function ChatBasisBar({
  basis,
  isLocked,
  onChange,
}: {
  basis: ChatEpisodeRef
  isLocked: boolean
  onChange: () => void
}) {
  const { t } = useTranslation()
  const toDisplay = useDisplayEpisode()
  return (
    <div className="border-border bg-surface flex shrink-0 items-center justify-between gap-3 border-b px-5 py-2.5">
      <p className="text-primary flex items-center gap-1 whitespace-nowrap">
        <span className="text-sm leading-5 font-medium">
          {t('chat.basis.label')}
        </span>
        <span className="text-base leading-5 font-bold">
          {toDisplay(basis).episode}
        </span>
      </p>
      <ChatButton className="h-8" onClick={onChange} disabled={isLocked}>
        {t('chat.basis.change')}
      </ChatButton>
    </div>
  )
}
