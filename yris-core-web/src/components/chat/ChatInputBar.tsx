import { useEffect, useRef, useState } from 'react'
import type { FormEvent, ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import {
  ArrowUpIcon,
  PanelIcon,
  SparkleIcon,
} from '@/components/chat/ChatIcons'
import {
  countQuestionChars,
  isComposingEnter,
} from '@/components/chat/chat-rules'
import { useDisplayEpisode } from '@/hooks/use-display-episode'
import { useSiteFooterVisible } from '@/hooks/use-site-footer-visible'
import { track } from '@/lib/analytics'
import { useChatPanelStore } from '@/stores/chat-panel-store'
import type { ChatEpisodeRef } from '@/schemas/chat'

/**
 * 가이드 하단의 질문 입력바 — 챗봇 진입점 (Figma `FDH12/InputBar` 2461:54651 · SD-9).
 *
 * 질문을 보내면 패널이 열리고 그 질문이 첫 전송이 된다. 왼쪽의 「챗봇 열기」는 질문 없이 패널만
 * 연다(이전 대화를 보거나, 비로그인이면 로그인 안내를 본다) — 빈 채로 보내도 같다. 패널이 열려 있는
 * 동안에는 없고, 푸터가 화면에 보이는 동안에는 서서히 흐려져 숨는다(쓰던 글은 남는다). 여기서는 챗봇 API를 부르지
 * 않는다 — 조회와 전송은 패널이 한다.
 *
 * 첫 강조(SPEC-FDH-306) 동안에는 초점이 올 때와 같은 보라 테두리 · 글로우를 두고 펄스를 2번 준다(움직임
 * 줄이기면 글로우만). 말풍선(`children`)은 입력바 위 가운데에 붙어 입력바와 함께 숨는다.
 */
// STUB(FDH-7): 하단 입력바는 가이드 셸 소유인데(PRD-FDH-12 §16) 얹을 자리가 아직 없어 이 슬라이스가 화면 하단 고정으로 직접 띄운다. · 회수조건: 가이드 셸이 입력바 자리를 내면 고정 배치를 걷고 그 자리에 넣는다.
export function ChatInputBar({
  animeId,
  current,
  isHighlighted = false,
  children,
}: {
  animeId: number
  current: ChatEpisodeRef
  isHighlighted?: boolean
  /** 입력바 위에 붙는 말풍선 — 첫 강조. */
  children?: ReactNode
}) {
  const { t } = useTranslation()
  const isOpen = useChatPanelStore((state) => state.openAnimeId === animeId)
  const open = useChatPanelStore((state) => state.open)
  const openWithQuestion = useChatPanelStore((state) => state.openWithQuestion)
  const [value, setValue] = useState('')
  // 화면 아래에 고정돼 있어 끝까지 내리면 푸터의 링크와 고지를 덮는다 — 푸터가 보이는 동안 걷는다.
  // 흐려지는 동안에도 DOM에 남으므로 `inert`로 초점·클릭을 막고 보조 기술에서도 뺀다.
  const isFooterVisible = useSiteFooterVisible()
  const toDisplay = useDisplayEpisode(animeId)

  if (isOpen) return null

  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const question = value.trim()
    if (question === '') open(animeId)
    else openWithQuestion(animeId, question)
    // 비회원도 센다. 질문은 원문 대신 글자 수만 싣는다.
    track('chat_open', {
      chat_type: 'guide',
      anime_id: animeId,
      open_method: question === '' ? 'empty_submit' : 'question_submit',
      question_length:
        question === '' ? undefined : countQuestionChars(question),
    })
    setValue('')
  }

  /** 쓰던 글은 건드리지 않는다 — 패널을 닫고 돌아오면 그대로 이어 쓴다. */
  function handlePanelOpen() {
    open(animeId)
    track('chat_open', {
      chat_type: 'guide',
      anime_id: animeId,
      open_method: 'open_button',
    })
  }

  const placeholder = t('chat.inputBar.placeholder', toDisplay(current))
  const hiddenByFooter = isFooterVisible ? 'opacity-0' : ''
  return (
    <>
      {children === undefined || children === null ? null : (
        <NudgeSlot isHidden={isFooterVisible}>{children}</NudgeSlot>
      )}
      <form
        aria-label={t('chat.inputBar.label')}
        // 상담 버튼(`ChannelTalkLauncher`)이 이 표시를 보고 좁은 화면에서 입력바 위로 올라선다. 푸터에 밀려
        // 숨는 동안(`inert`)은 내려온다.
        data-chat-input-bar
        aria-hidden={isFooterVisible || undefined}
        inert={isFooterVisible}
        onSubmit={handleSubmit}
        // 평소에는 옅은 선과 바깥으로 번지는 아주 옅은 띠로 입력란임을 알린다. 초점이 오면 선이 브랜드
        // 보라가 되고 같은 색이 번진다 — 두 그림자는 `styles.css`의 `--shadow-chat-bar(-focus)`다. 첫 강조도
        // 초점과 같은 모양이고, 거기에 펄스(`--animate-chat-bar-pulse`)를 더한다.
        className={`bg-surface has-[input:focus-visible]:border-brand-violet has-[input:focus-visible]:shadow-chat-bar-focus fixed inset-x-4 bottom-4 z-20 mx-auto flex h-13 max-w-180 items-center gap-3 rounded-full border px-2 transition-opacity duration-200 motion-reduce:transition-none lg:bottom-6 ${
          isHighlighted
            ? 'border-brand-violet shadow-chat-bar-focus motion-safe:animate-chat-bar-pulse'
            : 'border-accent/30 shadow-chat-bar'
        } ${hiddenByFooter}`}
      >
        {/* 좁은 화면에서는 글자를 빼고 아이콘만 둔다 — 입력란 폭을 지킨다. */}
        <button
          type="button"
          onClick={handlePanelOpen}
          aria-label={t('chat.inputBar.open')}
          className="bg-muted text-primary hover:bg-overlay-hover flex h-9 shrink-0 items-center gap-1.5 rounded-full px-3 text-[14px] leading-5 font-medium"
        >
          <PanelIcon className="size-4.5" />
          <span className="hidden sm:inline">{t('chat.inputBar.open')}</span>
        </button>
        <span aria-hidden className="bg-border-strong h-5 w-px shrink-0" />
        <SparkleIcon className="text-primary size-5 shrink-0" />
        <input
          type="text"
          value={value}
          onChange={(event) => setValue(event.target.value)}
          onKeyDown={(event) => {
            // 조합을 끝내는 Enter가 폼을 암묵 제출하지 않게 막는다.
            if (isComposingEnter(event)) event.preventDefault()
          }}
          aria-label={placeholder}
          placeholder={placeholder}
          className="text-primary placeholder:text-secondary min-w-0 flex-1 bg-transparent text-base leading-5 font-medium outline-none"
        />
        <button
          type="submit"
          aria-label={t('chat.input.send')}
          className="bg-accent text-on-accent flex size-9 shrink-0 items-center justify-center rounded-full"
        >
          <ArrowUpIcon className="size-4" />
        </button>
      </form>
    </>
  )
}

