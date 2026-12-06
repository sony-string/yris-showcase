import { useEffect, useRef } from 'react'
import { useTranslation } from 'react-i18next'
import { DISPLAY_FONT } from '../kurumi-theme'
import { play, RISE, SPLASH_TEXT_TIMING } from './trade-fx'
import { useEnterAnimation } from './use-fx-animation'

/** 물방울 — 버튼 가운데서 위쪽 부채꼴로 튄다(각도°, 거리px). */
const DROPS = [
  [200, 58],
  [215, 74],
  [232, 62],
  [248, 80],
  [262, 66],
  [276, 84],
  [290, 64],
  [306, 78],
  [322, 60],
  [338, 72],
] as const

interface TradeSplashProps {
  isReducedMotion: boolean
}

/**
 * 「물타기」를 누른 순간 — 버튼(오른쪽 칸)에서 물방울이 튀고 「물타기!」가 떠오른다(1.2초). 장식이라 화면 읽기에서
 * 숨긴다. 움직임 줄이기면 물방울 없이 글자만 멈춘 채 보인다.
 */
export function TradeSplash({ isReducedMotion }: TradeSplashProps) {
  const { t } = useTranslation()
  const dropsRef = useRef<HTMLSpanElement>(null)
  const textRef = useEnterAnimation<HTMLSpanElement>(
    RISE,
    SPLASH_TEXT_TIMING,
    isReducedMotion,
  )

  useEffect(() => {
    if (isReducedMotion) return
    const items = dropsRef.current?.children ?? []
    const animations = Array.from(items, (item, index) => {
      const [angle, distance] = DROPS[index]
      const radian = (angle * Math.PI) / 180
      const x = Math.cos(radian) * distance
      const y = Math.sin(radian) * distance
      return play(
        item,
        [
          { transform: 'translate(0, 0) scale(1)', opacity: 1 },
          {
            transform: `translate(${x.toFixed(0)}px, ${y.toFixed(0)}px) scale(0.9)`,
            opacity: 1,
            offset: 0.6,
          },
          {
            transform: `translate(${(x * 1.15).toFixed(0)}px, ${(y * 0.8 + 18).toFixed(0)}px) scale(0.3)`,
            opacity: 0,
          },
        ],
        { duration: 650, easing: 'ease-out', fill: 'forwards' },
      )
    })
    return () => animations.forEach((animation) => animation?.cancel())
  }, [isReducedMotion])

  return (
    <span
      aria-hidden="true"
      data-fx="splash"
      className="pointer-events-none absolute inset-y-0 right-0 w-1/2"
    >
      {!isReducedMotion && (
        <span ref={dropsRef} className="absolute top-1/2 left-1/2">
          {DROPS.map(([angle]) => (
            <span
              key={angle}
              className="absolute -mt-2 -ml-2 size-4 rounded-full border-2 border-(--ku-ink) bg-(--ku-secondary) opacity-0"
            />
          ))}
        </span>
      )}
      {/* 글자가 칸보다 길어도(영어) 가운데에서 양쪽으로 넘치게 flex로 가운데 맞춘다. */}
      <span
        ref={textRef}
        className="absolute inset-x-0 -top-10 flex justify-center"
      >
        <span
          className={`text-[30px] leading-none whitespace-nowrap text-(--ku-secondary) [-webkit-text-stroke:3px_var(--ku-ink)] [paint-order:stroke_fill] ${DISPLAY_FONT}`}
        >
          {t('event.kurumi.trade.fx.average')}
        </span>
      </span>
    </span>
  )
}
