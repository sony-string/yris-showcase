import { useId, useLayoutEffect, useRef } from 'react'
import type { FormEvent, KeyboardEvent } from 'react'
import { useTranslation } from 'react-i18next'
import { ArrowUpIcon } from '@/components/chat/ChatIcons'
import {
  CHAT_QUESTION_MAX,
  countQuestionChars,
  isComposingEnter,
} from '@/components/chat/chat-rules'

/** 쓴 만큼 늘어나는 높이를 CSS만으로 주는가 — 아니면 입력 때마다 `scrollHeight`로 맞춘다. */
const SUPPORTS_FIELD_SIZING =
  typeof CSS !== 'undefined' && CSS.supports('field-sizing', 'content')

/**
 * 패널 입력창 (Figma `FDH12/Composer` 2461:54642 — Default · Disabled · Multiline · Busy · Over).
 *
 * 여러 줄이다 — 쓴 만큼 높이가 늘고 7줄(`max-h-39` = 20px × 7 + 위아래 여백 16px)을 넘으면 입력창
 * 안에서 스크롤한다.
 * Enter는 전송, Shift+Enter는 줄바꿈이고 한글 조합 중의 Enter는 전송이 아니다.
 *
 * 비활성(`isDisabled`)과 보내기 잠금(`isSendLocked`)은 다르다. 답변을 받는 동안에는 다음 질문을
 * 미리 쓸 수 있게 입력은 열어 두고 보내기만 잠근다.
 */
export function ChatComposer({
  value,
  onChange,
  onSubmit,
  placeholder,
  isDisabled = false,
  isSendLocked = false,
  onFocus,
}: {
  value: string
  onChange: (value: string) => void
  onSubmit: () => void
  placeholder: string
  isDisabled?: boolean
  isSendLocked?: boolean
  /** 입력창에 초점이 갔다 — 보내면 옮겨 갈 화면의 코드를 미리 받는 자리(랜딩 데모). */
  onFocus?: () => void
}) {
  const { t } = useTranslation()
  const fieldRef = useRef<HTMLTextAreaElement>(null)
  const noticeId = useId()

  const length = countQuestionChars(value)
  const isOver = length > CHAT_QUESTION_MAX
  const canSend = !isDisabled && !isSendLocked && length > 0 && !isOver

  useLayoutEffect(() => {
    const field = fieldRef.current
    if (SUPPORTS_FIELD_SIZING || field === null) return
    field.style.height = 'auto'
    // 레이아웃이 없는 환경(테스트)의 0은 반영하지 않는다 — 입력창이 접힌다.
    if (field.scrollHeight > 0) field.style.height = `${field.scrollHeight}px`
  }, [value])

  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (canSend) onSubmit()
  }

  function handleKeyDown(event: KeyboardEvent<HTMLTextAreaElement>) {
    if (event.key !== 'Enter' || event.shiftKey || isComposingEnter(event)) {
      return
    }
    event.preventDefault()
    if (canSend) onSubmit()
  }

  return (
    <form onSubmit={handleSubmit} className="flex flex-col gap-1.5">
      <div
        // 안쪽 여백은 시안의 8 · 8 · 16에서 테두리 1px을 뺀 값이다 — 시안의 52px은 테두리를 포함한다.
        className={`bg-surface flex min-h-13 items-end gap-2 rounded-lg border py-1.75 pr-1.75 pl-3.75 ${
          isOver
            ? 'border-error'
            : 'border-border has-[textarea:focus-visible]:border-accent'
        } ${isDisabled ? 'opacity-50' : ''}`}
      >
        <textarea
          ref={fieldRef}
          rows={1}
          value={value}
          disabled={isDisabled}
          placeholder={placeholder}
          aria-label={t('chat.input.label')}
          aria-invalid={isOver}
          aria-describedby={isOver ? noticeId : undefined}
          onChange={(event) => onChange(event.target.value)}
          onKeyDown={handleKeyDown}
          onFocus={onFocus}
          className="text-primary placeholder:text-secondary field-sizing-content max-h-39 min-w-0 flex-1 resize-none overflow-y-auto bg-transparent py-2 text-base leading-5 font-medium outline-none"
        />
        <button
          type="submit"
          aria-label={t('chat.input.send')}
          disabled={!canSend}
          // 흐리게 그리는 것은 잠겼을 때(답변 중 · 길이 초과)뿐이다 — 빈 입력은 눌리지 않을 뿐 모양은
          // 그대로이고(시안 Default), 비활성 입력창은 상자 전체가 이미 흐리다(시안 Disabled).
          className={`bg-accent text-on-accent flex size-9 shrink-0 items-center justify-center rounded-full ${
            !isDisabled && (isSendLocked || isOver) ? 'opacity-40' : ''
          }`}
        >
          <ArrowUpIcon className="size-4" />
        </button>
      </div>
      {isOver ? (
        <p
          id={noticeId}
          role="alert"
          className="text-error px-1 text-sm leading-5 font-medium"
        >
          {t('chat.input.tooLong', { max: CHAT_QUESTION_MAX })}
        </p>
      ) : null}
    </form>
  )
}
