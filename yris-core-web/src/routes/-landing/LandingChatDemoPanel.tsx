import { useEffect, useLayoutEffect, useRef } from 'react'
import { useTranslation } from 'react-i18next'
import { LockIcon } from '@/components/chat/ChatIcons'
import { DEMO_BASIS } from './landing-demo'
import {
  DemoActions,
  DemoEntries,
  DemoPanelHeader,
  DemoWorkCarousel,
} from './LandingChatDemoParts'
import { useChatDemo } from './use-chat-demo'
import { useReducedMotion } from './use-reduced-motion'

/** 작품을 고른 뒤 패널이 커지는 시간(ms). */
const EXPAND_MS = 450
/** 커진 패널을 화면에 맞출 때 위에 남기는 틈(px). */
const FRAME_MARGIN = 12

/**
 * 데모 패널 — 가이드 챗봇 패널과 같은 모양(머리 · 기준 줄 · 대화 · 아래 칸)에서 입력창 대신 누를 단추만 둔다.
 *
 * 처음에는 「아래 작품 중에 본 것 있어요?」와 그 아래 작품 캐러셀만 담는 낮은 패널이다. 작품을 고르면
 * 캐러셀이 빠지고 패널이 챗봇 패널 높이로 커지며(움직임 줄이기면 바로), 아래 칸 단추가 화면 아래에 깔리지 않게 패널 윗변이
 * 화면 위에 오도록 스크롤한다.
 */
export function LandingChatDemoPanel() {
  const { t } = useTranslation()
  const demo = useChatDemo()
  const isReducedMotion = useReducedMotion()
  const panelRef = useRef<HTMLDivElement>(null)
  const bodyRef = useRef<HTMLDivElement>(null)
  const compactHeight = useRef(0)
  const isExpanded = demo.work !== null
  const hasBasis =
    demo.step === 'question' || demo.step === 'spoiler' || demo.step === 'end'

  // 낮은 패널일 때 높이를 기억해 두었다가, 커질 때 그 높이에서 출발한다.
  useLayoutEffect(() => {
    const panel = panelRef.current
    if (panel === null) return
    if (!isExpanded) {
      compactHeight.current = panel.offsetHeight
      return
    }
    // 커진 뒤 크기를 먼저 잰다 — `animate`는 걸자마자 출발 높이로 그려 그 뒤에 재면 작은 높이가 나온다.
    const rect = panel.getBoundingClientRect()
    if (!isReducedMotion && compactHeight.current > 0) {
      panel.animate(
        [
          { height: `${compactHeight.current}px` },
          { height: `${rect.height}px` },
        ],
        { duration: EXPAND_MS, easing: 'cubic-bezier(.3,.7,.3,1)' },
      )
    }
    // 아래 칸 단추가 화면 아래 그늘·꺾쇠에 깔리지 않게, 커지면 패널 윗변을 화면 위로 올린다.
    if (rect.top > FRAME_MARGIN) {
      window.scrollBy({
        top: rect.top - FRAME_MARGIN,
        behavior: isReducedMotion ? 'auto' : 'smooth',
      })
    }
  }, [isExpanded, isReducedMotion])

  // 새 말이 붙으면 대화 맨 아래를 보인다.
  useEffect(() => {
    const body = bodyRef.current
    if (body !== null && isExpanded) body.scrollTop = body.scrollHeight
  }, [demo.entries, isExpanded])

  return (
    <div
      ref={panelRef}
      role="group"
      aria-label={t('landing.guide.chat.panelLabel')}
      className={`border-border bg-surface shadow-landing-panel flex w-full flex-col overflow-hidden rounded-lg border lg:max-w-200 ${isExpanded ? 'h-130 lg:h-160' : ''}`}
    >
      <DemoPanelHeader work={demo.work} hasBasis={hasBasis} />
      {hasBasis && (
        <div className="border-border bg-surface flex shrink-0 items-center justify-between gap-3 border-b px-5 py-4">
          <p className="text-primary flex items-center gap-1 whitespace-nowrap">
            <span className="text-sm leading-5 font-medium">
              {t('chat.basis.label')}
            </span>
            <span className="text-base leading-5 font-bold">
              {DEMO_BASIS.episode}
            </span>
          </p>
          <p className="text-secondary flex items-center gap-1.5 text-sm leading-5 font-medium whitespace-nowrap">
            <LockIcon className="size-3.5 shrink-0" />
            {t('landing.guide.chat.fixedBasis')}
          </p>
        </div>
      )}
      <div
        ref={bodyRef}
        className={`flex flex-col gap-4 px-4 py-5 lg:px-5 ${isExpanded ? 'min-h-0 flex-1 overflow-y-auto' : ''}`}
      >
        <DemoEntries demo={demo} />
        {demo.step === 'pick' && <DemoWorkCarousel onPick={demo.pick} />}
      </div>
      {isExpanded && !demo.isBusy && (
        <div className="border-border flex shrink-0 flex-col gap-2 border-t px-4 pt-3 pb-4 lg:px-5 lg:pb-5">
          <DemoActions demo={demo} />
        </div>
      )}
    </div>
  )
}
