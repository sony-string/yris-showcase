import { useTranslation } from 'react-i18next'
import {
  ArrowUpIcon,
  ChatCloseIcon,
  SparkleIcon,
} from '@/components/chat/ChatIcons'
import { countQuestionChars } from '@/components/chat/chat-rules'
import type { NudgePrompt } from '@/components/chat/nudge-question'
import { track } from '@/lib/analytics'
import { useChatPanelStore } from '@/stores/chat-panel-store'

/**
 * 챗봇 첫 강조 말풍선 (Figma `FDH306/NudgeBubble` 4684:97) — 안내 한 줄 · 질문 칩 하나 · 닫기. 가이드 하단
 * 입력바 위 가운데에 붙는다(`ChatInputBar`의 `children`).
 *
 * 초점을 가져가지 않는다 — 읽던 자리를 그대로 두고 안내 한 줄만 알린다(`role="status"`). 질문 칩을 누르면
 * 패널을 열고 그 질문을 바로 보낸다 — 입력바에서 보낸 질문과 같은 길이다(비로그인이면 질문 하나를 여기에 쓴다).
 * 칩은 두 줄까지 보이고 넘치면 말줄임하지만, 보내는 것은 전문이다.
 */
export function ChatNudge({
  animeId,
  prompt,
  onDismiss,
}: {
  animeId: number
  prompt: NudgePrompt
  onDismiss: () => void
}) {
  const { t } = useTranslation()
  const openWithQuestion = useChatPanelStore((state) => state.openWithQuestion)

  function handleAsk() {
    openWithQuestion(animeId, prompt.question)
    track('chat_open', {
      chat_type: 'guide',
      anime_id: animeId,
      open_method: 'nudge_question',
      question_length: countQuestionChars(prompt.question),
    })
  }

  return (
    <div className="border-border bg-surface shadow-chat-nudge relative flex flex-col gap-2.5 rounded-lg border pt-3 pr-3 pb-4 pl-4">
      <div className="flex items-center gap-2">
        <SparkleIcon className="text-primary size-5 shrink-0" />
        <p
          role="status"
          className="text-primary min-w-0 flex-1 text-base leading-5 font-bold"
        >
          {prompt.line}
        </p>
        <button
          type="button"
          onClick={onDismiss}
          aria-label={t('chat.nudge.close')}
          className="text-secondary hover:bg-overlay-hover flex size-9 shrink-0 items-center justify-center rounded-full"
        >
          <ChatCloseIcon className="size-5" />
        </button>
      </div>
      <button
        type="button"
        onClick={handleAsk}
        className="border-border bg-surface hover:bg-overlay-hover flex w-full items-center gap-2 rounded-full border py-1.5 pr-1.5 pl-4 text-left"
      >
        <span className="text-primary line-clamp-2 min-w-0 flex-1 text-base leading-5 font-medium">
          {prompt.question}
        </span>
        <span
          aria-hidden
          className="bg-accent text-on-accent flex size-8 shrink-0 items-center justify-center rounded-full"
        >
          <ArrowUpIcon className="size-4" />
        </span>
      </button>
      {/* 꼬리 — 입력바를 가리킨다. 돌린 정사각형의 아래 두 변에만 선을 둬 말풍선 테두리와 잇는다. */}
      <span
        aria-hidden
        className="border-border bg-surface absolute -bottom-2 left-1/2 size-3.5 -translate-x-1/2 -rotate-45 border-b border-l"
      />
    </div>
  )
}
