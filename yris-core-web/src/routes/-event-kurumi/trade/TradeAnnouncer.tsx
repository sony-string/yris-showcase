import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { useKurumiName } from '../kurumi-name'
import {
  elapsedSecondsOf,
  equityOf,
  marginGaugeOf,
  priceOf,
  profileOf,
  TICKS_PER_SECOND,
  type TradeGame,
} from './trade-engine'
import { characterKeys, useTradeFormat } from './trade-format'

/** 잔고·현재가는 5초마다 한 번 읽는다 — 틱마다 바뀌는 값을 매번 읽으면 화면 읽기가 쉴 틈이 없다. */
const STATUS_EVERY_TICKS = 5 * TICKS_PER_SECOND

interface TradeAnnouncerProps {
  game: TradeGame
}

/**
 * 화면 읽기 전용 알림 두 줄(둘 다 `aria-live="polite"`) — 하나는 5초마다 평가 잔고·현재가·경과 시간, 다른 하나는
 * 속보·끼어들기(쿠루미 판 아빠 귀가)·마진콜·결판처럼 사건이 생길 때. 차트는 화면 읽기에서 숨기고 이것으로 대신한다.
 * 현재가 자릿수·속보 문구·개부자 금액은 판의 인물을 따른다.
 */
export function TradeAnnouncer({ game }: TradeAnnouncerProps) {
  const { t } = useTranslation()
  const name = useKurumiName()
  const format = useTradeFormat()
  const bucket = Math.floor(game.tick / STATUS_EVERY_TICKS)
  const statusText = t('event.kurumi.trade.board.announce.status', {
    equity: format.yen(equityOf(game)),
    price: format.price(priceOf(game), profileOf(game).priceDigits),
    elapsed: format.clock(elapsedSecondsOf(game)),
  })
  const eventText = eventTextOf(game, t, name)
  // 틱마다 다시 그려져도 읽을 글은 5초 칸이 바뀔 때만 바꾼다(렌더 중 상태 맞추기).
  const [status, setStatus] = useState({ bucket, text: statusText })
  if (status.bucket !== bucket) setStatus({ bucket, text: statusText })

  return (
    <div className="sr-only">
      <p aria-live="polite">{status.text}</p>
      <p aria-live="polite">{eventText}</p>
    </div>
  )
}

type Translate = ReturnType<typeof useTranslation>['t']

/** 지금 알릴 사건 — 결판 > 끼어들기 > 마진콜 > 마지막 속보 순으로 하나. */
function eventTextOf(game: TradeGame, t: Translate, name: string): string {
  const { character } = game
  const isKurumi = character === 'kurumi'
  if (game.status !== 'running') {
    // 개부자 금액은 인물 덮어쓰기(모치코 「1억 엔」), 목표가 같은 인물은 쿠루미 문구 그대로다.
    const end = game.endReason === 'retire' ? 'retire' : game.status
    return t(
      characterKeys(`event.kurumi.trade.board.announce.${end}`, character),
    )
  }
  if (game.dad.state === 'active') {
    return isKurumi
      ? t('event.kurumi.trade.board.announce.dad')
      : t(`event.kurumi.trade.board.interrupt.${character}.announce`, { name })
  }
  if (marginGaugeOf(game) === 'call') {
    return t('event.kurumi.trade.board.announce.marginCall')
  }
  const headline = game.headline
  if (headline !== null) {
    const text = t(
      characterKeys(`event.kurumi.trade.news.${headline.id}`, character),
      { name },
    )
    if (headline.call === undefined) {
      return t('event.kurumi.trade.board.announce.news', { text })
    }
    return t('event.kurumi.trade.board.announce.newsCall', {
      text,
      call: t(
        `event.kurumi.trade.board.prophecy.${headline.call === 1 ? 'up' : 'down'}`,
      ),
    })
  }
  return ''
}
