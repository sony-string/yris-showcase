import { useEffect, useId, useRef, useState } from 'react'
import type { KeyboardEvent, ReactNode, RefObject } from 'react'
import { flushSync } from 'react-dom'
import { useTranslation } from 'react-i18next'
import { CandidateButton } from '@/components/CandidateButton'
import { QuotaGauge } from '@/components/QuotaGauge'
import { RecallNotice } from '@/components/RecallNotice'
import type { RecallChat } from '@/hooks/use-recall-chat'
import type { RecallBubble, RecallResult } from '@/schemas/episode-recall'

interface RecallPanelProps {
  animeId: number
  chat: RecallChat
  /** 패널 안 [직접 고르기] — 폼(첫 탭)으로 돌아간다. */
  onBack: () => void
  onLogin: () => void
}

const RESULT_KEYS = {
  candidates: 'recall.result.candidates',
  need_more: 'recall.result.needMore',
  exhausted: 'recall.result.exhausted',
  off_topic: 'recall.result.offTopic',
} as const satisfies Record<RecallResult['status'], string>

/**
 * 회차 추론 패널 (SPEC-FDH-112-web §3.6 · ARCH-FDH-112 §3 Frontend) — 모달 오른쪽 칸의 탭 줄 아래 전체.
 *
 * 제목 줄(회차 찾기 · 입력 n / 5) → 말풍선 → 알림 → 게이지·[대화 초기화] → 입력창 순이다. 폼으로 돌아가는 탭과
 * 창 닫기 ✕는 모달이 든다(core-web #244 — 두 상태에서 같은 자리).
 * 동작은 전부 `useRecallChat`(모달이 보관)이 갖고, 여기는 그 파생값을 그린다. 후보 이동은 `chat`이
 * 모달의 `onSelect`로 넘긴다(§2.8 5). 높이는 모달이 고정하고 대화 목록만 스크롤한다.
 *
 * [대화 초기화]의 확인은 창을 겹치지 않고 알림 자리의 띠로 묻는다(SD-19) — Astryx 대화상자 두 개가
 * 겹치면 스크롤 잠금 복원이 꼬인다(FDH-128에서 실측).
 */
