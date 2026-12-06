import { useTranslation } from 'react-i18next'
import { DISPLAY_FONT } from '../kurumi-theme'
import {
  CRACK_IN,
  CRACK_IN_TIMING,
  FLASH,
  FLASH_TIMING,
  GOLD_FLASH_TIMING,
  SLAM,
  SLAM_TIMING,
  SPIN,
  SPIN_TIMING,
} from './trade-fx'
import type { TradeOutcome } from './trade-result'
import { TradeFxCoins } from './TradeFxCoins'
import { useEnterAnimation, useLoopAnimation } from './use-fx-animation'

/** 도장 모양 — 청산은 빨간 겹테두리 도장, 개부자는 금빛 딱지. 기울기는 `rotate`로(움직임이 transform을 쓴다). */
const STAMP_TONE: Record<TradeOutcome, string> = {
  liquidated:
    'rotate-[-12deg] rounded-xl border-[5px] border-(--ku-danger) bg-(--ku-surface) text-(--ku-danger) shadow-[0_0_0_4px_var(--ku-surface),0_0_0_7px_var(--ku-danger),8px_8px_0_7px_var(--ku-ink)]',
  rich: 'rotate-[-6deg] rounded-2xl border-4 border-(--ku-ink) bg-(--ku-highlight) text-(--ku-ink) shadow-(--ku-shadow-6)',
}

/**
 * 금 간 화면 — 도장이 내려앉은 자리에서 사방으로 갈라진 금. 칠한 두께는 늘어나지 않게(`non-scaling-stroke`)
 * 화면을 꽉 채운다.
 */
const CRACKS = [
  'M52 40 L44 31 L38 33 L27 18 L22 19 L8 4',
  'M52 40 L61 30 L66 31 L75 14 L83 10 L94 0',
  'M52 40 L64 44 L72 41 L86 49 L100 46',
  'M52 40 L58 53 L55 61 L63 76 L60 86 L66 100',
  'M52 40 L45 50 L38 52 L30 66 L20 70 L9 90',
  'M52 40 L41 42 L33 39 L18 45 L0 43',
  'M44 31 L46 22 L43 12',
  'M72 41 L76 33 L85 30',
  'M38 52 L33 47 L22 50',
  'M63 76 L72 80 L80 92',
  'M47 36 L55 34 L58 41 L54 47 L47 46 L45 41 Z',
]

interface TradeFxEndProps {
  outcome: TradeOutcome
  /** 무한 모드 은퇴 — 개부자 연출에 도장 글자만 다르다. */
  isRetired: boolean
  seed: number
  isReducedMotion: boolean
}

/**
 * 결판 순간(결과 화면으로 넘어가기 전 1.6초) — 강제 청산은 하얀 섬광·금 가는 화면·「강제 청산!」 도장 쾅(화면이
 * 흑백으로 바뀌는 것은 `TradeBoard`가), 개부자는 금빛 섬광·도는 햇살·쏟아지는 엔화·「개부자 등극!!」 도장. 도장은
 * 0.44초에 내려앉고 1.2초쯤 머문 뒤 결과로 넘어간다. 움직임 줄이기면 도장 글자만 멈춘 채 보인다.
 */
export function TradeFxEnd({
  outcome,
  isRetired,
  seed,
  isReducedMotion,
}: TradeFxEndProps) {
  const { t } = useTranslation()
  const isRich = outcome === 'rich'
  const flashRef = useEnterAnimation<HTMLDivElement>(
    FLASH,
    isRich ? GOLD_FLASH_TIMING : FLASH_TIMING,
    isReducedMotion,
  )
  const stampRef = useEnterAnimation<HTMLParagraphElement>(
    SLAM,
    SLAM_TIMING,
    isReducedMotion,
  )

  return (
    <>
      {!isReducedMotion && (
        <div
          ref={flashRef}
          data-fx="flash"
          className={`absolute inset-0 opacity-0 ${isRich ? 'bg-[radial-gradient(circle_at_50%_40%,var(--ku-surface)_0%,var(--ku-highlight)_38%,transparent_78%)]' : 'bg-(--ku-surface)'}`}
        />
      )}
      {!isReducedMotion && !isRich && <Crack />}
      {!isReducedMotion && isRich && <Sunburst />}
      {!isReducedMotion && isRich && <TradeFxCoins seed={seed} />}
      <div className="absolute inset-x-0 top-[36%] flex justify-center px-4">
        <p
          ref={stampRef}
          data-fx="end-stamp"
          className={`m-0 px-5 py-2.5 text-[44px] leading-none whitespace-nowrap md:text-6xl ${STAMP_TONE[outcome]} ${DISPLAY_FONT}`}
        >
          {t(`event.kurumi.trade.fx.stamp.${isRetired ? 'retire' : outcome}`)}
        </p>
      </div>
    </>
  )
}

function Crack() {
  const ref = useEnterAnimation<SVGSVGElement>(CRACK_IN, CRACK_IN_TIMING, false)
  return (
    <svg
      ref={ref}
      data-fx="crack"
      viewBox="0 0 100 100"
      preserveAspectRatio="none"
      className="absolute inset-0 h-full w-full"
    >
      {CRACKS.map((path) => (
        <g key={path} fill="none" strokeLinejoin="bevel">
          <path
            d={path}
            stroke="var(--ku-surface)"
            strokeWidth="6"
            vectorEffect="non-scaling-stroke"
          />
          <path
            d={path}
            stroke="var(--ku-ink)"
            strokeWidth="2.5"
            vectorEffect="non-scaling-stroke"
          />
        </g>
      ))}
    </svg>
  )
}

/** 도장 뒤 천천히 도는 금빛 햇살. */
function Sunburst() {
  const ref = useLoopAnimation<HTMLDivElement>(SPIN, SPIN_TIMING, false)
  return (
    <div className="absolute inset-x-0 top-[36%] mt-8 flex -translate-y-1/2 justify-center">
      <div
        ref={ref}
        className="size-[min(120vw,640px)] shrink-0 rounded-full bg-[repeating-conic-gradient(rgb(255_216_77/0.85)_0deg_9deg,transparent_9deg_18deg)] [mask-image:radial-gradient(circle,black_20%,transparent_68%)]"
      />
    </div>
  )
}
