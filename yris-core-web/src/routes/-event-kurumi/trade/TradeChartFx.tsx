import { useTranslation } from 'react-i18next'
import { useKurumiName } from '../kurumi-name'
import { BODY_FONT, DISPLAY_FONT, HEAVY_FONT } from '../kurumi-theme'
import {
  FINAL_REPORT_TICK,
  FINAL_WARNING_TICK,
  marginGaugeOf,
  targetOf,
  TICKS_PER_SECOND,
  type Direction,
  type TradeGame,
} from './trade-engine'
import {
  FADE_IN,
  FADE_IN_TIMING,
  isNearTarget,
  POP,
  POP_TIMING,
  STAMP_BLINK,
  STAMP_BLINK_TIMING,
  STAMP_TICKS,
  TAPE_IN,
  TAPE_IN_TIMING,
  TWINKLE,
  TWINKLE_TIMING,
} from './trade-fx'
import { endlessTierOf } from './trade-result'
import { useEnterAnimation, useLoopAnimation } from './use-fx-animation'
import { titleKeys } from './use-trade-record-text'

/** 반짝임 둘째·셋째 별은 조금 늦게 — 셋이 같이 깜빡이지 않게. */
const TWINKLE_LATE_TIMING: KeyframeAnimationOptions = {
  ...TWINKLE_TIMING,
  delay: 300,
}

/** 글자에 먹 테두리 — 차트·사진 위에서도 읽히게. */
const OUTLINED =
  '[-webkit-text-stroke:3px_var(--ku-ink)] [paint-order:stroke_fill]'

interface TradeChartFxProps {
  game: TradeGame
  isReducedMotion: boolean
}

/**
 * 차트 위에 겹쳐 띄우는 연출(배치는 밀지 않는다, 모두 장식이라 화면 읽기에서 숨김) — 큰 값 튐의 「폭등!!」·
 * 「폭락!!」 도장(1초), 「개부자 임박!」 띠와 반짝임(무한 모드는 그 자리에 지금까지의 등급 — 올라설 때마다 톡
 * 튄다), 마진콜 「MARGIN CALL」 테이프, 2:47부터 「운명의 고용지표」 3·2·1과 차트만 밝히는 어두운 막. 움직임
 * 줄이기면 글자만 멈춘 채로 보인다.
 *
 * 무한 모드 등급은 그 인물의 개부자 기준(은퇴할 수 있는 잔고)부터 보인다 — 기준이 큰 인물(모치코 1억 엔)이 은퇴도
 * 못 하는 잔고에서 등급을 달고 있지 않게. 쿠루미는 기준이 첫 등급 금액과 같아 예전과 같다. 등급 이름은 결과 카드와 같은 칭호 키
 * (`titleKeys` — `title.<등급>.<인물>.name` 덮어쓰기가 먼저)다.
 */
export function TradeChartFx({ game, isReducedMotion }: TradeChartFxProps) {
  const { t } = useTranslation()
  const name = useKurumiName()
  const isRunning = game.status === 'running'
  const shock = game.shock
  const isShockShown =
    isRunning &&
    shock !== null &&
    game.tick - shock.tick < STAMP_TICKS &&
    game.headline?.id !== 'mochikoCall'
  const countdown =
    isRunning && game.mode === 'classic' && game.tick >= FINAL_WARNING_TICK
      ? Math.ceil((FINAL_REPORT_TICK - game.tick) / TICKS_PER_SECOND)
      : null
  const peak = game.stats.peakEquity
  const tier =
    isRunning && game.mode === 'endless' && peak >= targetOf(game)
      ? endlessTierOf(peak)
      : null

  return (
    <div aria-hidden="true" className="pointer-events-none absolute inset-0">
      {countdown !== null && <Spotlight isReducedMotion={isReducedMotion} />}
      {isRunning && marginGaugeOf(game) === 'call' && (
        <MarginTape isReducedMotion={isReducedMotion} />
      )}
      {isRunning && isNearTarget(game) && (
        <RankBand
          text={t('event.kurumi.trade.fx.nearTarget')}
          isReducedMotion={isReducedMotion}
        />
      )}
      {tier !== null && (
        <RankBand
          key={tier}
          text={t(titleKeys(tier, game.character, 'name'), { name })}
          isReducedMotion={isReducedMotion}
        />
      )}
      {isShockShown && (
        <ShockStamp
          key={shock.tick}
          direction={shock.direction}
          isReducedMotion={isReducedMotion}
        />
      )}
      {countdown !== null && (
        <Countdown
          key={countdown}
          value={countdown}
          isReducedMotion={isReducedMotion}
        />
      )}
    </div>
  )
}

interface MotionProps {
  isReducedMotion: boolean
}

/** 차트 바깥을 어둡게 — 차트 상자 둘레의 아주 큰 그림자(차트 감싼 상자가 `z-10`이라 다른 줄을 덮는다). */
function Spotlight({ isReducedMotion }: MotionProps) {
  const ref = useEnterAnimation<HTMLDivElement>(
    FADE_IN,
    FADE_IN_TIMING,
    isReducedMotion,
  )
  return (
    <div
      ref={ref}
      data-fx="dim"
      className="absolute inset-0 rounded-[14px] shadow-[0_0_0_200vmax_rgb(43_34_48/0.74)]"
    />
  )
}

