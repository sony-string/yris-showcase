import { useEffect, useId, useRef, useState } from 'react'
import type { CSSProperties, MouseEvent } from 'react'
import { useTranslation } from 'react-i18next'
import type { GuideBlock } from '@/schemas/guide'

/**
 * 넓은 화면의 목차 (SPEC-FDH-401 §8) — 본문 위에서 스크롤을 따라오는 알약 버튼에 지금 읽는 부분의 번호와
 * 이름이 있고, 누르면 버튼 아래에 목차 판이 펼쳐진다. 뒤 화면은 흐리게 하지 않는다(SD-4).
 *
 * 판은 늘 그려 두고 보이기만 바꾼다 — 닫힐 때도 움직임이 있어야 해서다. 닫힌 동안은 보조 기술·탭 이동에서
 * 빠진다(`inert`). 열 때는 버튼 쪽에서 살짝 내려오며 커지고 항목이 차례로 나타나며, 닫을 때는 더 빨리 사라진다.
 * 움직임 줄이기면 움직이지 않는다.
 *
 * 닫기: 항목 클릭(그 블록으로 이동) · 바깥 클릭 · Esc(초점은 버튼으로). 열 때 초점은 지금 부분 항목으로 간다.
 */

/** 판 — 닫힘은 160ms ease-in, 열림은 220ms(투명도)·260ms(살짝 튀는 커짐). 보이기는 닫힘 움직임이 끝난 뒤 끈다. */
const PANEL_CLOSED =
  'invisible opacity-0 [transform:translateY(-6px)_scale(.96)] [transition:opacity_160ms_ease-in,transform_160ms_ease-in,visibility_0s_linear_160ms]'
const PANEL_OPEN =
  'visible opacity-100 [transform:none] [transition:opacity_220ms_cubic-bezier(.2,0,0,1),transform_260ms_cubic-bezier(.2,.9,.3,1.05),visibility_0s]'
/** 항목 — 열릴 때 40ms 뒤부터 28ms 간격으로 차례로(`--toc-delay`) 나타난다. */
const ITEM_CLOSED =
  'opacity-0 [transform:translateY(-4px)] [transition:opacity_120ms,transform_120ms]'
const ITEM_OPEN =
  'opacity-100 [transform:none] [transition:opacity_200ms_ease-out_var(--toc-delay),transform_240ms_cubic-bezier(.2,0,0,1)_var(--toc-delay)]'

export function BlockTocButton({
  entries,
  activeType,
  onEntryClick,
}: {
  entries: GuideBlock[]
  activeType: string
  onEntryClick: (event: MouseEvent, type: string) => void
}) {
  const { t } = useTranslation()
  const [isOpen, setIsOpen] = useState(false)
  const panelId = useId()
  const rootRef = useRef<HTMLDivElement>(null)
  const buttonRef = useRef<HTMLButtonElement>(null)
  const panelRef = useRef<HTMLElement>(null)

  useEffect(() => {
    if (!isOpen) return
    panelRef.current
      ?.querySelector<HTMLElement>('[aria-current]')
      ?.focus({ preventScroll: true })
    function handlePointerDown(event: PointerEvent) {
      if (!rootRef.current?.contains(event.target as Node)) setIsOpen(false)
    }
    function handleKeyDown(event: KeyboardEvent) {
      if (event.key !== 'Escape') return
      setIsOpen(false)
      buttonRef.current?.focus()
    }
    document.addEventListener('pointerdown', handlePointerDown)
    document.addEventListener('keydown', handleKeyDown)
    return () => {
      document.removeEventListener('pointerdown', handlePointerDown)
      document.removeEventListener('keydown', handleKeyDown)
    }
  }, [isOpen])

  const activeIndex = Math.max(
    0,
    entries.findIndex((block) => block.type === activeType),
  )
  const activeName = t(`guide.block.${entries[activeIndex].type}`)

  return (
    // 높이만큼 아래 여백을 당겨 버튼이 본문 첫 블록 위쪽에 살짝 걸친다 — 따라오는 동안 본문 위에 떠 있는 모양이다.
    // 펼친 판은 화면 아래 챗봇 입력바(z-20)보다 위에 선다.
    <div ref={rootRef} className="sticky top-6 z-30 -mb-10 h-10 self-start">
      <button
        ref={buttonRef}
        type="button"
        aria-expanded={isOpen}
        aria-controls={panelId}
        aria-label={`${t('guide.toc.open')}: ${activeName}`}
        onClick={() => setIsOpen((open) => !open)}
        className="border-border bg-surface text-primary shadow-toc-button inline-flex h-10 items-center gap-2 rounded-full border pr-3.5 pl-3 text-sm"
      >
        <svg
          aria-hidden
          viewBox="0 0 24 24"
          fill="none"
          stroke="currentColor"
          strokeWidth="2"
          className="size-4"
        >
          <path d="M4 6h16M4 12h16M4 18h10" />
        </svg>
        <span className="text-brand-coral text-xs font-bold tabular-nums">
          {String(activeIndex + 1).padStart(2, '0')}
        </span>
        <span className="font-bold">{activeName}</span>
        <svg
          aria-hidden
          viewBox="0 0 24 24"
          fill="none"
          stroke="currentColor"
          strokeWidth="2.2"
          className={`text-secondary size-3 transition-transform duration-220 ease-[cubic-bezier(.2,0,0,1)] motion-reduce:transition-none ${isOpen ? 'rotate-180' : ''}`}
        >
          <path d="M6 9l6 6 6-6" />
        </svg>
      </button>
      <nav
        ref={panelRef}
        id={panelId}
        aria-label={t('guide.toc.regionLabel')}
        aria-hidden={!isOpen || undefined}
        inert={!isOpen}
        className={`border-border bg-surface shadow-toc-panel absolute top-12 left-0 flex w-75 origin-[24px_-8px] flex-col gap-0.5 rounded-2xl border px-2.5 pt-3.5 pb-2 motion-reduce:transition-none ${isOpen ? PANEL_OPEN : PANEL_CLOSED}`}
      >
        {/* 블록 헤더의 영문 오버라인과 같은 표기다 — 이름은 `aria-label`이 진다. */}
        <p
          aria-hidden
          className="text-brand-coral px-2 pb-1.5 text-[11px] font-bold tracking-[0.5px] uppercase"
        >
          Contents
        </p>
        <ol>
          {entries.map((block, index) => (
            <li key={block.type}>
              <a
                href={`#${block.type}`}
                aria-current={index === activeIndex || undefined}
                onClick={(event) => {
                  onEntryClick(event, block.type)
                  setIsOpen(false)
                }}
                style={
                  { '--toc-delay': `${40 + index * 28}ms` } as CSSProperties
                }
                className={`text-primary hover:bg-hover flex gap-2.5 rounded-lg px-2 py-2.5 text-[15px] motion-reduce:transition-none ${
                  index === activeIndex ? 'bg-hover font-bold' : ''
                } ${isOpen ? ITEM_OPEN : ITEM_CLOSED}`}
              >
                <span
                  aria-hidden
                  className="text-secondary w-5 shrink-0 font-normal tabular-nums"
                >
                  {String(index + 1).padStart(2, '0')}
                </span>
                {t(`guide.block.${block.type}`)}
              </a>
            </li>
          ))}
        </ol>
      </nav>
    </div>
  )
}
