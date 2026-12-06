import { useEffect, useRef, type ReactNode } from 'react'
import warnIcon from '@/components/cowatch/chat/warn.svg'

/**
 * 신고·차단·내보내기 모달의 틀 — 네이티브 `<dialog>`의 `showModal()`(뒤쪽 비활성 · Esc 닫기가 기본).
 * 패널이 곧 뷰포트라 좌우 18px · 폭 344(380 기준)다. `narrow`면 좌우 30px · 폭 320 · 세로 가운데 —
 * FDH-234 Figma P28 확인 창. 딤은 Figma `FDH239/Dimmer`(color/overlay/dim-alpha).
 *
 * 웹은 창이 패널보다 넓을 수 있다(PC 채팅 탭) — 같은 좌우 여백에 폭 상한(380·320 기준 폭)을 두고 가운데에
 * 둔다(SPEC-FDH-344-chat-web).
 */
export function ChatDialog({
  label,
  top,
  narrow = false,
  dim = true,
  closeOnBackdrop,
  onClose,
  children,
}: {
  label: string
  /** 위쪽 변 — 신고 `6vh`(패널 높이의 6%) · 차단 `34px`(Figma). `narrow`는 가운데라 없다. */
  top?: string
  narrow?: boolean
  /** 거짓이면 뒤 화면을 어둡게 하지 않고 테두리로 가른다(시청자 목록). 뒤쪽은 그래도 눌리지 않는다. */
  dim?: boolean
  closeOnBackdrop: boolean
  onClose(): void
  children: ReactNode
}) {
  const ref = useRef<HTMLDialogElement>(null)

  useEffect(() => {
    const dialog = ref.current
    if (dialog && !dialog.open) dialog.showModal()
  }, [])

  return (
    // 딤 클릭 닫기 — 키보드는 Esc(cancel)가 같은 일을 한다.
    // eslint-disable-next-line jsx-a11y/click-events-have-key-events, jsx-a11y/no-noninteractive-element-interactions
    <dialog
      ref={ref}
      aria-label={label}
      onCancel={(event) => {
        event.preventDefault()
        onClose()
      }}
      onClick={(event) => {
        // 딤(::backdrop)을 누르면 대상이 dialog 자신이다 — 안쪽 내용은 감싼 div가 받는다.
        if (closeOnBackdrop && event.target === event.currentTarget) onClose()
      }}
      style={{ top }}
      className={`bg-elevated ${dim ? 'backdrop:bg-dim' : 'border-border-elevated border backdrop:bg-transparent'} fixed my-0 max-h-[calc(94vh-18px)] w-auto overflow-y-auto rounded-[16px] p-0 shadow-[0_18px_50px_rgba(0,0,0,0.25)] ${narrow ? 'inset-x-[30px] top-1/2 mx-auto max-w-[320px] -translate-y-1/2' : 'inset-x-[18px] mx-auto max-w-[344px]'}`}
    >
      <div
        className={
          narrow
            ? 'flex flex-col gap-1 px-5 pt-5 pb-4'
            : 'flex flex-col gap-3.5 px-[18px] pt-[18px] pb-4'
        }
      >
        {children}
      </div>
    </dialog>
  )
}

/** 모달 머리 — 제목과 ×. `actions`는 × 왼쪽에 놓인다. */
export function DialogHeader({
  title,
  closeLabel,
  actions,
  onClose,
}: {
  title: string
  closeLabel: string
  actions?: ReactNode
  onClose(): void
}) {
  return (
    <div className="flex items-center gap-1">
      <h2 className="text-primary min-w-0 flex-1 text-[16px] leading-[24px] font-bold">
        {title}
      </h2>
      {actions}
      <button
        type="button"
        aria-label={closeLabel}
        onClick={onClose}
        className="text-secondary hover:bg-hover flex size-[26px] items-center justify-center rounded-[7px] text-[18px] leading-[18px] font-medium"
      >
        ×
      </button>
    </div>
  )
}

/** 경고 한 줄(Figma `FDH243/WarnLine`) — 왼쪽 3px 코랄 선 + 경고 아이콘 + 12.5px 글. */
export function WarnLine({ children }: { children: ReactNode }) {
  return (
    <p
      role="alert"
      className="border-brand-coral text-primary flex items-start gap-2 border-l-[3px] py-0.5 pl-[11px] text-[12.5px] leading-[18.125px] font-medium"
    >
      <img
        src={warnIcon}
        alt=""
        className="mt-0.5 size-[15px] shrink-0 dark:hue-rotate-180 dark:invert"
      />
      <span className="min-w-0 flex-1">{children}</span>
    </p>
  )
}

/** 버튼 둘 — 테두리(보조) · 채움(주). Figma 36px · radius 10 · 13.5px Bold. */
export function DialogButton({
  primary,
  disabled,
  onClick,
  children,
}: {
  primary?: boolean
  disabled?: boolean
  onClick(): void
  children: ReactNode
}) {
  return (
    <button
      type="button"
      disabled={disabled}
      onClick={onClick}
      className={`flex h-9 items-center justify-center rounded-[10px] px-4 text-[13.5px] leading-[20.25px] font-bold whitespace-nowrap ${
        primary
          ? 'bg-accent-bg text-on-accent disabled:opacity-35'
          : 'border-border-strong text-primary border disabled:opacity-35'
      }`}
    >
      {children}
    </button>
  )
}
