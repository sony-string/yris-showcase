import { useTranslation } from 'react-i18next'
import { useKurumiName } from '../kurumi-name'
import { DISPLAY_FONT } from '../kurumi-theme'
import { CHARACTER_FACE_ART, MODE_ART } from './trade-art'
import type { TradeCharacter } from './trade-characters'
import { marginGaugeOf, type TradeGame } from './trade-engine'
import { characterKeys } from './trade-format'
import {
  BLINK,
  BLINK_TIMING,
  FLASH,
  FLASH_TIMING,
  MODE_BAND_TICKS,
  SWEEP,
  SWEEP_TIMING,
} from './trade-fx'
import { TradeFxEnd } from './TradeFxEnd'
import { useEnterAnimation, useLoopAnimation } from './use-fx-animation'

interface TradeFxLayerProps {
  game: TradeGame
  isReducedMotion: boolean
}

/**
 * 거래 화면 전체에 겹쳐 띄우는 연출 층(맨 위, 누름은 통과) — 마진콜 경광등(가장자리 빨간 빛 깜빡임), 1000배
 * 「쿠루미 모드 ON」 번쩍임·띠(모치코 「억만장자 모드」, 띠 그림은 그 인물 얼굴), 결판
 * 순간(강제 청산·개부자). 모두 장식이라 화면 읽기에서 숨긴다 — 사건은 `TradeAnnouncer`가 읽는다. 움직임 줄이기면
 * 경광등·번쩍임은 없고 띠·도장 글자만 멈춘 채 보인다.
 */
export function TradeFxLayer({ game, isReducedMotion }: TradeFxLayerProps) {
  const isRunning = game.status === 'running'
  const isMarginCall = isRunning && marginGaugeOf(game) === 'call'
  const isModeOn =
    isRunning && game.leverage === 1000 && game.tick < MODE_BAND_TICKS

  return (
    <div
      aria-hidden="true"
      className="pointer-events-none absolute inset-0 z-30 overflow-hidden"
    >
      {isMarginCall && !isReducedMotion && <Beacon />}
      {isModeOn && (
        <ModeOn character={game.character} isReducedMotion={isReducedMotion} />
      )}
      {game.status !== 'running' && (
        <TradeFxEnd
          outcome={game.status}
          isRetired={game.endReason === 'retire'}
          seed={game.seed}
          isReducedMotion={isReducedMotion}
        />
      )}
    </div>
  )
}

/** 경광등 — 화면 가장자리 안쪽 빨간 빛이 깜빡인다(움직임 줄이기면 그리지 않는다). */
function Beacon() {
  const ref = useLoopAnimation<HTMLDivElement>(BLINK, BLINK_TIMING, false)
  return (
    <div
      ref={ref}
      data-fx="beacon"
      className="absolute inset-0 shadow-[inset_0_0_0_5px_var(--ku-danger),inset_0_0_64px_14px_rgb(224_36_94/0.7)]"
    />
  )
}

interface ModeOnProps {
  character: TradeCharacter
  isReducedMotion: boolean
}

/** 1000배를 고른 순간 — 핑크 번쩍 + 「쿠루미 모드 ON」 띠가 지나간다(1.6초). */
function ModeOn({ character, isReducedMotion }: ModeOnProps) {
  const { t } = useTranslation()
  const name = useKurumiName()
  const flashRef = useEnterAnimation<HTMLDivElement>(
    FLASH,
    FLASH_TIMING,
    isReducedMotion,
  )
  const bandRef = useEnterAnimation<HTMLDivElement>(
    SWEEP,
    SWEEP_TIMING,
    isReducedMotion,
  )

  return (
    <>
      {!isReducedMotion && (
        <div
          ref={flashRef}
          data-fx="flash"
          className="absolute inset-0 bg-(--ku-primary) opacity-0"
        />
      )}
      <div className="absolute inset-x-[-8%] top-[34%] rotate-[-4deg]">
        <div
          ref={bandRef}
          data-fx="mode-on"
          className="flex items-center justify-center gap-3 border-y-[3px] border-(--ku-ink) bg-(--ku-primary) py-2.5 shadow-(--ku-shadow-5)"
        >
          <img
            src={
              character === 'kurumi' ? MODE_ART : CHARACTER_FACE_ART[character]
            }
            alt=""
            width={360}
            height={360}
            className="size-12 shrink-0 rounded-xl border-2 border-(--ku-ink) object-cover md:size-14"
          />
          <span
            className={`text-[32px] leading-none whitespace-nowrap text-(--ku-surface) [-webkit-text-stroke:3px_var(--ku-ink)] [paint-order:stroke_fill] md:text-5xl ${DISPLAY_FONT}`}
          >
            {t(characterKeys('event.kurumi.trade.fx.modeOn', character), {
              name,
            })}
          </span>
        </div>
      </div>
    </>
  )
}
