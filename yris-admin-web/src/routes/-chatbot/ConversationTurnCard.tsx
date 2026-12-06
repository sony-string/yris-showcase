import type { Ref } from 'react'
import type { ChatbotConversationDetail } from '@/schemas/chatbot'
import { NO_ANSWER, episodeCutText, formatKstShort } from './format'
import { isToggleClick } from './row-toggle'
import { TurnDetail } from './TurnDetail'
import { CARD, ExpandButton, MONO, ResultChip } from './ui'

type ConversationTurn = ChatbotConversationDetail['turns'][number]

/**
 * 대화 화면의 턴 카드(`FDH356/Conversation Turn Card` 5170:367) — 질문·답 말풍선과, 펼치면
 * 자세히 보기. 펼침 규칙은 턴 행과 같다(안의 단추·링크·글자 고르기는 무시). 강조는 목록의
 * 「대화 보기」로 들어온 턴이다.
 */
export function ConversationTurnCard({
  turn,
  isHighlighted,
  isOpen,
  onToggle,
  ref,
}: {
  turn: ConversationTurn
  isHighlighted: boolean
  isOpen: boolean
  onToggle: () => void
  ref?: Ref<HTMLElement>
}) {
  return (
    <article
      ref={ref}
      aria-label={`#${turn.turnId}`}
      aria-current={isHighlighted ? 'true' : undefined}
      className={`${CARD} ${isHighlighted ? 'border-brand-coral border-[1.5px]' : ''}`}
    >
      {/* 카드 전체 누르기는 마우스 편의다 — 키보드 경로는 ▾ 단추가 맡는다. */}
      <div
        role="presentation"
        onClick={(event) => {
          if (isToggleClick(event)) onToggle()
        }}
        className="flex cursor-pointer flex-col gap-3 p-3.5"
      >
        <header className="flex items-center gap-2.5">
          <span className={`${MONO} text-secondary`}>
            #{turn.turnId} · {formatKstShort(turn.createdAt)}
          </span>
          <ResultChip result={turn.result} />
          <span className="text-secondary text-[12px]">
            {episodeCutText(turn.episodeCut)}
          </span>
          <span className="ml-auto">
            <ExpandButton
              isOpen={isOpen}
              label={`#${turn.turnId} 자세히 보기`}
              onToggle={onToggle}
            />
          </span>
        </header>
        <p className="bg-brand-coral-tint text-primary max-w-[75%] self-end rounded-[10px] px-3 py-2 text-[14px] font-medium">
          {turn.question}
        </p>
        <p
          className={`bg-muted max-w-[90%] self-start rounded-[10px] px-3 py-2 text-[14px] ${
            turn.answer === null ? 'text-secondary' : 'text-primary'
          }`}
        >
          {turn.answer ?? NO_ANSWER}
        </p>
        {isOpen && (
          <div className="border-border bg-muted/30 rounded-[8px] border p-3.5">
            <TurnDetail turnId={turn.turnId} showQa={false} />
          </div>
        )}
      </div>
    </article>
  )
}
