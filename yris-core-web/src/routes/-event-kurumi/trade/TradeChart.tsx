import { useTranslation } from 'react-i18next'
import { BODY_FONT, HEAVY_FONT } from '../kurumi-theme'
import type { Candle, Direction } from './trade-engine'
import { useTradeFormat } from './trade-format'

/** 보이는 봉 수 — 1초에 하나라 40초 남짓이 한 화면이다. */
const VISIBLE_CANDLES = 40
/** 그림 좌표(늘려 채운다 — 선 굵기는 `non-scaling-stroke`라 그대로). */
const WIDTH = 400
const HEIGHT = 200

interface TradeChartProps {
  /** 가격 소수 자릿수(인물 표 — 엔 크로스 3, 유로/달러 5). */
  digits: number
  candles: readonly Candle[]
  price: number
  /** 포지션 평단가 — 없으면 줄을 안 그린다. */
  average: number | null
  /** 고용지표 갭 — 마지막 봉이 차트 밖으로 뚫고 나간다. */
  finalGap: Direction | null
}

/**
 * 캔들 차트(SVG) — 높이를 주는 감싼 상자(`relative`)를 꽉 채운다(`h-full`은 flex 항목 안에서 0이 된다). 양봉
 * 핑크·음봉 청록, 현재가 점선(먹)·평단가 점선(노랑). 글자는 늘어나지 않게 SVG 위 HTML로 얹는다. 화면 읽기에서는
 * 숨긴다 — 현재가·잔고는 따로 읽어 준다(`TradeAnnouncer`).
 */
export function TradeChart({
  digits,
  candles,
  price,
  average,
  finalGap,
}: TradeChartProps) {
  const { t } = useTranslation()
  const format = useTradeFormat()
  const visible = candles.slice(-VISIBLE_CANDLES)
  // 갭 봉은 범위 계산에서 빼야 나머지 봉이 납작해지지 않는다(그 봉은 위·아래 끝까지 뚫고 나간다).
  const ranged = finalGap === null ? visible : visible.slice(0, -1)
  const levels = ranged.flatMap((candle) => [candle.high, candle.low])
  if (average !== null) levels.push(average)
  if (finalGap === null) levels.push(price)
  const rawMin = Math.min(...levels)
  const rawMax = Math.max(...levels)
  const pad = Math.max((rawMax - rawMin) * 0.12, rawMax * 0.0002)
  const min = rawMin - pad
  const max = rawMax + pad
  const toY = (value: number) =>
    Math.min(Math.max(((max - value) / (max - min)) * HEIGHT, -4), HEIGHT + 4)
  const slot = WIDTH / VISIBLE_CANDLES
  const offset = VISIBLE_CANDLES - visible.length
  const priceTop = finalGap === null ? (toY(price) / HEIGHT) * 100 : null
  const averageTop = average === null ? null : (toY(average) / HEIGHT) * 100

  return (
    <div
      aria-hidden="true"
      className="absolute inset-0 overflow-hidden rounded-[14px] border-2 border-(--ku-ink) bg-(--ku-surface)"
    >
      <svg
        viewBox={`0 0 ${WIDTH} ${HEIGHT}`}
        preserveAspectRatio="none"
        className="absolute inset-0 h-full w-full"
      >
        {[0.25, 0.5, 0.75].map((ratio) => (
          <line
            key={ratio}
            x1="0"
            x2={WIDTH}
            y1={HEIGHT * ratio}
            y2={HEIGHT * ratio}
            stroke="var(--ku-stripe)"
            strokeWidth="1"
            vectorEffect="non-scaling-stroke"
          />
        ))}
        {visible.map((candle, index) => {
          const center = (offset + index + 0.5) * slot
          const isUp = candle.close >= candle.open
          const top = toY(Math.max(candle.open, candle.close))
          const bottom = toY(Math.min(candle.open, candle.close))
          return (
            <g key={index}>
              <line
                x1={center}
                x2={center}
                y1={toY(candle.high)}
                y2={toY(candle.low)}
                stroke="var(--ku-ink)"
                strokeWidth="1.5"
                vectorEffect="non-scaling-stroke"
              />
              <rect
                x={center - slot * 0.32}
                y={top}
                width={slot * 0.64}
                height={Math.max(bottom - top, 1.2)}
                fill={isUp ? 'var(--ku-primary)' : 'var(--ku-secondary)'}
                stroke="var(--ku-ink)"
                strokeWidth="1.5"
                vectorEffect="non-scaling-stroke"
              />
            </g>
          )
        })}
        {averageTop !== null && (
          <line
            x1="0"
            x2={WIDTH}
            y1={(averageTop / 100) * HEIGHT}
            y2={(averageTop / 100) * HEIGHT}
            stroke="var(--ku-highlight)"
            strokeWidth="2.5"
            strokeDasharray="6 4"
            vectorEffect="non-scaling-stroke"
          />
        )}
        {priceTop !== null && (
          <line
            x1="0"
            x2={WIDTH}
            y1={(priceTop / 100) * HEIGHT}
            y2={(priceTop / 100) * HEIGHT}
            stroke="var(--ku-ink)"
            strokeWidth="1.5"
            strokeDasharray="3 3"
            vectorEffect="non-scaling-stroke"
          />
        )}
      </svg>
      {averageTop !== null && average !== null && (
        <span
          className={`absolute left-1.5 -translate-y-1/2 rounded-md border-[1.5px] border-(--ku-ink) bg-(--ku-highlight) px-1.5 py-px text-[11px] leading-tight font-extrabold text-(--ku-ink) ${BODY_FONT}`}
          style={{ top: `${clampLabel(averageTop)}%` }}
        >
          {t('event.kurumi.trade.board.entry', {
            price: format.price(average, digits),
          })}
        </span>
      )}
      {priceTop !== null && (
        <span
          className={`absolute right-1.5 -translate-y-1/2 rounded-md bg-(--ku-ink) px-1.5 py-px text-[11px] leading-tight font-extrabold text-(--ku-surface) ${BODY_FONT}`}
          style={{ top: `${clampLabel(priceTop)}%` }}
        >
          {format.price(price, digits)}
        </span>
      )}
      {finalGap !== null && (
        <span
          className={`absolute right-2 rounded-lg border-2 border-(--ku-ink) px-2 py-0.5 text-base leading-tight text-(--ku-ink) ${finalGap === 1 ? 'top-2 bg-(--ku-primary)' : 'bottom-2 bg-(--ku-secondary)'} ${HEAVY_FONT}`}
        >
          {finalGap === 1
            ? `${t('event.kurumi.trade.board.final.up')} ↑`
            : `${t('event.kurumi.trade.board.final.down')} ↓`}
        </span>
      )}
    </div>
  )
}

/** 글자 딱지가 차트 위·아래 끝에서 잘리지 않게 안쪽으로 당긴다. */
function clampLabel(top: number): number {
  return Math.min(Math.max(top, 8), 92)
}
