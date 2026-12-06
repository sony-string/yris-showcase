import type { ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { ChatEvidenceChips } from '@/components/chatbot/ChatEvidenceChips'
import {
  DotsIcon,
  InfoIcon,
  SearchIcon,
  SpinnerIcon,
} from '@/components/chatbot/ChatIcons'
import { ChatNotice } from '@/components/chatbot/ChatNotice'
import type { TurnView } from '@/components/chatbot/chat-turn-view'
import { useDisplayEpisode } from '@/lib/chatbot/display-episode'
import type { ChatEpisodeRef } from '@/schemas/chatbot'

/**
 * 턴 하나 — 질문 말풍선과 그 아래 답변(Figma `FDH12/UserMessage` 2461:54655 · answer 2465:56023 ·
 * 진행 4058:905 · 4058:981 · 끊김 4058:1057 · 못 보냄 4058:1139).
 *
 * 답변 위 안내 줄은 그 턴의 기준 회차를 싣는다 — 기준이 오른 대화를 다시 열어도 턴마다 그때의
 * 기준이 보인다. 끊긴 답변과 못 보냄에는 안내 줄이 없고 안내 상자가 선다.
 */
export function ChatTurnItem({
  animeId,
  turn,
  current,
  isLocked,
  onAskAgain,
  onResend,
}: {
  /** 근거 칩이 여는 웹 가이드의 작품이다. */
  animeId: number
  turn: TurnView
  /** 지금 보는 회차 — 근거 칩을 가린다. */
  current: ChatEpisodeRef
  /** 다른 턴이 진행 중이다 — 「다시 질문」 · 「다시 보내기」를 잠근다. */
  isLocked: boolean
  onAskAgain: (question: string) => void
  onResend: () => void
}) {
  const { t } = useTranslation()
  const { state, text } = turn
  const isProgress =
    state === 'queued' || state === 'waiting' || state === 'streaming'

  return (
    <>
      <div className="flex w-full justify-end">
        <p className="bg-body text-primary max-w-4/5 rounded-lg px-3.5 py-2.5 text-base leading-5 font-medium break-words whitespace-pre-wrap">
          {turn.question}
        </p>
      </div>

      {state === 'unsent' ? (
        <ChatNotice
          message={t('chatbot.unsent.message')}
          action={{
            label: t('chatbot.unsent.resend'),
            onClick: onResend,
            isDisabled: isLocked,
          }}
        />
      ) : state === 'aborted' && text === '' ? (
        <ChatNotice
          message={t('chatbot.aborted.empty')}
          action={{
            label: t('chatbot.aborted.askAgain'),
            onClick: () => onAskAgain(turn.question),
            isDisabled: isLocked,
          }}
        />
      ) : (
        <div className="flex w-full flex-col items-start gap-3">
          {state === 'aborted' ? null : (
            <AnswerMeta animeId={animeId} turn={turn} />
          )}
          {text === '' ? null : (
            <p
              aria-live={isProgress ? 'polite' : undefined}
              className="text-primary w-full text-base leading-5 font-medium break-words whitespace-pre-wrap"
            >
              {turn.tailStart === null ? (
                text
              ) : (
                <>
                  {text.slice(0, turn.tailStart)}
                  <span className="text-secondary">
                    {text.slice(turn.tailStart)}
                  </span>
                </>
              )}
            </p>
          )}
          {isProgress ? (
            <DotsIcon className="text-primary h-3.5 w-7.5" />
          ) : null}
          {state === 'done' ? (
            <ChatEvidenceChips
              animeId={animeId}
              items={turn.evidence}
              current={current}
            />
          ) : null}
          {state === 'aborted' ? (
            <ChatNotice
              message={t('chatbot.aborted.partial')}
              action={{
                label: t('chatbot.aborted.askAgain'),
                onClick: () => onAskAgain(turn.question),
                isDisabled: isLocked,
              }}
            />
          ) : null}
        </div>
      )}
    </>
  )
}

/** 답변 위 안내 줄 — 진행 중이면 진행 문구(순서 대기 · 첫 문장 전 · 후가 다르다), 끝났으면 참조한 조각 수. */
function AnswerMeta({ animeId, turn }: { animeId: number; turn: TurnView }) {
  const { t } = useTranslation()
  const toDisplay = useDisplayEpisode(animeId)
  let icon: ReactNode = <SearchIcon className="size-3 shrink-0" />
  let label: string
  if (turn.state === 'refused') {
    icon = <InfoIcon className="size-3 shrink-0" />
    label = t('chatbot.answer.refused')
  } else if (turn.basis === null) {
    return null
  } else if (turn.state === 'queued') {
    icon = <SpinnerIcon className="size-3 shrink-0 motion-safe:animate-spin" />
    label = t('chatbot.answer.queued')
  } else if (turn.state === 'waiting' || turn.state === 'streaming') {
    icon = <SpinnerIcon className="size-3 shrink-0 motion-safe:animate-spin" />
    label = t(
      turn.state === 'waiting'
        ? 'chatbot.answer.waiting'
        : 'chatbot.answer.streaming',
      toDisplay(turn.basis),
    )
  } else {
    // 층 1 근거가 하나도 없는 답은 가이드 블록에 기대지 않은 답이다(Figma `2465:232`).
    const hasGuideBlock = turn.evidence.some((item) => item.layer === 1)
    label = t(
      hasGuideBlock || turn.evidence.length === 0
        ? 'chatbot.answer.meta'
        : 'chatbot.answer.metaNoGuideBlock',
      { ...toDisplay(turn.basis), count: turn.evidence.length },
    )
  }
  return (
    <p className="text-secondary flex items-center gap-1.5 text-sm leading-5 font-medium">
      {icon}
      {label}
    </p>
  )
}
