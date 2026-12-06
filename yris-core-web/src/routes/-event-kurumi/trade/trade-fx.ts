import type { NewsId } from './trade-content'
import {
  equityOf,
  marginGaugeOf,
  targetOf,
  type TradeGame,
} from './trade-engine'

/**
 * 거래 화면 연출(기획 정본 `temp/urgent-1028/event-v4/PLAN.md` 「게임 1 연출 강화」)의 값·움직임 모음. 연출은
 * 화면 층에서 엔진 상태가 바뀌는 것(속보·잔고·게이지·결판·고용지표·아빠·물타기)을 보고 걸 뿐, 엔진의 규칙·
 * 난수·시간표에는 손대지 않는다.
 *
 * 움직임은 이 게임만 쓰므로 전역 CSS(`styles.css`) 대신 Web Animations(`element.animate`)로 건다 — transform·
 * opacity만 움직여 배치를 밀지 않는다. 움직임 줄이기면 부르는 쪽이 아예 걸지 않고, 글자(도장·띠·숫자)는 멈춘
 * 채로 보인다. jsdom처럼 `animate`가 없는 곳에서는 조용히 건너뛴다.
 */

/** 「개부자 임박!」 — 평가 잔고가 그 인물 목표(쿠루미 2,000만 엔)의 70% 이상. */
const NEAR_TARGET_SHARE = 0.7
/** 폭등·폭락 도장과 떠오르는 숫자가 머무는 틱 — 1초. */
export const STAMP_TICKS = 5
/** 「물타기!」 글자가 머무는 틱 — 1.2초. */
export const SPLASH_TICKS = 6
/** 1000배 「쿠루미 모드 ON」(인물마다 이름이 다르다) 띠가 머무는 틱 — 1.6초. */
export const MODE_BAND_TICKS = 8

/** 쿠루미 얼굴 연출 — 개부자 임박이면 통통 튀고, 마진콜이면 덜덜 떤다. */
export type KurumiFaceFx = 'bounce' | 'tremble' | null

/** 목표가 코앞인가 — 무한 모드에는 닿으면 끝나는 목표가 없다. */
export function isNearTarget(game: TradeGame): boolean {
  return (
    game.mode === 'classic' &&
    equityOf(game) >= targetOf(game) * NEAR_TARGET_SHARE
  )
}

export function faceFxOf(game: TradeGame): KurumiFaceFx {
  if (game.status !== 'running') return null
  if (marginGaugeOf(game) === 'call') return 'tremble'
  return isNearTarget(game) ? 'bounce' : null
}

export type ShakeLevel = 'light' | 'dad' | 'news' | 'slam' | 'rocket' | 'final'

/** 흔들림 세기 — 보통 속보 12px, 대형 속보 16px, 고용지표 발표가 가장 세다. 살짝 기울기도 한다. */
const SHAKE: Record<ShakeLevel, { px: number; deg: number; ms: number }> = {
  light: { px: 5, deg: 0.2, ms: 300 },
  dad: { px: 10, deg: 0.8, ms: 420 },
  news: { px: 12, deg: 0.8, ms: 460 },
  slam: { px: 14, deg: 1.2, ms: 480 },
  rocket: { px: 16, deg: 1.2, ms: 560 },
  final: { px: 20, deg: 1.6, ms: 720 },
}

/** 값이 튄 원인(그 순간의 속보)으로 흔들림 세기를 고른다 — 모치코 전화는 작게 튀니 살짝만. */
export function shakeLevelOf(headline: NewsId | undefined): ShakeLevel {
  if (headline === 'nfpNow') return 'final'
  if (headline === 'rocket') return 'rocket'
  if (headline === 'mochikoCall') return 'light'
  return 'news'
}

/** 애니메이션을 건다 — `animate`가 없으면 아무것도 안 한다. */
export function play(
  element: Element | null,
  keyframes: Keyframe[],
  options: KeyframeAnimationOptions,
): Animation | null {
  if (element === null || typeof element.animate !== 'function') return null
  return element.animate(keyframes, options)
}

