import { useCallback, useEffect, useState } from 'react'
import type { TradeCharacter } from './trade-characters'
import {
  averageDown,
  closePosition,
  createGame,
  hidePhone,
  openPosition,
  retire,
  stepGame,
  TICK_MS,
  type Direction,
  type Leverage,
  type TradeGame,
  type TradeMode,
} from './trade-engine'

/** 판이 끝나고 결과 화면으로 넘어가기까지 — 1.6초(8틱). 마지막 봉(갭·청산)과 「강제 청산!」을 볼 틈. */
export const RESULT_DELAY_TICKS = 8

interface Session {
  game: TradeGame
  /** 판이 끝난 뒤 지난 틱 수. */
  ticksSinceEnd: number
}

/** 시계 한 번 — 판이 돌면 한 틱 밀고, 끝났으면 결과로 넘어갈 때까지 센다. */
function advance(session: Session): Session {
  if (session.game.status === 'running') {
    return { ...session, game: stepGame(session.game) }
  }
  return { ...session, ticksSinceEnd: session.ticksSinceEnd + 1 }
}

/**
 * 게임 화면 훅 — 엔진 상태 하나를 들고 `TICK_MS`(0.2초)마다 시계를 한 번 돌린다. 판이 끝나도 8틱을 더 세고
 * `isOver`가 참이 되면 시계를 멈춘다(화면이 결과로 넘어가는 신호). 시계는 `setInterval` 하나뿐이다 — 테스트는
 * 그것만 가짜로 돌려 판을 끝까지 민다.
 *
 * 시드는 판을 시작할 때 `Math.random()`으로 정한다 — 테스트는 그것을 고정해 같은 시장을 다시 돈다. 인물을
 * 안 넘기면 쿠루미 판이다.
 */
export function useTradeGame() {
  const [session, setSession] = useState<Session | null>(null)
  const isOver = session !== null && session.ticksSinceEnd >= RESULT_DELAY_TICKS
  const isTicking = session !== null && !isOver

  useEffect(() => {
    if (!isTicking) return
    const timer = window.setInterval(() => {
      setSession((current) => (current === null ? current : advance(current)))
    }, TICK_MS)
    return () => window.clearInterval(timer)
  }, [isTicking])

  const start = useCallback(
    (
      leverage: Leverage,
      mode: TradeMode,
      character: TradeCharacter = 'kurumi',
    ) => {
      const seed = Math.floor(Math.random() * 2 ** 32)
      setSession({
        game: createGame({ seed, leverage, mode, character }),
        ticksSinceEnd: 0,
      })
    },
    [],
  )

  const reset = useCallback(() => setSession(null), [])

  const apply = useCallback((action: (game: TradeGame) => TradeGame) => {
    setSession((current) =>
      current === null ? current : { ...current, game: action(current.game) },
    )
  }, [])

  return {
    game: session?.game ?? null,
    isOver,
    start,
    reset,
    open: (direction: Direction) =>
      apply((game) => openPosition(game, direction)),
    close: () => apply(closePosition),
    average: () => apply(averageDown),
    hide: () => apply(hidePhone),
    retire: () => apply(retire),
  }
}
