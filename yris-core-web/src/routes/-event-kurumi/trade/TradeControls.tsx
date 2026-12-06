import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import {
  canTrade,
  isOrderLocked,
  type Direction,
  type TradeGame,
} from './trade-engine'
import { SPLASH_TICKS } from './trade-fx'
import { TradeButton } from './TradeButton'
import { TradeSplash } from './TradeSplash'

interface TradeControlsProps {
  game: TradeGame
  onOpen: (direction: Direction) => void
  onClose: () => void
  onAverage: () => void
  isReducedMotion: boolean
}

/**
 * 거래 버튼 둘 — 포지션이 없으면 「오른다 ↑ 사자」·「내린다 ↓ 팔자」, 있으면 「청산」·「물타기」(한 번에 한
 * 방향). 고용지표 직전(2:48~)엔 「발표 대기 중…」 하나로 바뀌어 누를 수 없다. 아빠가 와 있을 때·판이 끝난 뒤에도
 * 꺼진다. 물타기가 들어가면(누름·아빠 때문에 미끄러짐) 「물타기」 버튼에서 물방울이 튀고 「물타기!」가 떠오른다.
 */
export function TradeControls({
  game,
  onOpen,
  onClose,
  onAverage,
  isReducedMotion,
}: TradeControlsProps) {
  const { t } = useTranslation()
  const averages = game.stats.averages
  // 물타기 수가 바뀐 틱을 적는다(렌더 중 상태 맞추기) — 그 뒤 1.2초 동안 물방울·글자를 띄운다.
  const [splash, setSplash] = useState({
    count: averages,
    tick: null as number | null,
  })
  if (splash.count !== averages) {
    setSplash({ count: averages, tick: game.tick })
  }
  const isEnabled = canTrade(game)
  const isSplashing =
    splash.tick !== null && game.tick - splash.tick < SPLASH_TICKS

  if (game.status === 'running' && isOrderLocked(game)) {
    return (
      <TradeButton
        label={t('event.kurumi.trade.board.locked')}
        tone="plain"
        isDisabled
        onClick={() => {}}
      />
    )
  }

  return (
    <div className="relative grid grid-cols-2 gap-3">
      {game.position === null ? (
        <>
          <TradeButton
            label={t('event.kurumi.trade.board.buy')}
            tone="up"
            isDisabled={!isEnabled}
            onClick={() => onOpen(1)}
          />
          <TradeButton
            label={t('event.kurumi.trade.board.sell')}
            tone="down"
            isDisabled={!isEnabled}
            onClick={() => onOpen(-1)}
          />
        </>
      ) : (
        <>
          <TradeButton
            label={t('event.kurumi.trade.board.close')}
            tone="plain"
            isDisabled={!isEnabled}
            onClick={onClose}
          />
          <TradeButton
            label={t('event.kurumi.trade.board.average')}
            tone={game.position.direction === 1 ? 'up' : 'down'}
            isDisabled={!isEnabled}
            onClick={onAverage}
          />
        </>
      )}
      {isSplashing && (
        <TradeSplash key={splash.count} isReducedMotion={isReducedMotion} />
      )}
    </div>
  )
}
