import { useEffect, useRef, useState, type SVGProps } from 'react'
import { useReportSnackbarArea } from '@/hooks/use-notice-snackbar'

/**
 * 화면 아래 가운데에 잠깐 뜨는 알림 막대 — 떠 있는 표면색 바탕에 옅은 테두리·그림자를 둔 부드러운 톤이다.
 *
 * Astryx `Toast`를 쓰지 않은 이유: 그쪽은 뒤집힌 어두운 표면에 닫기 버튼이 늘 붙고, 오류 유형은
 * 저절로 사라지지 않으며 여러 개가 쌓인다. 여기 요구는 표면색 막대 하나·약 6초 뒤 사라짐·새 알림이
 * 오면 교체라 모양과 수명이 다르다.
 *
 * 한 번에 하나다 — 호출부는 알림마다 새 `id`를 주고, `id`가 바뀌면 시간이 처음부터 다시 간다.
 * 마우스나 키보드 초점이 막대 위에 있는 동안은 시간이 멈춘다. 고지 영역(`role="status"`)은 알림이
 * 없을 때도 자리에 있어야 새 내용이 읽힌다.
 *
 * 떠 있는 동안 막대의 자리를 알린다 — 왼쪽 아래 설문 공지 카드(#237)가 겹치면 그 위로 비킨다.
 */

export const SNACKBAR_DURATION_MS = 6000

export interface SnackbarMessage {
  /** 알림마다 다른 값 — 같은 문구가 다시 와도 새 알림으로 다룬다. */
  id: number
  text: string
  /** 앞 아이콘 — 기본은 오류(느낌표)다. 됐다는 알림(링크 복사 등)만 `success`로 체크를 단다. */
  tone?: 'error' | 'success'
  actionLabel?: string
  onAction?: () => void
}

interface SnackbarProps {
  message: SnackbarMessage | null
  onDismiss: () => void
  /**
   * 막대 모양(바탕·테두리·반경·그림자·여백·폭)을 통째로 바꿀 때 — 사이트 틀 밖의 이벤트 페이지처럼 화면이
   * 자기 시안을 가질 때만 준다. 주면 기본 모양 클래스를 쓰지 않는다(섞이면 어느 쪽이 이길지 순서에 달린다).
   */
  barClassName?: string
}

/** 기본 막대 모양 — 떠 있는 표면색 바탕에 옅은 테두리·그림자. */
const DEFAULT_BAR_CLASS =
  'bg-popover border-border text-primary w-full gap-3 rounded-(--radius-element) border py-2 pr-2 pl-4 shadow-lg sm:w-110'

