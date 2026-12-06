import { useTranslation } from 'react-i18next'
import { BODY_FONT, CAPTION, CARD, FOCUS_RING, PRESS } from '../kurumi-theme'
import {
  TRADE_CHARACTER_PROFILES,
  type TradeCharacter,
} from './trade-characters'
import {
  FINAL_REPORT_TICK,
  TICKS_PER_SECOND,
  type MarginGauge,
} from './trade-engine'
import { TradeEquity } from './TradeEquity'
import { characterKeys, useTradeFormat } from './trade-format'

/** 게이지를 채우는 범위 — 유지율 50%(청산)에서 비고 250%에서 가득 찬다. */
const GAUGE_EMPTY = 0.5
const GAUGE_FULL = 2.5

const GAUGE_FILL: Record<MarginGauge, string> = {
  idle: 'bg-(--ku-stripe)',
  safe: 'bg-(--ku-secondary)',
  danger: 'bg-(--ku-highlight)',
  call: 'bg-(--ku-danger)',
}

interface TradeStatusProps {
  /** 판의 인물 — 손익률의 기준(시드)과 은퇴 기준 금액이 인물마다 다르다. */
  character: TradeCharacter
  equity: number
  /** 지금 틱 — 떠오르는 숫자가 머무는 시간을 잰다. */
  tick: number
  elapsedSeconds: number
  marginLevel: number | null
  gauge: MarginGauge
  isReducedMotion: boolean
  /**
   * 무한 모드의 「은퇴」 — 3분 승부면 없다. 없으면 시계에 2:50까지의 시간이 붙는다. 글자는 잔고로만 정한다 —
   * 아빠가 와서 잠깐 꺼진 동안에도 「2,000만 엔부터」라고 하면 틀린 말이다.
   */
  retire?: { isEnabled: boolean; onClick: () => void }
}

/**
 * 거래 화면 맨 위 — 평가 잔고(큰 숫자, 굴러가며 바뀜·크게 바뀌면 떠오르는 숫자)·시드 대비 손익률·경과 시간, 그리고
 * 증거금 유지율 게이지(여유 → 위험 → 「마진콜!」). 마진콜은 깜빡이되 움직임 줄이기면 멈춘 채 빨강으로만 보인다.
 * 무한 모드는 잔고 옆(시계 앞)에 「은퇴」를 둔다 — 큰 버튼 줄 옆이 아니라서 거래 중에 잘못 누를 일이 없고, 꺼져
 * 있을 때도 자리를 지켜 개부자 기준(쿠루미 2,000만 엔)을 넘는 순간 화면이 밀리지 않는다.
 */
export function TradeStatus({
  character,
  equity,
  tick,
  elapsedSeconds,
  marginLevel,
  gauge,
  isReducedMotion,
  retire,
}: TradeStatusProps) {
  const { t } = useTranslation()
  const format = useTradeFormat()
  const { startCash, target } = TRADE_CHARACTER_PROFILES[character]
  const change = equity / startCash - 1
  const fill =
    marginLevel === null
      ? 0
      : Math.min(
          Math.max((marginLevel - GAUGE_EMPTY) / (GAUGE_FULL - GAUGE_EMPTY), 0),
          1,
        )
  const isBlinking = gauge === 'call' && !isReducedMotion
  // 은퇴 기준 금액은 인물 덮어쓰기(모치코 「1억 엔」), 목표가 같은 인물은 쿠루미 문구 그대로다.
  const retireLabel =
    equity >= target
      ? t('event.kurumi.trade.board.retire')
      : t(characterKeys('event.kurumi.trade.board.retireLocked', character))

  return (
    <div className={`flex flex-col gap-1.5 px-3.5 py-3 ${CARD} ${BODY_FONT}`}>
      <div className="flex items-center justify-between gap-2">
        <p className={`m-0 ${CAPTION}`}>
          {t('event.kurumi.trade.board.equity')}
        </p>
        <div className="flex items-center gap-1.5">
          {retire !== undefined && (
            <button
              type="button"
              disabled={!retire.isEnabled}
              onClick={retire.onClick}
              className={`rounded-full border-2 border-(--ku-ink) bg-(--ku-highlight) px-2.5 py-1 text-xs leading-none font-extrabold whitespace-nowrap text-(--ku-ink) shadow-(--ku-shadow-3) disabled:cursor-not-allowed disabled:border-(--ku-ink-soft) disabled:bg-(--ku-stripe) disabled:text-(--ku-ink-soft) disabled:shadow-none ${FOCUS_RING} ${PRESS}`}
            >
              {retireLabel}
            </button>
          )}
          <p className="m-0 flex items-center gap-1.5 text-xs leading-none font-extrabold text-(--ku-ink-soft)">
            <span className="sr-only">
              {t('event.kurumi.trade.board.elapsed')}
            </span>
            <span className="rounded-full border-2 border-(--ku-ink) bg-(--ku-bg) px-2 py-1 text-(--ku-ink) tabular-nums">
              {format.clock(elapsedSeconds)}
              {retire === undefined &&
                ` / ${format.clock(FINAL_REPORT_TICK / TICKS_PER_SECOND)}`}
            </span>
          </p>
        </div>
      </div>
      <div className="flex items-baseline justify-between gap-2">
        <TradeEquity
          equity={equity}
          tick={tick}
          isReducedMotion={isReducedMotion}
        />
        <p
          className={`m-0 shrink-0 rounded-lg border-2 border-(--ku-ink) px-2 py-0.5 text-sm leading-tight font-extrabold text-(--ku-ink) tabular-nums ${change >= 0 ? 'bg-(--ku-primary)' : 'bg-(--ku-secondary)'}`}
        >
          {format.percent(change)}
        </p>
      </div>
      <div className="flex items-center gap-2">
        <div className="h-3 flex-1 overflow-hidden rounded-full border-2 border-(--ku-ink) bg-(--ku-bg)">
          <div
            className={`h-full ${GAUGE_FILL[gauge]} ${isBlinking ? 'animate-pulse' : ''}`}
            style={{ width: `${fill * 100}%` }}
          />
        </div>
        <p
          data-gauge={gauge}
          className={`m-0 shrink-0 text-xs leading-none font-extrabold whitespace-nowrap ${gauge === 'call' ? 'text-(--ku-danger)' : 'text-(--ku-ink)'} ${isBlinking ? 'animate-pulse' : ''}`}
        >
          {t('event.kurumi.trade.board.gauge.label')}{' '}
          {marginLevel === null ? '' : `${Math.round(marginLevel * 100)}% · `}
          {t(`event.kurumi.trade.board.gauge.${gauge}`)}
        </p>
      </div>
    </div>
  )
}
