import { useTranslation } from 'react-i18next'
import { ChatButton } from '@/components/chatbot/ChatButton'
import { useDisplayEpisode } from '@/lib/chatbot/display-episode'
import type { ChatEpisodeRef } from '@/schemas/chatbot'

/**
 * 기준 줄 — 「해당 화 내용까지 답변 N」과 「회차 변경」(Figma `FDH12/BasisBar` 2461:40 · SD-11).
 * 숫자는 실효 기준의 회차다(시즌은 헤더 배지가 보인다).
 *
 * 문구의 말줄임(`min-w-0` · `truncate`)은 익스텐션에서 더했다 — 패널이 좁으면(320px · 영어) 「회차 변경」
 * 버튼이 밀려 잘린다.
 */
export function ChatBasisBar({
  animeId,
  basis,
  isLocked,
  onChange,
}: {
  /** 숫자를 표시 번호로 적을 회차 목록의 작품(FDH-371). */
  animeId: number
  basis: ChatEpisodeRef
  isLocked: boolean
  onChange: () => void
}) {
  const { t } = useTranslation()
  const toDisplay = useDisplayEpisode(animeId)
  return (
    <div className="border-border bg-surface flex shrink-0 items-center justify-between gap-3 border-b px-5 py-2.5">
      <p className="text-primary flex min-w-0 items-center gap-1 whitespace-nowrap">
        <span className="truncate text-sm leading-5 font-medium">
          {t('chatbot.basis.label')}
        </span>
        <span className="text-base leading-5 font-bold">
          {toDisplay(basis).episode}
        </span>
      </p>
      <ChatButton className="h-8" onClick={onChange} disabled={isLocked}>
        {t('chatbot.basis.change')}
      </ChatButton>
    </div>
  )
}