export function Snackbar({
  message,
  onDismiss,
  barClassName = DEFAULT_BAR_CLASS,
}: SnackbarProps) {
  const [isPaused, setIsPaused] = useState(false)
  const [isHovered, setIsHovered] = useState(false)
  // 멈췄다 다시 갈 때 이어 셀 남은 시간 — 어느 알림의 것인지 함께 적어 새 알림에 새지 않게 한다.
  const remainingRef = useRef<{ id: number; ms: number } | null>(null)
  const barRef = useRef<HTMLDivElement>(null)
  const messageId = message?.id ?? null
  useReportSnackbarArea(barRef, messageId)

  // 막대가 사라지면 떠나는 이벤트가 오지 않는다 — 멈춤 표시를 여기서 걷어야 다음 알림이 사라진다.
  if (messageId === null && (isPaused || isHovered)) {
    setIsPaused(false)
    setIsHovered(false)
  }

  useEffect(() => {
    if (messageId === null || isPaused || isHovered) return
    const saved = remainingRef.current
    const remaining =
      saved !== null && saved.id === messageId ? saved.ms : SNACKBAR_DURATION_MS
    const startedAt = Date.now()
    const timer = setTimeout(onDismiss, remaining)
    return () => {
      clearTimeout(timer)
      remainingRef.current = {
        id: messageId,
        ms: Math.max(0, remaining - (Date.now() - startedAt)),
      }
    }
  }, [messageId, isPaused, isHovered, onDismiss])

  function handleActionClick() {
    const action = message?.onAction
    onDismiss()
    action?.()
  }

  return (
    <div
      role="status"
      aria-live="polite"
      aria-atomic="true"
      // 가이드에서는 화면 아래에 챗봇 입력바가 떠 있어 이 자리를 덮는다 — 입력바(아래 16 · 넓으면 24, 높이 52)가
      // 숨지 않았으면(`inert` 아님) 그 위 12px에, 첫 강조 말풍선(아래 82 · 넓으면 90, 높이는 `--chat-nudge-height`)이
      // 떠 있으면 말풍선 위 12px에 선다. 말풍선이 뜨면 입력바도 함께 있어 두 규칙이 같이 걸리므로 말풍선 쪽을 `!`로
      // 앞세운다. 이 알림은 `body`로 옮겨 그려지기도 해 셸(`group/shell`) 안이라는 보장이 없어서, 상담 버튼과 달리
      // `body:has(...)`로 문서 전체를 본다. 입력바가 없는 화면과 푸터에 밀려 숨은 동안은 아래 16px 그대로다.
      // 넓은 화면에서 챗봇 패널이 열려 있으면 패널이 내는 `--chat-panel-width`만큼 오른쪽을 비워 패널을 덮지 않는다.
      className="pointer-events-none fixed inset-x-4 bottom-4 z-50 flex justify-center lg:right-[calc(var(--chat-panel-width,0px)+1rem)] max-lg:[body:has([data-chat-input-bar]:not([inert]))_&]:bottom-20 lg:[body:has([data-chat-input-bar]:not([inert]))_&]:bottom-22 max-lg:[body:has([data-chat-nudge]:not([inert]))_&]:bottom-[calc(var(--chat-nudge-height,0px)+5.875rem)]! lg:[body:has([data-chat-nudge]:not([inert]))_&]:bottom-[calc(var(--chat-nudge-height,0px)+6.375rem)]!"
    >
      {message !== null && (
        <div
          ref={barRef}
          onMouseEnter={() => setIsHovered(true)}
          onMouseLeave={() => setIsHovered(false)}
          onFocus={() => setIsPaused(true)}
          onBlur={() => setIsPaused(false)}
          className={`pointer-events-auto flex items-center ${barClassName}`}
        >
          {message.tone === 'success' ? (
            <SuccessCircleIcon
              aria-hidden
              className="text-success size-5 shrink-0"
            />
          ) : (
            <AlertCircleIcon
              aria-hidden
              className="text-error size-5 shrink-0"
            />
          )}
          <p className="min-w-0 flex-1 text-sm font-medium">{message.text}</p>
          {message.actionLabel !== undefined && (
            <button
              type="button"
              onClick={handleActionClick}
              className="bg-neutral text-primary hover:bg-overlay-pressed shrink-0 rounded-(--radius-inner) px-3 py-2 text-sm font-bold"
            >
              {message.actionLabel}
            </button>
          )}
        </div>
      )}
    </div>
  )
}

/** 원 안의 느낌표 — 획을 `currentColor`로 두어 오류색을 따른다. */
function AlertCircleIcon(props: SVGProps<SVGSVGElement>) {
  return (
    <svg viewBox="0 0 20 20" fill="none" {...props}>
      <circle
        cx="10"
        cy="10"
        r="8.25"
        stroke="currentColor"
        strokeWidth="1.5"
      />
      <path
        d="M10 5.75v5"
        stroke="currentColor"
        strokeWidth="1.75"
        strokeLinecap="round"
      />
      <circle cx="10" cy="13.75" r="1" fill="currentColor" />
    </svg>
  )
}

/** 원 안의 체크 — 됐다는 알림이 쓴다. 획을 `currentColor`로 두어 성공색을 따른다. */
function SuccessCircleIcon(props: SVGProps<SVGSVGElement>) {
  return (
    <svg viewBox="0 0 20 20" fill="none" {...props}>
      <circle
        cx="10"
        cy="10"
        r="8.25"
        stroke="currentColor"
        strokeWidth="1.5"
      />
      <path
        d="M6.5 10.25L8.9 12.5L13.5 7.75"
        stroke="currentColor"
        strokeWidth="1.75"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  )
}
