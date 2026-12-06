import { useEffect, useRef } from 'react'
import { useTranslation } from 'react-i18next'
import { BODY_FONT } from '../kurumi-theme'
import { preloadArtOf } from './trade-art'
import {
  averagePriceOf,
  canRetire,
  DAD_WINDOW_TICKS,
  elapsedSecondsOf,
  equityOf,
  marginGaugeOf,
  marginLevelOf,
  moodOf,
  priceOf,
  profileOf,
  type Direction,
  type TradeGame,
} from './trade-engine'
import { useTradeFormat } from './trade-format'
import { faceFxOf } from './trade-fx'
import { TradeAnnouncer } from './TradeAnnouncer'
import { TradeChart } from './TradeChart'
import { TradeChartFx } from './TradeChartFx'
import { TradeControls } from './TradeControls'
import { TradeDadAlert } from './TradeDadAlert'
import { TradeFxLayer } from './TradeFxLayer'
import { TradeKurumiTalk } from './TradeKurumiTalk'
import { TradeNewsBand } from './TradeNewsBand'
import { TradeStatus } from './TradeStatus'
import { useBoardFx } from './use-board-fx'

interface TradeBoardProps {
  game: TradeGame
  isReducedMotion: boolean
  onOpen: (direction: Direction) => void
  onClose: () => void
  onAverage: () => void
  onHide: () => void
  onRetire: () => void
}

/**
 * 거래 화면(한 화면) — 위 잔고·게이지, 속보 띠, 캔들 차트, 인물 얼굴·말풍선, 아래 큰 버튼 둘. 연출은 겹쳐
 * 띄워 배치를 밀지 않는다 — 차트 위(`TradeChartFx`), 화면 전체(`TradeFxLayer`), 흔들림·진동(`useBoardFx`).
 * 판이 끝나면 강제 청산은 화면이 흑백으로 바뀌며 금이 가고, 개부자는 엔화가 쏟아진 뒤 결과 화면으로 넘어간다
 * (넘김은 `KurumiTrade`가 한다). 움직임 줄이기면 흔들림·깜빡임·진동 없이 도장·띠 글자만 멈춘 채 보인다.
 *
 * 통화쌍·가격 소수 자릿수·시드 대비 손익률·은퇴 기준·얼굴·대사·끼어들기는 판의 인물을 따른다(`trade-characters.ts`).
 * 쿠루미 판은 인물 고르기 전과 글자 하나 다르지 않다.
 */
export function TradeBoard({
  game,
  isReducedMotion,
  onOpen,
  onClose,
  onAverage,
  onHide,
  onRetire,
}: TradeBoardProps) {
  const { t } = useTranslation()
  const format = useTradeFormat()
  const boardRef = useRef<HTMLDivElement>(null)
  useBoardFx(boardRef, game, isReducedMotion)
  const { character } = game
  const digits = profileOf(game).priceDigits
  const position = game.position
  const isEnded = game.status !== 'running'

  useEffect(() => {
    // 표정이 바뀔 때·끼어들기가 뜰 때 그림이 늦게 떠 깜빡이지 않게 미리 받는다.
    for (const src of preloadArtOf(character)) {
      const image = new Image()
      image.src = src
    }
  }, [character])

  return (
    <section
      aria-labelledby="kurumi-trade-board-title"
      className={`relative flex flex-1 flex-col overflow-clip bg-(--ku-bg) px-4 pt-3 pb-4 md:pt-6 md:pb-8 ${BODY_FONT}`}
    >
      <div
        ref={boardRef}
        data-motion={isReducedMotion ? 'reduced' : 'full'}
        className={`relative mx-auto flex w-full max-w-190 flex-1 flex-col gap-2.5 transition-[filter] duration-300 motion-reduce:transition-none md:gap-3 ${game.status === 'liquidated' ? 'grayscale' : ''}`}
      >
        <h1 id="kurumi-trade-board-title" className="sr-only">
          {character === 'kurumi'
            ? t('event.kurumi.trade.board.heading', { leverage: game.leverage })
            : t('event.kurumi.trade.board.headingPair', {
                pair: format.pair(character),
                leverage: game.leverage,
              })}
        </h1>
        <TradeStatus
          character={character}
          equity={equityOf(game)}
          tick={game.tick}
          elapsedSeconds={elapsedSecondsOf(game)}
          marginLevel={marginLevelOf(game)}
          gauge={marginGaugeOf(game)}
          isReducedMotion={isReducedMotion}
          retire={
            game.mode === 'endless'
              ? { isEnabled: canRetire(game), onClick: onRetire }
              : undefined
          }
        />
        <TradeNewsBand
          character={character}
          headline={game.headline}
          shockTick={game.shock?.tick ?? null}
          isReducedMotion={isReducedMotion}
        />
        {/* 차트가 남는 높이를 채운다 — 휴대폰 한 화면에서 버튼이 바닥 쪽에 오게(최소 220 · 최대 420). */}
        <div className="flex flex-1 flex-col gap-1.5">
          <div className="flex items-center justify-between gap-2 text-xs leading-none font-extrabold text-(--ku-ink)">
            <span>
              {format.pair(character)} ·{' '}
              {format.leverage(game.leverage, game.mode)}
            </span>
            <span className="truncate text-(--ku-ink-soft)">
              {position === null
                ? t('event.kurumi.trade.board.gauge.idle')
                : t('event.kurumi.trade.board.position', {
                    side: t(
                      `event.kurumi.trade.board.side.${position.direction === 1 ? 'long' : 'short'}`,
                    ),
                    price: format.price(averagePriceOf(position), digits),
                    count: position.averages,
                  })}
            </span>
          </div>
          {/* `z-10` — 고용지표 카운트다운의 어두운 막(차트 둘레 그림자)이 다른 줄을 덮고 차트만 밝게 남는다. */}
          <div className="relative z-10 max-h-105 min-h-55 flex-1 md:min-h-75">
            <TradeChart
              digits={digits}
              candles={game.candles}
              price={priceOf(game)}
              average={position === null ? null : averagePriceOf(position)}
              finalGap={game.finalGap}
            />
            <TradeChartFx game={game} isReducedMotion={isReducedMotion} />
          </div>
        </div>
        <TradeKurumiTalk
          character={character}
          mood={moodOf(game)}
          speech={game.speech}
          fx={faceFxOf(game)}
          isReducedMotion={isReducedMotion}
        />
        <TradeControls
          game={game}
          onOpen={onOpen}
          onClose={onClose}
          onAverage={onAverage}
          isReducedMotion={isReducedMotion}
        />
      </div>
      {game.dad.state === 'active' && !isEnded && (
        <TradeDadAlert
          character={game.character}
          remaining={
            (game.dad.tick + DAD_WINDOW_TICKS - game.tick) / DAD_WINDOW_TICKS
          }
          isReducedMotion={isReducedMotion}
          onHide={onHide}
        />
      )}
      <TradeFxLayer game={game} isReducedMotion={isReducedMotion} />
      <TradeAnnouncer game={game} />
    </section>
  )
}
