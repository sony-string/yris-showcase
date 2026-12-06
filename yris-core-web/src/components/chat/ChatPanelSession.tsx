import { useEffect, useRef, useState } from 'react'
import { useQueryClient } from '@tanstack/react-query'
import { useRouter } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { ChatBasisBar } from '@/components/chat/ChatBasisBar'
import { ChatBasisDialog } from '@/components/chat/ChatBasisDialog'
import { ChatButton } from '@/components/chat/ChatButton'
import { ChatConversationList } from '@/components/chat/ChatConversationList'
import {
  ChatFooter,
  type ChatVisitorFooter,
} from '@/components/chat/ChatFooter'
import { ChatHeader } from '@/components/chat/ChatHeader'
import { AlertIcon, SpinnerIcon } from '@/components/chat/ChatIcons'
import { ChatNewChatConfirm } from '@/components/chat/ChatNewChatConfirm'
import { ChatPanelFrame } from '@/components/chat/ChatPanelFrame'
import { ChatTurnList } from '@/components/chat/ChatTurnList'
import {
  CHAT_QUESTION_MAX,
  compareEpisodes,
  countQuestionChars,
  resolveBasis,
} from '@/components/chat/chat-rules'
import { mergeTurnViews } from '@/components/chat/chat-turn-view'
import { useChatConversation } from '@/components/chat/use-chat-conversation'
import { useChatTurn } from '@/components/chat/use-chat-turn'
import { track } from '@/lib/analytics'
import { saveLoginReturn } from '@/lib/login-return'
import { useAuthModalStore } from '@/stores/auth-modal-store'
import { useAuthStore } from '@/stores/auth-store'
import { useChatPanelStore } from '@/stores/chat-panel-store'
import type { ChatEpisodeRef, ChatUsage } from '@/schemas/chat'

/** 사용량을 아직 못 받았을 때 — 쿼터가 없는 것과 같다(게이지 100%). */
const FULL_USAGE: ChatUsage = { remainingRatio: 1, resetAt: null }

/**
 * 패널의 한 작품분 — 전송 상태와 조회를 쥐고 화면을 조립한다.
 *
 * 요청자는 로그인 여부가 확정된 뒤 AT 유무로 갈린다 — 회원은 게이지와 예산, 방문자는 `canAsk`
 * 하나다(SPEC-FDH-12-visitor). 패널 구성은 같다. 요청자가 바뀌면 `['chat']`을 다시 읽는다 — 기억한
 * 대화 id는 남긴다(챗봇이 회원 요청마다 비로그인 대화를 계정으로 옮긴다 — LD-27).
 *
 * **닫혀 있어도 마운트돼 있다.** 패널을 닫아도 진행 중인 스트림을 끊지 않기 위해서다(ARCH §5.2).
 * 대신 닫혀 있는 동안에는 아무것도 그리지 않고 조회도 하지 않는다 — 패널을 열기 전에는 챗봇 API를
 * 한 번도 부르지 않는다(NFR-1).
 */
