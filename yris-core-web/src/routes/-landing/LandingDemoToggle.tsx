import { useTranslation } from 'react-i18next'
import type { LandingSurface } from './landing-layout'
import { LandingPauseIcon, LandingPlayIcon } from './LandingIcon'
import { useReducedMotion } from './use-reduced-motion'

interface LandingDemoToggleProps {
  isPaused: boolean
  onPause: () => void
  onResume: () => void
  /** 놓이는 바탕 — 셸 면이냐 어두운 화면 섹션이냐. */
  surface?: LandingSurface
  className?: string
}

const SURFACE_CLASS: Record<LandingSurface, string> = {
  default:
    'border-border text-secondary hover:bg-body hover:text-primary focus-visible:outline-accent',
  screen:
    'border-landing-screen-line text-on-landing-screen-muted hover:bg-landing-screen-raised hover:text-on-landing-screen focus-visible:outline-on-landing-screen',
}

/**
 * 데모 자동 재생 「멈추기 · 다시 재생」 — 랜딩의 모든 움직이는 목업(경계 데모·같이보기 플레이어)이
 * 같은 단추 하나를 쓴다. 움직임 줄이기면 애초에 돌지 않으니 그리지 않는다.
 * 움직이는 목업은 사용자가 멈출 수 있어야 한다(WCAG 2.2.2).
 */
export function LandingDemoToggle({
  isPaused,
  onPause,
  onResume,
  surface = 'default',
  className = '',
}: LandingDemoToggleProps) {
  const { t } = useTranslation()
  const isReducedMotion = useReducedMotion()

  if (isReducedMotion) return null
  return (
    <button
      type="button"
      onClick={isPaused ? onResume : onPause}
      className={`lg:text-landing-label inline-flex h-10 shrink-0 items-center gap-1.5 rounded-full border px-4 text-base font-bold whitespace-nowrap transition-colors duration-(--duration-fast) focus-visible:outline-2 focus-visible:outline-offset-2 ${SURFACE_CLASS[surface]} ${className}`}
    >
      {isPaused ? (
        <LandingPlayIcon className="size-4" />
      ) : (
        <LandingPauseIcon className="size-4" />
      )}
      {isPaused ? t('landing.common.demoPlay') : t('landing.common.demoPause')}
    </button>
  )
}
