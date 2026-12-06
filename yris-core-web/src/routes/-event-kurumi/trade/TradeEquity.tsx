import { useState } from 'react'
import { HEAVY_FONT } from '../kurumi-theme'
import { useTradeFormat } from './trade-format'
import { RISE, RISE_TIMING, STAMP_TICKS } from './trade-fx'
import { useEnterAnimation, useRollingNumber } from './use-fx-animation'

/** 떠오르는 숫자를 띄우는 변화 — 직전 잔고의 10% 이상이고 5,000엔 이상. */
const FLOAT_RATIO = 0.1
const FLOAT_MIN_YEN = 5_000
/** 한 번에 떠 있는 숫자 수. */
const FLOAT_MAX = 3
/**
 * 잔고와 떠오르는 숫자의 글자 수 합이 이보다 길면 숫자를 잔고 오른쪽 끝이 아니라 잔고 위 왼쪽에 작게 띄운다 —
 * 휴대폰 폭에서 오른쪽 끝에 띄우면 긴 잔고(모치코 판 8~9자리)와 위 줄 시계를 덮는다. 쿠루미 판 보통 길이(잔고 6~7자리)는
 * 예전 자리 그대로다.
 */
const FLOAT_ROOM_CHARS = 20

interface FloatingDelta {
  tick: number
  delta: number
  /** 잔고 위 왼쪽에 작게 띄우나 — 뜨는 순간의 길이로 정해 떠 있는 동안 자리가 바뀌지 않는다. */
  isCompact: boolean
}

interface TradeEquityProps {
  equity: number
  tick: number
  isReducedMotion: boolean
}

/**
 * 평가 잔고 큰 숫자 — 굴러가며 바뀌고, 크게 바뀌면 「+128,000엔」이 1초 동안 떠오른다(이익 초록 계열
 * `--ku-success`, 손실 빨강 계열 `--ku-danger`). 떠오르는 숫자는 장식이라 화면 읽기에서 숨긴다(잔고는
 * `TradeAnnouncer`가 읽는다). 움직임 줄이기면 숫자는 바로 바뀌고 떠오르는 숫자는 1초 동안 멈춰 보인다. 무한
 * 모드에서 칸을 넘어도 말줄임 없이 끝까지 그린다. 잔고·떠오르는 숫자가 길면(모치코 판 8~9자리) 떠오르는 숫자를 잔고 위
 * 왼쪽에 작게 띄워 잔고를 덮지 않는다.
 */
export function TradeEquity({
  equity,
  tick,
  isReducedMotion,
}: TradeEquityProps) {
  const format = useTradeFormat()
  const numberRef = useRollingNumber<HTMLParagraphElement>(
    equity,
    format.yen,
    isReducedMotion,
  )
  // 직전 렌더의 잔고와 견줘 크게 바뀐 순간을 적는다(렌더 중 상태 맞추기 — 틱마다 효과를 돌리지 않는다).
  const [track, setTrack] = useState({
    tick,
    equity,
    floats: [] as FloatingDelta[],
  })
  if (track.tick !== tick || track.equity !== equity) {
    const delta = equity - track.equity
    const isBig =
      Math.abs(delta) >=
      Math.max(Math.abs(track.equity) * FLOAT_RATIO, FLOAT_MIN_YEN)
    const isCompact =
      format.yen(equity).length + deltaTextOf(delta, format.yen).length >
      FLOAT_ROOM_CHARS
    setTrack({
      tick,
      equity,
      floats: [
        ...track.floats.filter((item) => tick - item.tick < STAMP_TICKS),
        ...(isBig ? [{ tick, delta, isCompact }] : []),
      ].slice(-FLOAT_MAX),
    })
  }
  const floats = track.floats.filter((item) => tick - item.tick < STAMP_TICKS)

  return (
    <div className="relative min-w-0 flex-1">
      <p
        ref={numberRef}
        className={`m-0 text-[28px] leading-none whitespace-nowrap text-(--ku-ink) tabular-nums md:text-[34px] ${HEAVY_FONT}`}
      >
        {format.yen(equity)}
      </p>
      {floats.map((item, index) => (
        <DeltaFloat
          key={item.tick}
          delta={item.delta}
          stack={floats.length - 1 - index}
          isCompact={item.isCompact}
          isReducedMotion={isReducedMotion}
        />
      ))}
    </div>
  )
}

/** 떠오르는 숫자 글 — 「+128,000엔」·「−2,589,121엔」. */
function deltaTextOf(delta: number, yen: (amount: number) => string): string {
  return `${delta >= 0 ? '+' : '−'}${yen(Math.abs(delta))}`
}

/** 떠오르는 숫자 자리 — 보통은 잔고 오른쪽 끝에 걸쳐, 길면 잔고 위 왼쪽에 작게(잔고 숫자를 덮지 않게). */
const FLOAT_PLACE = {
  wide: 'right-0 bottom-[85%] text-xl md:text-2xl',
  compact: 'left-0 bottom-[calc(100%+4px)] text-base md:text-xl',
} as const

interface DeltaFloatProps {
  delta: number
  /** 위로 쌓인 칸 — 새 숫자가 아래, 먼저 뜬 숫자가 위. */
  stack: number
  isCompact: boolean
  isReducedMotion: boolean
}

function DeltaFloat({
  delta,
  stack,
  isCompact,
  isReducedMotion,
}: DeltaFloatProps) {
  const format = useTradeFormat()
  const ref = useEnterAnimation<HTMLSpanElement>(
    RISE,
    RISE_TIMING,
    isReducedMotion,
  )

  return (
    <span
      ref={ref}
      aria-hidden="true"
      data-fx="float"
      data-place={isCompact ? 'compact' : 'wide'}
      className={`pointer-events-none absolute z-10 leading-none whitespace-nowrap tabular-nums drop-shadow-[2px_2px_0_var(--ku-ink)] [-webkit-text-stroke:5px_var(--ku-surface)] [paint-order:stroke_fill] ${FLOAT_PLACE[isCompact ? 'compact' : 'wide']} ${delta >= 0 ? 'text-(--ku-success)' : 'text-(--ku-danger)'} ${HEAVY_FONT}`}
      style={{ translate: `0 ${-stack * (isCompact ? 20 : 24)}px` }}
    >
      {deltaTextOf(delta, format.yen)}
    </span>
  )
}
