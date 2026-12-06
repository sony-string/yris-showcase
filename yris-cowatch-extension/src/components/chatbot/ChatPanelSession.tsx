import { useEffect, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { ChatBasisBar } from '@/components/chatbot/ChatBasisBar'
import { ChatBasisDialog } from '@/components/chatbot/ChatBasisDialog'
import { ChatButton } from '@/components/chatbot/ChatButton'
import { ChatConversationList } from '@/components/chatbot/ChatConversationList'
import {
  ChatFooter,
  type ChatVisitorFooter,
} from '@/components/chatbot/ChatFooter'
import { ChatHeader } from '@/components/chatbot/ChatHeader'
import { AlertIcon, SpinnerIcon } from '@/components/chatbot/ChatIcons'
import { ChatNewChatConfirm } from '@/components/chatbot/ChatNewChatConfirm'
import { ChatTurnList } from '@/components/chatbot/ChatTurnList'
import { compareEpisodes, resolveBasis } from '@/components/chatbot/chat-rules'
import { mergeTurnViews } from '@/components/chatbot/chat-turn-view'
import { useChatConversation } from '@/components/chatbot/use-chat-conversation'
import { useChatTurn } from '@/components/chatbot/use-chat-turn'
import { useAccount } from '@/hooks/use-account'
import { useChatbotStore } from '@/stores/chatbot-store'
import type { ChatEpisodeRef, ChatUsage } from '@/schemas/chatbot'

/** 사용량을 아직 못 받았을 때 — 쿼터가 없는 것과 같다(게이지 100%). */
const FULL_USAGE: ChatUsage = { remainingRatio: 1, resetAt: null }

/**
 * 챗봇 화면의 한 작품분 — 전송 상태와 조회를 쥐고 화면을 조립한다.
 *
 * 틀(자리 · 오류 경계 · 조회 캐시)은 `ChatbotTab`이 준다. 「챗봇」 탭을 처음 열 때 마운트되고, 「채팅」
 * 탭으로 가도 숨기만 해서 진행 중인 스트림이 끊기지 않는다(ARCH-ext-chatbot LD-3).
 *
 * 요청자는 계정 상태로 갈린다 — 회원은 게이지와 예산, 비회원은 웹의 비로그인 방문자처럼 `canAsk` 하나다
 * (챗봇 서버의 방문자 한도). 패널 구성은 같다. 회원 ↔ 비회원으로 바뀌면 방 화면을 다시 띄우므로(계정
 * 바뀜) 이 화면도 새로 마운트된다.
 */
export function ChatPanelSession({
  animeId,
  current,
  animeTitle,
  onLogin,
}: {
  animeId: number
  current: ChatEpisodeRef
  /** 대화 목록 화면의 캡션에 쓰는 작품 이름. */
  animeTitle: string
  /** 비회원 안내 카드의 「로그인」. */
  onLogin: () => void
}) {
  const { t } = useTranslation()
  const isVisitor = useAccount().state === 'guest'
  const draft = useChatbotStore((state) => state.draft)
  const picked = useChatbotStore((state) => state.pickedBasis[animeId])
  const { setDraft, rememberConversation, pickBasis, clearPickedBasis } =
    useChatbotStore.getState()

  const [view, setView] = useState<'turns' | 'list'>('turns')
  const [dialog, setDialog] = useState<'basis' | 'newChat' | null>(null)
  const [notice, setNotice] = useState<'busy' | 'generic' | null>(null)
  /** 스트림(`usage` 이벤트 · 429)으로 받은 사용량 — 로딩 응답보다 새로우면 이쪽을 그린다. */
  const [eventUsage, setEventUsage] = useState<{
    usage: ChatUsage
    at: number
  } | null>(null)
  /** 방문자 턴의 `usage` 이벤트 · 429로 받은 입력 가능 여부 — 조회 응답보다 새로우면 이쪽이다. */
  const [eventCanAsk, setEventCanAsk] = useState<{
    value: boolean
    at: number
  } | null>(null)
  const [isRejectedUnidentified, setRejectedUnidentified] = useState(false)

  const chat = useChatTurn(animeId, {
    onStart: (conversationId) => rememberConversation(animeId, conversationId),
    onUsage: (next) => {
      if ('canAsk' in next)
        setEventCanAsk({ value: next.canAsk, at: Date.now() })
      else setEventUsage({ usage: next, at: Date.now() })
    },
    onRejected: (reason, question) => {
      // 말풍선을 걷었으니 질문을 입력창에 되돌린다 — 다시 치게 하지 않는다. 입력창이 안내로 바뀌어도
      // 메모리에 남는다.
      setDraft(question)
      if (reason === 'busy' || reason === 'generic') setNotice(reason)
      if (reason === 'visitorUnidentified') setRejectedUnidentified(true)
    },
  })
  const { turn: liveTurn, isBusy, attach } = chat
  const conversation = useChatConversation(animeId, true, isVisitor, isBusy)
  const { conversationId, isReady, isError } = conversation

  // 실효 기준 — 진행 중인 턴이 받은 `answerBasis`도 그 대화의 답변 기준이다(못 보낸 질문은 아니다).
  const liveBasis =
    liveTurn !== null && liveTurn.phase !== 'unsent'
      ? liveTurn.answerBasis
      : null
  const answerBasis =
    liveBasis !== null &&
    (conversation.answerBasis === null ||
      compareEpisodes(liveBasis, conversation.answerBasis) > 0)
      ? liveBasis
      : conversation.answerBasis
  const basis = resolveBasis(current, picked, answerBasis)

  const usesEventUsage =
    eventUsage !== null &&
    (conversation.usage === null ||
      eventUsage.at >= conversation.usageUpdatedAt)
  const usage = usesEventUsage
    ? eventUsage.usage
    : (conversation.usage ?? FULL_USAGE)
  const usageAsOf = usesEventUsage ? eventUsage.at : conversation.usageUpdatedAt

  const loadedCanAsk = conversation.canAsk
  const canAsk =
    eventCanAsk !== null &&
    (loadedCanAsk === null || eventCanAsk.at >= loadedCanAsk.at)
      ? eventCanAsk.value
      : (loadedCanAsk?.value ?? null)
  const isUnidentified =
    isVisitor && (conversation.isUnidentified || isRejectedUnidentified)

  const turns = mergeTurnViews(conversation.turns, liveTurn)
  const isLoadFailed = isError && liveTurn === null
  const canSend =
    isReady &&
    !isBusy &&
    !isLoadFailed &&
    !isUnidentified &&
    (isVisitor ? canAsk === true : usage.remainingRatio > 0)
  const visitorFooter: ChatVisitorFooter | null = !isVisitor
    ? null
    : isUnidentified
      ? 'unidentified'
      : isLoadFailed || canAsk === null
        ? null
        : canAsk
          ? 'canAsk'
          : 'limit'

  function sendQuestion(question: string) {
    setDraft('')
    setNotice(null)
    chat.send(question, basis, conversationId)
  }

  // 로딩한 마지막 턴이 아직 진행 중이면(패널을 다시 연 뒤 · 다른 창에서 보낸 질문) 그 턴에 붙는다.
  // 같은 턴에 두 번 붙지 않는 것은 `attach`가 지킨다.
  const lastLoaded = conversation.turns[conversation.turns.length - 1]
  const { season, episode } = current
  useEffect(() => {
    if (conversationId === null || isBusy) return
    if (lastLoaded?.status !== 'streaming') return
    attach(conversationId, {
      turnId: lastLoaded.turnId,
      question: lastLoaded.question,
      answerBasis: lastLoaded.answerBasis ?? { season, episode },
    })
  }, [conversationId, isBusy, lastLoaded, attach, season, episode])

  function startNewChat() {
    rememberConversation(animeId, null)
    clearPickedBasis(animeId)
    chat.reset()
    setNotice(null)
    setDialog(null)
    setView('turns')
  }

  function openConversation(nextConversationId: string) {
    if (nextConversationId !== conversationId) {
      rememberConversation(animeId, nextConversationId)
      clearPickedBasis(animeId)
      chat.reset()
      setNotice(null)
    }
    setView('turns')
  }

  const isList = view === 'list'
  return (
    <>
      <div inert={dialog !== null} className="flex min-h-0 flex-1 flex-col">
        <ChatHeader
          animeId={animeId}
          view={isList ? 'list' : 'turns'}
          basis={basis}
          actions={{
            isLocked: isBusy,
            isNewChatDisabled: turns.length === 0,
            onOpenList: () => setView('list'),
            onNewChat: () => setDialog('newChat'),
          }}
          onBack={() => setView('turns')}
        />
        {isList ? (
          <ChatConversationList
            animeId={animeId}
            animeTitle={animeTitle}
            activeConversationId={conversationId}
            onSelect={openConversation}
          />
        ) : (
          <>
            <ChatBasisBar
              animeId={animeId}
              basis={basis}
              isLocked={isBusy}
              onChange={() => setDialog('basis')}
            />
            {isLoadFailed ? (
              <div className="flex min-h-0 flex-1 flex-col items-center justify-center gap-2 p-5 text-center">
                <AlertIcon className="text-secondary size-7" />
                <p className="text-primary text-lg leading-6 font-medium">
                  {t('chatbot.loadError.title')}
                </p>
                <p className="text-secondary text-sm leading-5 font-medium">
                  {t('chatbot.loadError.description')}
                </p>
                {isUnidentified ? null : (
                  <ChatButton
                    className="mt-3 h-11"
                    onClick={conversation.retry}
                  >
                    {t('chatbot.common.retry')}
                  </ChatButton>
                )}
              </div>
            ) : !isReady && liveTurn === null ? (
              <p
                role="status"
                aria-label={t('chatbot.common.loading')}
                className="text-secondary flex min-h-0 flex-1 items-center justify-center"
              >
                <SpinnerIcon className="size-5 motion-safe:animate-spin" />
              </p>
            ) : (
              <ChatTurnList
                animeId={animeId}
                basis={basis}
                current={current}
                turns={turns}
                notice={notice === null ? null : t(`chatbot.error.${notice}`)}
                isBusy={isBusy}
                older={conversation.older}
                onAskAgain={sendQuestion}
                onResend={() => chat.resend(basis)}
              />
            )}
            <ChatFooter
              mode={
                visitorFooter !== null
                  ? { visitor: visitorFooter }
                  : isLoadFailed || isVisitor
                    ? 'unavailable'
                    : 'ready'
              }
              usage={usage}
              usageAsOf={usageAsOf}
              composer={{
                value: draft,
                onChange: setDraft,
                onSubmit: () => sendQuestion(draft.trim()),
                placeholder: t(
                  isBusy
                    ? 'chatbot.input.placeholder.busy'
                    : turns.length === 0
                      ? 'chatbot.input.placeholder.empty'
                      : 'chatbot.input.placeholder.followUp',
                ),
                isSendLocked: !canSend,
              }}
              onLogin={onLogin}
            />
          </>
        )}
      </div>

      <ChatBasisDialog
        animeId={animeId}
        floor={basis}
        floorFromAnswer={
          answerBasis !== null && compareEpisodes(answerBasis, basis) === 0
        }
        isOpen={dialog === 'basis'}
        onConfirm={(next) => {
          pickBasis(animeId, next)
          setDialog(null)
        }}
        onClose={() => setDialog(null)}
      />
      {dialog === 'newChat' ? (
        <ChatNewChatConfirm
          animeId={animeId}
          current={current}
          onConfirm={startNewChat}
          onClose={() => setDialog(null)}
        />
      ) : null}
    </>
  )
}
