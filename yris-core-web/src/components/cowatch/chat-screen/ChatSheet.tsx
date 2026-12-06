import { useEffect, useEffectEvent, useRef, type ReactNode } from 'react'

/**
 * 채팅 화면 아래에서 올라오는 시트의 틀 — ⋯ 방 메뉴와 길게 누른 메시지 메뉴(시안 Main MoreMenu·MessageMenu).
 *
 * 채팅 화면(휴대폰은 창 전체, PC는 채팅 열) 안을 덮는다. 열리면 첫 항목에 포커스를 두고, 바깥을 누르거나 Esc면
 * 닫고 연 자리에 포커스를 돌려준다. 뒤쪽 채팅 화면은 부르는 쪽이 `inert`로 막는다. 문서는 시트가 그려진 문서를
 * 쓴다 — 띄운 창에 그려질 수 있다(SPEC-FDH-344-popout).
 */
export function ChatSheet({
  label,
  onClose,
  children,
}: {
  label: string
  onClose(): void
  children: ReactNode
}) {
  const ref = useRef<HTMLElement>(null)
  const close = useEffectEvent(onClose)

  useEffect(() => {
    const sheet = ref.current
    if (!sheet) return
    const doc = sheet.ownerDocument
    // 띄운 창의 요소는 이 창의 `HTMLElement`가 아니라서 `instanceof`로 가르지 않는다.
    const opener = doc.activeElement as HTMLElement | null
    sheet
      .querySelector<HTMLElement>(
        'button:not(:disabled), a[href], input:not(:disabled)',
      )
      ?.focus()
    const handleKey = (event: KeyboardEvent) => {
      if (event.key === 'Escape') close()
    }
    doc.addEventListener('keydown', handleKey)
    return () => {
      doc.removeEventListener('keydown', handleKey)
      if (opener?.isConnected) opener.focus()
    }
  }, [])

  return (
    <div className="absolute inset-0 z-20">
      {/* 바깥 누름 닫기 — 키보드는 Esc가 같은 일을 한다. */}
      <div aria-hidden className="bg-dim absolute inset-0" onClick={onClose} />
      <section
        ref={ref}
        role="dialog"
        aria-modal="true"
        aria-label={label}
        className="bg-elevated absolute inset-x-0 bottom-0 flex flex-col gap-1.5 rounded-t-[20px] px-3 pt-2.5 pb-[calc(1.5rem+env(safe-area-inset-bottom))] shadow-[0_-8px_30px_rgba(0,0,0,0.18)]"
      >
        <span
          aria-hidden
          className="bg-border-strong h-[5px] w-9 self-center rounded-full"
        />
        {children}
      </section>
    </div>
  )
}