export function RecallPanel({
  animeId,
  chat,
  onBack,
  onLogin,
}: RecallPanelProps) {
  const { t } = useTranslation()
  const inputRef = useRef<HTMLTextAreaElement>(null)
  const listRef = useRef<HTMLDivElement>(null)
  const resetRef = useRef<HTMLButtonElement>(null)
  const cancelResetRef = useRef<HTMLButtonElement>(null)
  const [isConfirmingReset, setIsConfirmingReset] = useState(false)
  const bubbleCount = chat.bubbles.length
  const hasNotice = chat.notice !== null

  // 열리면 입력창에 포커스(§3.6).
  useEffect(() => {
    inputRef.current?.focus()
  }, [])

  // 새 말풍선이 오거나 알림·확인 띠로 목록이 줄면 바닥으로 — jsdom에 없는 scrollIntoView 대신
  // scrollTop을 쓴다.
  useEffect(() => {
    const list = listRef.current
    if (list) list.scrollTop = list.scrollHeight
  }, [bubbleCount, chat.isSearching, hasNotice, isConfirmingReset])

  // 초기화할 수 없게 되면(전송·후보 확인 등) 확인 띠도 닫는다 — 렌더 중 상태 조정.
  if (isConfirmingReset && !chat.canReset) setIsConfirmingReset(false)

  const canSend = chat.inputMode === 'open' && chat.draft.trim() !== ''

  function handleSend() {
    // 확인 띠가 떠 있는 동안의 전송은 띠를 닫는다(취소와 같다).
    setIsConfirmingReset(false)
    chat.send()
  }

  function handleKeyDown(event: KeyboardEvent<HTMLTextAreaElement>) {
    if (event.key !== 'Enter' || event.shiftKey) return
    // 한글 조합 중의 Enter는 전송하지 않는다(§2.4 2) — Safari는 조합 Enter를 keyCode 229로 준다.
    if (event.nativeEvent.isComposing || event.keyCode === 229) return
    event.preventDefault()
    if (canSend) handleSend()
  }

  // 띠를 열고 닫을 때 포커스를 띠의 [취소]·[대화 초기화]로 옮긴다 — 그 버튼이 그려진 뒤여야 한다.
  function handleResetOpen() {
    flushSync(() => setIsConfirmingReset(true))
    cancelResetRef.current?.focus()
  }

  function handleResetCancel() {
    flushSync(() => setIsConfirmingReset(false))
    resetRef.current?.focus()
  }

  // 초기화 뒤 입력창이 새로 생길 수 있다(입력 닫힘 → 열림) — 먼저 그린 다음 포커스를 준다.
  function handleResetConfirm() {
    flushSync(() => {
      setIsConfirmingReset(false)
      chat.reset()
    })
    inputRef.current?.focus()
  }

  return (
    <section
      aria-label={t('recall.title')}
      data-anime-id={animeId}
      className="flex min-h-0 min-w-0 flex-1 flex-col gap-2.5 px-8 pt-3 pb-4 sm:pt-4.5"
    >
      {/* 제목 줄 — 탭 줄 아래 PC 18·모바일 12, 내용 왼쪽 여백은 폼과 같은 32(Figma S8 `5918:520`·`5918:547`). */}
      <header className="flex items-center gap-3">
        <p className="text-brand-coral text-base leading-5 font-bold">
          {t('recall.title')}
        </p>
        <p className="text-secondary ml-auto text-sm leading-5">
          {t('recall.turn', { n: chat.turn })}
        </p>
      </header>

      <div
        ref={listRef}
        data-clarity-mask="true"
        aria-live="polite"
        className="flex min-h-0 flex-1 [scrollbar-gutter:stable] flex-col gap-3 overflow-y-auto"
      >
        {chat.showsIntro && (
          <BotBubble>
            <p>{t('recall.intro.lead')}</p>
            <p>{t('recall.intro.body')}</p>
          </BotBubble>
        )}
        {chat.bubbles.map((bubble) => (
          <Bubble
            key={`${bubble.role}-${bubble.seq}`}
            animeId={animeId}
            bubble={bubble}
            chat={chat}
          />
        ))}
        {chat.isSearching && (
          <BotBubble>
            <p className="flex items-center gap-3">
              <span>{t('recall.searching')}</span>
              <SearchingDots />
            </p>
          </BotBubble>
        )}
        {chat.showsLoginPrompt && (
          <BotBubble>
            <p>{t('recall.login.prompt')}</p>
            <div className="mt-2 flex gap-2">
              <PillButton label={t('recall.login.signIn')} onClick={onLogin} />
              <PillButton
                label={t('recall.login.pickEpisode')}
                onClick={onBack}
              />
            </div>
          </BotBubble>
        )}
      </div>

      {isConfirmingReset ? (
        <ResetConfirm
          cancelRef={cancelResetRef}
          onCancel={handleResetCancel}
          onConfirm={handleResetConfirm}
        />
      ) : (
        chat.notice && (
          <RecallNotice
            key={chat.notice.kind}
            kind={chat.notice.kind}
            resetsAt={chat.notice.resetsAt}
            onResend={
              chat.notice.resendText === undefined ? undefined : chat.resend
            }
            isResendDisabled={chat.isResendDisabled}
          />
        )
      )}
      {/* 게이지 줄 — 게이지가 없어도(비로그인·한도 조회 중·실패) 줄은 남아 [대화 초기화] 자리가 된다. */}
      <div className="flex items-center gap-3">
        {chat.gauge && (
          <div className="min-w-0 flex-1">
            <QuotaGauge
              remaining={chat.gauge.remaining}
              limit={chat.gauge.limit}
            />
          </div>
        )}
        <button
          ref={resetRef}
          type="button"
          disabled={!chat.canReset}
          onClick={handleResetOpen}
          className="text-secondary enabled:hover:text-primary disabled:text-disabled ml-auto shrink-0 text-base font-medium underline underline-offset-4"
        >
          {t('recall.reset')}
        </button>
      </div>

      {chat.inputMode === 'closed' || chat.inputMode === 'unsupported' ? (
        <div className="flex items-center justify-between gap-3">
          {chat.inputMode === 'closed' && (
            <p className="text-secondary text-base">
              {t('recall.inputClosed')}
            </p>
          )}
          <PillButton label={t('recall.pickEpisode')} onClick={onBack} />
        </div>
      ) : (
        // 한 줄이면 보내기 버튼과 같은 높이로 세로 가운데, 여러 줄이면 내용만큼 자라다 5줄 뒤 스크롤.
        <div className="border-border flex items-end gap-2 rounded-lg border py-1.5 pr-1.5 pl-4">
          <textarea
            ref={inputRef}
            rows={1}
            maxLength={500}
            value={chat.draft}
            disabled={chat.inputMode !== 'open'}
            aria-label={t('recall.input.placeholder')}
            placeholder={
              chat.inputMode === 'login'
                ? t('recall.input.loginRequired')
                : t('recall.input.placeholder')
            }
            onChange={(event) => chat.setDraft(event.target.value)}
            onKeyDown={handleKeyDown}
            className="text-primary field-sizing-content max-h-30 min-h-9 min-w-0 flex-1 resize-none bg-transparent py-2 text-base leading-5 outline-none disabled:opacity-60"
          />
          <button
            type="button"
            disabled={!canSend}
            onClick={handleSend}
            className="bg-accent text-on-accent shrink-0 rounded-full px-4 py-2 text-base leading-5 font-medium disabled:opacity-40"
          >
            {t('recall.send')}
          </button>
        </div>
      )}
    </section>
  )
}

