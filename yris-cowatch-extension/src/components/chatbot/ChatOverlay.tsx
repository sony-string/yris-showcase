import { useEffect, useRef, useState } from 'react'
import type { ReactNode } from 'react'

/**
 * 패널 안에 뜨는 대화 상자 — 스크림이 **패널만** 덮는다(Figma `overlay` 2465:189 · 2465:292).
 *
 * Astryx `Dialog`를 쓰지 않는 이유: 그것은 화면 전체를 덮는 모달이다. 시안의 「새 대화 확인」과
 * 「회차 변경」은 패널 위에만 뜨고 그동안 가이드는 그대로 읽을 수 있다. 패널의 나머지는 부르는
 * 쪽이 `inert`로 재운다 — 포커스가 스크림 뒤로 가지 않는다.
 *
 * 열리면 대화 상자로 포커스를 옮기고, Esc로 닫고, 닫히면 열기 전 자리로 포커스를 되돌린다.
 *
 * 익스텐션에서 「패널」은 방 화면의 챗봇 본문(`ChatbotTab`의 `data-chatbot-body`)이다 — 스크림은 그
 * 본문만 덮고 머리줄 · 탭 줄 · 싱크 바는 가리지 않는다(SPEC-ext-chatbot-tab §2). 그만큼 자리가 웹보다
 * 낮아 대화 상자가 더 길 수 있다 — 가운데 맞춤을 `justify-center`가 아니라 `my-auto`로 해서, 넘치면
 * 위에서부터 스크롤된다(`justify-center`는 넘친 윗부분을 스크롤로도 못 보게 자른다).
 */
export function ChatOverlay({
  labelledBy,
  onClose,
  children,
}: {
  /** 대화 상자의 이름이 되는 제목 요소의 id. */
  labelledBy: string
  onClose: () => void
  children: ReactNode
}) {
  const dialogRef = useRef<HTMLDivElement>(null)
  // 열기 전의 포커스 자리는 첫 렌더에서 읽는다 — 커밋되면 패널의 나머지가 `inert`가 돼 포커스가
  // 이미 그 자리를 떠난 뒤다.
  const [opener] = useState(() => document.activeElement)

  useEffect(() => {
    const panel = dialogRef.current?.closest<HTMLElement>('[data-chatbot-body]')
    dialogRef.current?.focus()
    return () => {
      if (opener instanceof HTMLElement) opener.focus()
      // 열었던 버튼이 그사이 비활성이 됐으면(「새 대화」를 확인한 뒤) 패널로 돌려 둔다 — 포커스가
      // 문서 맨 위로 떨어지지 않게 한다.
      if (document.activeElement !== opener) panel?.focus()
    }
  }, [opener])

  useEffect(() => {
    const handleKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') onClose()
    }
    document.addEventListener('keydown', handleKeyDown)
    return () => document.removeEventListener('keydown', handleKeyDown)
  }, [onClose])

  return (
    <div className="bg-overlay absolute inset-0 z-10 flex flex-col items-center overflow-y-auto p-5">
      <div
        ref={dialogRef}
        role="dialog"
        aria-modal="true"
        aria-labelledby={labelledBy}
        tabIndex={-1}
        className="bg-surface relative my-auto flex w-full shrink-0 flex-col gap-4 rounded-lg p-6 shadow-[0_2px_8px_0_var(--color-shadow)] outline-none"
      >
        {children}
      </div>
    </div>
  )
}