function ShockStamp({
  direction,
  isReducedMotion,
}: MotionProps & { direction: Direction }) {
  const { t } = useTranslation()
  const ref = useEnterAnimation<HTMLParagraphElement>(
    STAMP_BLINK,
    STAMP_BLINK_TIMING,
    isReducedMotion,
  )
  return (
    <div className="absolute inset-0 flex items-center justify-center">
      <p
        ref={ref}
        data-fx="shock-stamp"
        className={`m-0 rotate-[-8deg] rounded-2xl border-[3px] border-(--ku-ink) px-4 py-1.5 text-[44px] leading-none whitespace-nowrap text-(--ku-surface) shadow-(--ku-shadow-5) md:text-6xl ${direction === 1 ? 'bg-(--ku-primary)' : 'bg-(--ku-secondary)'} ${OUTLINED} ${DISPLAY_FONT}`}
      >
        {t(
          direction === 1
            ? 'event.kurumi.trade.fx.surge'
            : 'event.kurumi.trade.fx.plunge',
        )}
      </p>
    </div>
  )
}

function RankBand({ text, isReducedMotion }: MotionProps & { text: string }) {
  const bandRef = useEnterAnimation<HTMLParagraphElement>(
    POP,
    POP_TIMING,
    isReducedMotion,
  )
  return (
    <div className="absolute top-2 left-2" data-fx="rank-band">
      <p
        ref={bandRef}
        className={`m-0 rotate-[-4deg] rounded-lg border-2 border-(--ku-ink) bg-(--ku-highlight) px-2.5 py-1 text-lg leading-none whitespace-nowrap text-(--ku-ink) shadow-(--ku-shadow-3) ${HEAVY_FONT}`}
      >
        {text}
      </p>
      {!isReducedMotion && (
        <>
          <Sparkle className="-top-3 -right-4" />
          <Sparkle className="-bottom-3 left-1/3" isLate />
          <Sparkle className="top-0 -left-3" isLate />
        </>
      )}
    </div>
  )
}

interface SparkleProps {
  className: string
  isLate?: boolean
}

/** 반짝이는 별 — 움직임 줄이기면 아예 그리지 않는다(부르는 쪽이 가린다). */
function Sparkle({ className, isLate = false }: SparkleProps) {
  const ref = useLoopAnimation<HTMLSpanElement>(
    TWINKLE,
    isLate ? TWINKLE_LATE_TIMING : TWINKLE_TIMING,
    false,
  )
  return (
    <span
      ref={ref}
      className={`absolute text-xl leading-none text-(--ku-highlight) [-webkit-text-stroke:1.5px_var(--ku-ink)] ${className}`}
    >
      ✦
    </span>
  )
}

function MarginTape({ isReducedMotion }: MotionProps) {
  const { t } = useTranslation()
  const ref = useEnterAnimation<HTMLDivElement>(
    TAPE_IN,
    TAPE_IN_TIMING,
    isReducedMotion,
  )
  return (
    <div
      ref={ref}
      data-fx="tape"
      className="absolute -inset-x-3 bottom-[16%] flex h-9 rotate-[-5deg] items-center justify-center border-y-2 border-(--ku-ink) bg-[repeating-linear-gradient(-45deg,var(--ku-highlight)_0_14px,var(--ku-ink)_14px_28px)] shadow-(--ku-shadow-3)"
    >
      <span
        className={`rounded-md border-2 border-(--ku-ink) bg-(--ku-danger) px-2.5 py-1 text-base leading-none tracking-wider whitespace-nowrap text-(--ku-surface) ${HEAVY_FONT}`}
      >
        {t('event.kurumi.trade.fx.marginCall')}
      </span>
    </div>
  )
}

function Countdown({
  value,
  isReducedMotion,
}: MotionProps & { value: number }) {
  const { t } = useTranslation()
  const ref = useEnterAnimation<HTMLParagraphElement>(
    POP,
    POP_TIMING,
    isReducedMotion,
  )
  return (
    <div className="absolute inset-0 flex flex-col items-center justify-center gap-1">
      <p
        className={`m-0 rounded-md bg-(--ku-ink) px-2 py-1 text-xs leading-none font-extrabold text-(--ku-highlight) ${BODY_FONT}`}
      >
        {t('event.kurumi.trade.fx.countdown')}
      </p>
      <p
        ref={ref}
        data-fx="countdown"
        className={`m-0 text-[112px] leading-none text-(--ku-highlight) drop-shadow-[5px_5px_0_var(--ku-ink)] [-webkit-text-stroke:5px_var(--ku-ink)] [paint-order:stroke_fill] md:text-[150px] ${DISPLAY_FONT}`}
      >
        {value}
      </p>
    </div>
  )
}