/**
 * 입력바 위 말풍선 자리 — 입력바(아래 16 · 넓으면 24, 높이 52) 위로 14px 띄운다(Figma `4688:3337` · `4688:3928`).
 *
 * 좁은 화면에서는 말풍선이 입력바 위 오른쪽의 상담 버튼 자리까지 덮는다. 버튼(`ChannelTalkLauncher`)이 말풍선
 * 위로 올라서도록 높이를 `--chat-nudge-height`로 낸다 — 말풍선은 질문 칩이 두 줄까지 늘어 높이가 정해져 있지 않다.
 */
function NudgeSlot({
  isHidden,
  children,
}: {
  isHidden: boolean
  children: ReactNode
}) {
  const slotRef = useRef<HTMLDivElement>(null)

  useEffect(() => {
    const slot = slotRef.current
    if (slot === null) return
    const root = document.documentElement
    const observer = new ResizeObserver(() => {
      root.style.setProperty('--chat-nudge-height', `${slot.offsetHeight}px`)
    })
    observer.observe(slot)
    return () => {
      observer.disconnect()
      root.style.removeProperty('--chat-nudge-height')
    }
  }, [])

  return (
    <div
      ref={slotRef}
      data-chat-nudge
      aria-hidden={isHidden || undefined}
      inert={isHidden}
      className={`fixed inset-x-4 bottom-20.5 z-20 mx-auto max-w-115 transition-opacity duration-200 motion-reduce:transition-none lg:bottom-22.5 ${isHidden ? 'opacity-0' : ''}`}
    >
      {children}
    </div>
  )
}