/** 화면 흔들기 — 좌우로 줄어들며 흔들리고 살짝 기운다. */
export function shake(
  element: Element | null,
  level: ShakeLevel,
  delay = 0,
): Animation | null {
  const { px, deg, ms } = SHAKE[level]
  const steps = [0, -1, 0.85, -0.65, 0.45, -0.28, 0.12, 0]
  const keyframes = steps.map((step, index) => ({
    transform: `translate(${(step * px).toFixed(1)}px, ${((index % 2 === 0 ? 0.3 : -0.3) * Math.abs(step) * px).toFixed(1)}px) rotate(${(step * deg).toFixed(2)}deg)`,
  }))
  return play(element, keyframes, { duration: ms, delay, easing: 'ease-out' })
}

/** 휴대폰 짧은 진동 — 지원할 때만(마진콜·강제 청산 두 곳). */
export function vibrate(pattern: number | number[]): void {
  if (typeof navigator === 'undefined') return
  if (typeof navigator.vibrate !== 'function') return
  navigator.vibrate(pattern)
}

/** 도장 쾅 — 크게 → 제자리. 기울기는 요소의 `rotate`(Tailwind `rotate-*`)가 따로 준다. */
export const SLAM: Keyframe[] = [
  { transform: 'scale(3.2)', opacity: 0 },
  { transform: 'scale(0.88)', opacity: 1, offset: 0.72 },
  { transform: 'scale(1.05)', opacity: 1, offset: 0.86 },
  { transform: 'scale(1)', opacity: 1 },
]
export const SLAM_TIMING: KeyframeAnimationOptions = {
  duration: 340,
  delay: 100,
  easing: 'ease-in',
  fill: 'both',
}

/** 1초 머무는 도장(폭등·폭락) — 쾅 들어와 머물다 사라진다. */
export const STAMP_BLINK: Keyframe[] = [
  { transform: 'scale(2.4)', opacity: 0 },
  { transform: 'scale(0.92)', opacity: 1, offset: 0.16 },
  { transform: 'scale(1)', opacity: 1, offset: 0.24 },
  { transform: 'scale(1)', opacity: 1, offset: 0.8 },
  { transform: 'scale(1.15)', opacity: 0 },
]
export const STAMP_BLINK_TIMING: KeyframeAnimationOptions = {
  duration: 1000,
  fill: 'forwards',
}

/** 떠오르는 숫자·글자 — 톡 튀어나와 위로 떠오르며 사라진다. */
export const RISE: Keyframe[] = [
  { transform: 'translateY(8px) scale(1.3)', opacity: 0 },
  { transform: 'translateY(0) scale(1)', opacity: 1, offset: 0.14 },
  { transform: 'translateY(-14px) scale(1)', opacity: 1, offset: 0.65 },
  { transform: 'translateY(-36px) scale(1)', opacity: 0 },
]
export const RISE_TIMING: KeyframeAnimationOptions = {
  duration: 1000,
  easing: 'ease-out',
  fill: 'forwards',
}
export const SPLASH_TEXT_TIMING: KeyframeAnimationOptions = {
  duration: 1200,
  easing: 'ease-out',
  fill: 'forwards',
}

/** 톡 — 크게 나타나 제자리(카운트다운 숫자·띠·의성어). */
export const POP: Keyframe[] = [
  { transform: 'scale(2.2)', opacity: 0 },
  { transform: 'scale(0.9)', opacity: 1, offset: 0.6 },
  { transform: 'scale(1)', opacity: 1 },
]
export const POP_TIMING: KeyframeAnimationOptions = {
  duration: 280,
  easing: 'ease-out',
  fill: 'both',
}

/** 섬광 — 확 밝았다 꺼진다. */
export const FLASH: Keyframe[] = [{ opacity: 0.95 }, { opacity: 0 }]
export const FLASH_TIMING: KeyframeAnimationOptions = {
  duration: 420,
  easing: 'ease-out',
}
export const GOLD_FLASH_TIMING: KeyframeAnimationOptions = {
  duration: 900,
  easing: 'ease-out',
}