function Bubble({
  animeId,
  bubble,
  chat,
}: {
  animeId: number
  bubble: RecallBubble
  chat: RecallChat
}) {
  const { t } = useTranslation()
  if (bubble.role === 'user') {
    return (
      <p className="bg-accent text-on-accent max-w-4/5 self-end rounded-2xl px-4 py-2 text-base break-words whitespace-pre-wrap">
        {bubble.text}
      </p>
    )
  }
  if ('unsupported' in bubble) {
    return (
      <BotBubble>
        <p>{t('recall.unsupported')}</p>
      </BotBubble>
    )
  }
  const { result } = bubble
  return (
    <BotBubble>
      <p>{t(RESULT_KEYS[result.status])}</p>
      {result.candidates.length > 0 && (
        <ul className="mt-2 flex flex-col gap-2">
          {result.candidates.map((point) => (
            <li key={`${point.seasonNumber}-${point.episodeNumber}`}>
              <CandidateButton
                animeId={animeId}
                episode={point}
                state={chat.candidateState(bubble.seq, point)}
                onClick={() => chat.selectCandidate(bubble.seq, point)}
              />
            </li>
          ))}
        </ul>
      )}
    </BotBubble>
  )
}

/** 「지금 찾고있어요」 뒤 점 3개 — 차례로 밝아졌다 흐려진다. 읽지 않고, 동작 줄이기면 멈춘다. */
function SearchingDots() {
  const dot =
    'animate-recall-dot size-1.25 rounded-full bg-current opacity-25 motion-reduce:animate-none motion-reduce:opacity-70'
  return (
    <span aria-hidden="true" className="flex items-center gap-1.25">
      <span className={dot} />
      <span className={`${dot} [animation-delay:200ms]`} />
      <span className={`${dot} [animation-delay:400ms]`} />
    </span>
  )
}

/** [대화 초기화] 확인 띠 — 알림 자리에 뜬다(SD-19). */
function ResetConfirm({
  cancelRef,
  onCancel,
  onConfirm,
}: {
  cancelRef: RefObject<HTMLButtonElement | null>
  onCancel: () => void
  onConfirm: () => void
}) {
  const { t } = useTranslation()
  const titleId = useId()
  return (
    <div
      role="group"
      aria-labelledby={titleId}
      className="bg-muted text-primary flex flex-col gap-2 rounded-lg px-3 py-2 text-base"
    >
      <div>
        <p id={titleId} className="font-medium">
          {t('recall.reset.title')}
        </p>
        <p className="text-secondary">{t('recall.reset.body')}</p>
      </div>
      <div className="flex justify-end gap-2">
        <button
          ref={cancelRef}
          type="button"
          onClick={onCancel}
          className="border-border bg-surface rounded-full border px-3 py-1 text-sm font-medium"
        >
          {t('recall.reset.cancel')}
        </button>
        <button
          type="button"
          onClick={onConfirm}
          className="bg-accent text-on-accent rounded-full px-3 py-1 text-sm font-medium"
        >
          {t('recall.reset.confirm')}
        </button>
      </div>
    </div>
  )
}

function BotBubble({ children }: { children: ReactNode }) {
  return (
    <div className="bg-muted text-primary max-w-11/12 self-start rounded-2xl px-4 py-3 text-base">
      {children}
    </div>
  )
}

function PillButton({
  label,
  onClick,
}: {
  label: string
  onClick: () => void
}) {
  return (
    <button
      type="button"
      onClick={onClick}
      className="border-border bg-surface text-primary shrink-0 rounded-full border px-4 py-2 text-base font-medium"
    >
      {label}
    </button>
  )
}