export function ChatPanelSession({
  animeId,
  current,
}: {
  animeId: number
  current: ChatEpisodeRef
}) {
  const { t } = useTranslation()
  const isOpen = useChatPanelStore((state) => state.openAnimeId === animeId)
  const draft = useChatPanelStore((state) => state.draft)
  const isSendQueued = useChatPanelStore((state) => state.isSendQueued)
  const picked = useChatPanelStore((state) => state.pickedBasis[animeId])
  const {
    close,
    setDraft,
    settleQueuedSend,
    rememberConversation,
    pickBasis,
    clearPickedBasis,
  } = useChatPanelStore.getState()
  const isSessionResolved = useAuthStore((state) => state.isSessionResolved)
  const isSignedIn = useAuthStore(
    (state) => state.isSessionResolved && state.accessToken !== null,
  )
  const isVisitor = isSessionResolved && !isSignedIn
  const openLogin = useAuthModalStore((state) => state.open)
  const queryClient = useQueryClient()
  const router = useRouter()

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

  // 요청자가 바뀌었다(로그인 · 갱신 실패로 비로그인) — 같은 키를 다른 요청자로 다시 읽는다.
  const signedInRef = useRef(isSignedIn)
  useEffect(() => {
    if (signedInRef.current === isSignedIn) return
    signedInRef.current = isSignedIn
    setEventUsage(null)
    setEventCanAsk(null)
    setRejectedUnidentified(false)
    void queryClient.invalidateQueries({ queryKey: ['chat'] })
  }, [isSignedIn, queryClient])

  const chat = useChatTurn(animeId, {
    onStart: (conversationId) => rememberConversation(animeId, conversationId),
    onUsage: (next) => {
      if ('canAsk' in next)
        setEventCanAsk({ value: next.canAsk, at: Date.now() })
      else setEventUsage({ usage: next, at: Date.now() })
    },
    onRejected: (reason, question) => {
      // 말풍선을 걷었으니 질문을 입력 중인 질문으로 되돌린다 — 다시 치게 하지 않는다. 입력창이 안내로
      // 바뀌어도 메모리에 남는다(Google 로그인 왕복은 페이지를 새로 열어 거기까지는 이어지지 않는다).
      setDraft(question)
      if (reason === 'busy' || reason === 'generic') setNotice(reason)
      if (reason === 'visitorUnidentified') setRejectedUnidentified(true)
    },
  })
  const { turn: liveTurn, isBusy, attach } = chat
  const conversation = useChatConversation(
    animeId,
    isOpen && isSessionResolved,
    isVisitor,
    isBusy,
  )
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
    isSessionResolved &&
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

  // 입력바에서 보낸 질문 — 로그인 여부가 확정되고 이어 갈 대화를 다 읽은 뒤에(방문자면 `canAsk`까지)
  // 한 번 보낸다. 보낼 수 없는 상태로 확정되면(비로그인 한도 소진 · 번호 없음 · 불러오기 실패 · 소진 ·
  // 길이 초과) 질문은 입력 중인 질문으로 남긴다.
  useEffect(() => {
    if (!isOpen || !isSendQueued || !isSessionResolved) return
    const isSettled =
      isLoadFailed ||
      isUnidentified ||
      (isReady && (!isVisitor || canAsk !== null))
    if (!isSettled) return
    settleQueuedSend()
    const length = countQuestionChars(draft)
    if (canSend && length > 0 && length <= CHAT_QUESTION_MAX) {
      setDraft('')
      chat.send(draft.trim(), basis, conversationId)
    }
  })

  // 로딩한 마지막 턴이 아직 진행 중이면(새로고침 뒤 · 다른 창에서 보낸 질문) 그 턴에 붙는다.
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

  // 비회원이 질문 하나를 다 써서 입력창 자리가 로그인 안내로 바뀐 순간 — 회원의 소진은 429에서 센다.
  // 소진된 채로 패널을 다시 열어도 안내를 다시 본 것이라 센다.
  const isVisitorLimitShown = isOpen && visitorFooter === 'limit'
  useEffect(() => {
    if (isVisitorLimitShown)
      track('chat_quota_exhausted', { chat_type: 'guide' })
  }, [isVisitorLimitShown])

  if (!isOpen) return null

  function closePanel() {
    // 거절 안내는 그때의 전송에 딸린 것이다 — 닫았다 다시 열면 남기지 않는다.
    setNotice(null)
    close()
  }

  // 로그인하면 이 회차로 돌아온다. 가이드 맥락으로 열어, 로그인 없이 닫으면 복귀 기록을 지우고 회차를
  // 떠나면 창을 닫는다 — 가이드 스크롤 로그인 창과 같다(SPEC-FDH-28-auth-fe).
  function handleLogin() {
    saveLoginReturn(router.state.location.href)
    openLogin({ context: 'guide', entry: 'guide_chat' })
  }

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

  const isList = view === 'list' && isSessionResolved
  return (
    <ChatPanelFrame>
      <div inert={dialog !== null} className="flex min-h-0 flex-1 flex-col">
        <ChatHeader
          view={isList ? 'list' : 'turns'}
          basis={basis}
          actions={
            isSessionResolved
              ? {
                  isLocked: isBusy,
                  isNewChatDisabled: turns.length === 0,
                  onOpenList: () => setView('list'),
                  onNewChat: () => setDialog('newChat'),
                }
              : undefined
          }
          onBack={() => setView('turns')}
          onClose={closePanel}
        />
        {isList ? (
          <ChatConversationList
            animeId={animeId}
            current={current}
            activeConversationId={conversationId}
            onSelect={openConversation}
          />
        ) : (
          <>
            <ChatBasisBar
              basis={basis}
              isLocked={isBusy}
              onChange={() => setDialog('basis')}
            />
            {isLoadFailed ? (
              <div className="flex min-h-0 flex-1 flex-col items-center justify-center gap-2 p-5 text-center">
                <AlertIcon className="text-secondary size-7" />
                <p className="text-primary text-lg leading-6 font-medium">
                  {t('chat.loadError.title')}
                </p>
                <p className="text-secondary text-sm leading-5 font-medium">
                  {t('chat.loadError.description')}
                </p>
                {isUnidentified ? null : (
                  <ChatButton
                    className="mt-3 h-11"
                    onClick={conversation.retry}
                  >
                    {t('common.retry')}
                  </ChatButton>
                )}
              </div>
            ) : isSessionResolved && !isReady && liveTurn === null ? (
              <p
                role="status"
                aria-label={t('common.loading')}
                className="text-secondary flex min-h-0 flex-1 items-center justify-center"
              >
                <SpinnerIcon className="size-5 motion-safe:animate-spin" />
              </p>
            ) : (
              <ChatTurnList
                basis={basis}
                current={current}
                turns={turns}
                notice={notice === null ? null : t(`chat.error.${notice}`)}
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
                  : !isSessionResolved || isLoadFailed || isVisitor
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
                    ? 'chat.input.placeholder.busy'
                    : turns.length === 0
                      ? 'chat.input.placeholder.empty'
                      : 'chat.input.placeholder.followUp',
                ),
                isSendLocked: !canSend,
              }}
              onLogin={handleLogin}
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
          current={current}
          onConfirm={startNewChat}
          onClose={() => setDialog(null)}
        />
      ) : null}
    </ChatPanelFrame>
  )
}