/** 나타나기 — 서서히(어두워지는 막). */
export const FADE_IN: Keyframe[] = [{ opacity: 0 }, { opacity: 1 }]
export const FADE_IN_TIMING: KeyframeAnimationOptions = {
  duration: 400,
  easing: 'ease-out',
}

/** 깜빡임(경광등) — 되돌아오며 끝없이. */
export const BLINK: Keyframe[] = [{ opacity: 1 }, { opacity: 0.12 }]
export const BLINK_TIMING: KeyframeAnimationOptions = {
  duration: 420,
  direction: 'alternate',
  easing: 'ease-in-out',
}

/** 통통 튐(개부자 임박 얼굴). */
export const BOUNCE: Keyframe[] = [
  { transform: 'translateY(0) scale(1)' },
  { transform: 'translateY(-9px) scale(1.04)', offset: 0.35 },
  { transform: 'translateY(0) scale(0.98)', offset: 0.65 },
  { transform: 'translateY(-3px) scale(1)', offset: 0.82 },
  { transform: 'translateY(0) scale(1)' },
]
export const BOUNCE_TIMING: KeyframeAnimationOptions = { duration: 560 }

/** 덜덜 떨림(마진콜 얼굴). */
export const TREMBLE: Keyframe[] = [
  { transform: 'translate(0, 0) rotate(0deg)' },
  { transform: 'translate(-2px, 1px) rotate(-3deg)' },
  { transform: 'translate(2px, -1px) rotate(3deg)' },
  { transform: 'translate(-1px, 0) rotate(-1.5deg)' },
  { transform: 'translate(0, 0) rotate(0deg)' },
]
export const TREMBLE_TIMING: KeyframeAnimationOptions = { duration: 180 }

/** 반짝(별) — 커졌다 작아지며 돈다. */
export const TWINKLE: Keyframe[] = [
  { transform: 'scale(0.4) rotate(0deg)', opacity: 0.25 },
  { transform: 'scale(1.15) rotate(90deg)', opacity: 1 },
  { transform: 'scale(0.4) rotate(180deg)', opacity: 0.25 },
]
export const TWINKLE_TIMING: KeyframeAnimationOptions = { duration: 900 }

/** 천천히 도는 금빛 햇살(개부자 도장 뒤). */
export const SPIN: Keyframe[] = [
  { transform: 'rotate(0deg)' },
  { transform: 'rotate(360deg)' },
]
export const SPIN_TIMING: KeyframeAnimationOptions = {
  duration: 6000,
  easing: 'linear',
}

/** 띠 밀어 넣기(쿠루미 모드 ON) — 왼쪽에서 들어와 머물다 오른쪽으로 빠진다. 1.6초. */
export const SWEEP: Keyframe[] = [
  { transform: 'translateX(-115%)', opacity: 1 },
  { transform: 'translateX(0)', opacity: 1, offset: 0.16 },
  { transform: 'translateX(0)', opacity: 1, offset: 0.82 },
  { transform: 'translateX(40%)', opacity: 0 },
]
export const SWEEP_TIMING: KeyframeAnimationOptions = {
  duration: 1600,
  easing: 'ease-out',
  fill: 'forwards',
}

/** 테이프 붙이기(MARGIN CALL) — 가로로 쫙 펴진다. */
export const TAPE_IN: Keyframe[] = [
  { transform: 'scaleX(0.1)', opacity: 0 },
  { transform: 'scaleX(1.04)', opacity: 1, offset: 0.7 },
  { transform: 'scaleX(1)', opacity: 1 },
]
export const TAPE_IN_TIMING: KeyframeAnimationOptions = {
  duration: 260,
  easing: 'ease-out',
}

/** 금 가기 — 도장이 내려앉는 순간 쩍 나타난다. */
export const CRACK_IN: Keyframe[] = [
  { transform: 'scale(1.08)', opacity: 0 },
  { transform: 'scale(1)', opacity: 1 },
]
export const CRACK_IN_TIMING: KeyframeAnimationOptions = {
  duration: 120,
  delay: 380,
  easing: 'ease-out',
  fill: 'both',
}
