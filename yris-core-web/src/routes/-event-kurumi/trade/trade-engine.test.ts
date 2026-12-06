import { describe, expect, it } from 'vitest'
import {
  AUTO_ENTRY_TICK,
  averageDown,
  averagePriceOf,
  canRetire,
  closePosition,
  createGame,
  DAD_WINDOW_TICKS,
  equityOf,
  FINAL_REPORT_TICK,
  hidePhone,
  LEVERAGES,
  marginLevelOf,
  openPosition,
  ORDER_LOCK_TICK,
  retire,
  SEED_CASH,
  stepGame,
  TARGET_EQUITY,
  TICKS_PER_SECOND,
  type Leverage,
  type TradeGame,
} from './trade-engine'

function steps(game: TradeGame, count: number): TradeGame {
  let next = game
  for (let index = 0; index < count; index += 1) next = stepGame(next)
  return next
}

/** 아빠가 오면 바로 숨기며 `tick`까지(또는 판이 끝날 때까지) 민다. */
function runHiding(game: TradeGame, tick: number): TradeGame {
  let next = game
  while (next.status === 'running' && next.tick < tick) {
    next = stepGame(hidePhone(next))
  }
  return next
}

/** 아빠 귀가를 바로 다음 틱으로 당긴다(시장은 그대로). */
function withDadSoon(game: TradeGame): TradeGame {
  return { ...game, dad: { tick: game.tick + 1, state: 'waiting' } }
}

/** 포지션을 연 뒤 가격(로그)을 `move`만큼 옮긴다 — 다음 틱의 흔들림보다 훨씬 크게 준다. */
function moved(game: TradeGame, move: number): TradeGame {
  return { ...game, logPrice: game.logPrice + move }
}

function positionOf(game: TradeGame) {
  if (game.position === null) throw new Error('포지션이 없다')
  return game.position
}

function levelOf(game: TradeGame): number {
  const level = marginLevelOf(game)
  if (level === null) throw new Error('포지션이 없다')
  return level
}

function firstSeed(
  leverage: Leverage,
  predicate: (game: TradeGame) => boolean,
): number {
  for (let seed = 1; seed < 10_000; seed += 1) {
    if (predicate(createGame({ seed, leverage }))) return seed
  }
  throw new Error('조건에 맞는 시드가 없다')
}

describe('trade-engine 시장', () => {
  it('같은 시드면 가격·봉·속보·아빠 귀가·고용지표의 운까지 똑같이 흐른다(시드 재현성)', () => {
    const first = steps(createGame({ seed: 42, leverage: 100 }), 300)
    const second = steps(createGame({ seed: 42, leverage: 100 }), 300)

    expect(second).toStrictEqual(first)
    expect(
      steps(createGame({ seed: 43, leverage: 100 }), 300).logPrice,
    ).not.toBe(first.logPrice)
  })

  it('시드 30만 엔·호주달러/엔 96~104엔에서 시작하고 봉은 1초에 하나씩 쌓인다', () => {
    const game = createGame({ seed: 7, leverage: 25 })

    expect(game.cash).toBe(SEED_CASH)
    expect(Math.exp(game.logPrice)).toBeGreaterThanOrEqual(96)
    expect(Math.exp(game.logPrice)).toBeLessThan(104)
    expect(steps(game, 10 * TICKS_PER_SECOND).candles).toHaveLength(11)
  })

  it('속보가 뜨고 1.2초 뒤 값이 크게 튄다', () => {
    const game = createGame({ seed: 11, leverage: 1000 })
    const newsTick = game.schedule[0].tick
    const shown = runHiding(game, newsTick)

    expect(shown.headline).toStrictEqual({
      id: game.schedule[0].id,
      tick: newsTick,
    })
    expect(runHiding(shown, newsTick + 5).shock).toBeNull()
    expect(runHiding(shown, newsTick + 6).shock?.tick).toBe(newsTick + 6)
  })
})

describe('trade-engine 거래', () => {
  it('진입은 잔고 × 레버리지의 절반이라 증거금 유지율 200%에서 시작한다', () => {
    const game = openPosition(createGame({ seed: 3, leverage: 100 }), 1)

    expect(game.position?.notional).toBe(SEED_CASH * 100 * 0.5)
    expect(marginLevelOf(game)).toBeCloseTo(2)
    expect(game.stats.trades).toBe(1)
  })

  it('한 번에 한 방향 — 포지션이 있으면 새 진입을, 없으면 청산·물타기를 받지 않는다', () => {
    const empty = createGame({ seed: 3, leverage: 100 })
    const opened = openPosition(empty, -1)

    expect(closePosition(empty)).toBe(empty)
    expect(averageDown(empty)).toBe(empty)
    expect(openPosition(opened, 1)).toBe(opened)
  })

  it('물타기는 같은 쪽으로 평가 잔고 × 레버리지의 4분의 1을 더 사고, 평단가를 옮기고, 유지율을 낮춘다', () => {
    const opened = openPosition(createGame({ seed: 3, leverage: 100 }), 1)
    const dipped = moved(opened, -0.002)
    const averaged = averageDown(dipped)
    const before = opened.position
    const after = averaged.position

    expect(after?.direction).toBe(1)
    expect(after?.notional).toBeCloseTo(
      (before?.notional ?? 0) + equityOf(dipped) * 100 * 0.25,
    )
    expect(averagePriceOf(positionOf(averaged))).toBeLessThan(
      averagePriceOf(positionOf(opened)),
    )
    expect(averagePriceOf(positionOf(averaged))).toBeGreaterThan(
      Math.exp(dipped.logPrice),
    )
    expect(levelOf(averaged)).toBeLessThan(levelOf(dipped))
    expect(averaged.stats.averages).toBe(1)
  })

  it('청산하면 평가 손익이 잔고에 들어가고 포지션이 닫힌다', () => {
    const opened = moved(
      openPosition(createGame({ seed: 3, leverage: 25 }), -1),
      -0.01,
    )
    const closed = closePosition(opened)

    expect(closed.position).toBeNull()
    expect(closed.cash).toBeCloseTo(equityOf(opened))
    expect(closed.cash).toBeGreaterThan(SEED_CASH)
    expect(closed.speech.category).toBe('takeProfit')
  })

  it('증거금 유지율이 50% 이하로 떨어지면 강제 청산으로 판이 끝난다', () => {
    const opened = openPosition(createGame({ seed: 5, leverage: 100 }), 1)
    const ended = stepGame(moved(opened, -0.016))

    expect(ended.status).toBe('liquidated')
    expect(ended.endReason).toBe('lossCut')
    expect(ended.position).toBeNull()
    expect(ended.cash).toBeGreaterThanOrEqual(0)
    expect(stepGame(ended)).toBe(ended)
  })

  it('유지율 100% 아래면 마진콜(멘붕)이지만 50% 위면 판이 이어진다', () => {
    const opened = openPosition(createGame({ seed: 5, leverage: 100 }), 1)
    const called = stepGame(moved(opened, -0.012))

    expect(called.status).toBe('running')
    expect(levelOf(called)).toBeLessThan(1)
    expect(levelOf(called)).toBeGreaterThan(0.5)
  })

  it('평가 잔고가 2,000만 엔에 닿으면 그 자리에서 개부자로 판이 끝난다(목표 도달)', () => {
    const rich = { ...createGame({ seed: 9, leverage: 25 }), cash: 19_000_000 }
    const ended = stepGame(moved(openPosition(rich, 1), 0.01))

    expect(ended.status).toBe('rich')
    expect(ended.endReason).toBe('target')
    expect(ended.cash).toBeGreaterThanOrEqual(TARGET_EQUITY)
    expect(ended.stats.peakEquity).toBeGreaterThanOrEqual(TARGET_EQUITY)
  })
})

describe('trade-engine 아빠 귀가', () => {
  it('2초 안에 폰을 숨기지 못하면 물타기 한 번이 강제로 들어간다', () => {
    const opened = withDadSoon(
      openPosition(createGame({ seed: 2, leverage: 25 }), 1),
    )
    const arrived = stepGame(opened)

    expect(arrived.dad.state).toBe('active')
    expect(openPosition(closePosition(arrived), -1).position?.direction).toBe(1)

    const slipped = steps(arrived, DAD_WINDOW_TICKS)
    expect(slipped.dad.state).toBe('slipped')
    expect(slipped.stats.averages).toBe(1)
    expect(slipped.stats.dadSlipped).toBe(true)
  })

  it('포지션이 없을 때 못 숨기면 손이 미끄러져 사자로 들어간다', () => {
    const slipped = steps(
      withDadSoon(createGame({ seed: 2, leverage: 25 })),
      1 + DAD_WINDOW_TICKS,
    )

    expect(slipped.position?.direction).toBe(1)
    expect(slipped.stats.trades).toBe(1)
  })

  it('폰을 숨기면 아무것도 들어가지 않는다', () => {
    const arrived = stepGame(withDadSoon(createGame({ seed: 2, leverage: 25 })))
    const hidden = steps(hidePhone(arrived), DAD_WINDOW_TICKS)

    expect(hidden.dad.state).toBe('hidden')
    expect(hidden.position).toBeNull()
    expect(hidden.stats.dadSlipped).toBe(false)
  })
})

describe('trade-engine 운명의 고용지표', () => {
  it('2분 48초부터는 주문을 받지 않는다', () => {
    const locked = runHiding(
      createGame({ seed: 4, leverage: 25 }),
      ORDER_LOCK_TICK,
    )

    expect(locked.status).toBe('running')
    expect(openPosition(locked, 1)).toBe(locked)
  })

  it('2분 50초에는 포지션이 없어도 쿠루미가 대신 눌러 반드시 결판이 난다', () => {
    const beforeAuto = runHiding(
      createGame({ seed: 4, leverage: 25 }),
      AUTO_ENTRY_TICK - 1,
    )
    expect(beforeAuto.position).toBeNull()

    const auto = stepGame(beforeAuto)
    expect(auto.position).not.toBeNull()
    expect(auto.stats.autoEntered).toBe(true)
    expect(auto.speech.category).toBe('auto')

    const ended = runHiding(auto, FINAL_REPORT_TICK)
    expect(ended.tick).toBe(FINAL_REPORT_TICK)
    expect(ended.endReason).toBe('final')
    expect(['rich', 'liquidated']).toContain(ended.status)
  })

  it('고용지표가 내 편이면 2,000만 엔을 넘겨 개부자, 아니면 잔고 0으로 청산된다', () => {
    /** 첫 틱에 사자·청산을 한 번 눌러 「직접 누른 사람」이 된 뒤, 아빠를 숨기며 결판까지 간다. */
    function playToFinal(seed: number): TradeGame {
      const pressed = closePosition(
        openPosition(createGame({ seed, leverage: 25 }), 1),
      )
      return runHiding(pressed, FINAL_REPORT_TICK)
    }
    const won = playToFinal(firstSeed(25, (game) => game.finalWin))
    const lost = playToFinal(firstSeed(25, (game) => !game.finalWin))

    expect(won.stats.hasPressed).toBe(true)
    expect(won.status).toBe('rich')
    expect(won.cash).toBeGreaterThanOrEqual(TARGET_EQUITY)
    expect(won.finalGap).not.toBeNull()
    expect(lost.status).toBe('liquidated')
    expect(lost.cash).toBe(0)
  })

  it('버튼을 한 번도 안 누른 사람은 고용지표의 운이 따로(더 낮게) 정해진다', () => {
    const lazySeed = firstSeed(
      25,
      (game) => game.finalWin && !game.lazyFinalWin,
    )
    const lazy = runHiding(
      createGame({ seed: lazySeed, leverage: 25 }),
      FINAL_REPORT_TICK,
    )

    expect(lazy.stats.hasPressed).toBe(false)
    expect(lazy.stats.autoEntered).toBe(true)
    expect(lazy.status).toBe('liquidated')
  })
})

describe('trade-engine 무한 모드', () => {
  function endless(seed: number, leverage: Leverage = 25): TradeGame {
    return createGame({ seed, leverage, mode: 'endless' })
  }

  /** 포지션을 들고 평가 잔고를 원하는 값으로 올린 판(아빠는 멀리 보낸다). */
  function endlessWithEquity(equity: number): TradeGame {
    const game = { ...endless(9), cash: equity }
    return { ...openPosition(game, 1), dad: { tick: 1e6, state: 'waiting' } }
  }

  it('2분 48초가 지나도 주문을 받고, 대신 진입·고용지표 없이 3분을 넘겨 판이 이어진다', () => {
    const passed = runHiding(endless(4), FINAL_REPORT_TICK + 60)

    expect(passed.status).toBe('running')
    expect(passed.tick).toBe(FINAL_REPORT_TICK + 60)
    expect(passed.position).toBeNull()
    expect(passed.stats.autoEntered).toBe(false)
    expect(passed.finalGap).toBeNull()
    expect(passed.headline?.id).not.toMatch(/^nfp/)
    expect(openPosition(passed, 1).position).not.toBeNull()
  })

  it('평가 잔고가 2,000만 엔을 넘어도 끝나지 않고 최고 잔고만 올라간다', () => {
    const rich = endlessWithEquity(TARGET_EQUITY - 100_000)
    const passed = stepGame(moved(rich, 0.01))

    expect(equityOf(passed)).toBeGreaterThan(TARGET_EQUITY)
    expect(passed.status).toBe('running')
    expect(passed.position).not.toBeNull()
    expect(passed.stats.peakEquity).toBe(equityOf(passed))
  })

  it('은퇴는 2,000만 엔 이상에서만 받고, 평가 잔고를 확정해 개부자로 판을 끝낸다', () => {
    const under = endlessWithEquity(TARGET_EQUITY - 100_000)
    expect(canRetire(under)).toBe(false)
    expect(retire(under)).toBe(under)

    const over = endlessWithEquity(30_000_000)
    expect(canRetire(over)).toBe(true)
    const retired = retire(over)

    expect(retired.status).toBe('rich')
    expect(retired.endReason).toBe('retire')
    expect(retired.position).toBeNull()
    expect(retired.cash).toBeCloseTo(equityOf(over))
    expect(stepGame(retired)).toBe(retired)
  })

  it('아빠가 와 있는 동안과 3분 승부에서는 은퇴를 받지 않는다', () => {
    const dadHere = stepGame(withDadSoon({ ...endless(2), cash: 30_000_000 }))
    expect(dadHere.dad.state).toBe('active')
    expect(canRetire(dadHere)).toBe(false)

    const classic = {
      ...createGame({ seed: 2, leverage: 25 }),
      cash: 30_000_000,
    }
    expect(canRetire(classic)).toBe(false)
    expect(retire(classic)).toBe(classic)
  })

  it('강제 청산은 그대로다 — 유지율 50% 이하면 판이 끝난다', () => {
    const opened = openPosition(endless(5, 100), 1)
    const ended = stepGame(moved(opened, -0.016))

    expect(ended.status).toBe('liquidated')
    expect(ended.endReason).toBe('lossCut')
  })

  it('속보가 끝없이 이어진다 — 10분이 지나도 새 속보가 뜬다', () => {
    let game = endless(6)
    const seen = new Set<number>()
    while (game.tick < 600 * TICKS_PER_SECOND) {
      game = stepGame(hidePhone(game))
      if (game.status !== 'running')
        throw new Error('아무것도 안 들었는데 끝났다')
      if (game.headline !== null) seen.add(game.headline.tick)
    }

    expect(Math.max(...seen)).toBeGreaterThan(580 * TICKS_PER_SECOND)
    expect(seen.size).toBeGreaterThan(50)
    expect(game.schedule.length).toBeLessThan(40)
  })

  it('아빠는 숨겨도, 못 숨겨도 30~90초 뒤 다시 온다', () => {
    const arrived = stepGame(withDadSoon(endless(2)))
    const hidden = stepGame(hidePhone(arrived))

    expect(hidden.dad.state).toBe('waiting')
    expect(hidden.dad.tick - hidden.tick).toBeGreaterThanOrEqual(
      30 * TICKS_PER_SECOND,
    )
    expect(hidden.dad.tick - hidden.tick).toBeLessThanOrEqual(
      90 * TICKS_PER_SECOND,
    )

    const slipped = steps(arrived, DAD_WINDOW_TICKS)
    expect(slipped.stats.dadSlipped).toBe(true)
    expect(slipped.dad.state).toBe('waiting')
    expect(slipped.dad.tick).toBeGreaterThan(slipped.tick)
  })

  it('같은 시드면 3분을 넘겨도 똑같이 흐르고, 아빠를 언제 숨겼는지는 시장을 바꾸지 않는다', () => {
    const run = (hideAfter: number) => {
      let game = stepGame(withDadSoon(endless(42)))
      game = steps(game, hideAfter)
      game = hidePhone(game)
      while (game.tick < 400 * TICKS_PER_SECOND) {
        game = stepGame({ ...game, dad: { tick: 1e6, state: 'waiting' } })
      }
      return game.logPrice
    }

    expect(run(1)).toBe(run(1))
    expect(run(1)).toBe(run(7))
  })

  it('2,000만 엔을 넘기면 쿠루미의 감이 사라진다 — 힌트 없는 속보가 포지션 쪽으로 기울지 않는다', () => {
    /** 한 판의 시장을 그대로 두고 힌트 없는 큰 튐이 포지션(사자) 쪽으로 간 몫을 잰다. */
    function favorableShare(cash: number): number {
      let favorable = 0
      let total = 0
      for (let seed = 1; seed <= 60; seed += 1) {
        let game: TradeGame = { ...endless(seed, 25), cash }
        game = {
          ...openPosition(game, 1),
          dad: { tick: 1e9, state: 'waiting' },
        }
        while (game.tick < 170 * TICKS_PER_SECOND) {
          // 잔고가 흔들리지 않게 평단가를 현재가로 맞춰 둔다.
          const position = game.position
          if (position === null) throw new Error('포지션이 없다')
          const before = game.shock?.tick
          game = stepGame({
            ...game,
            position: { ...position, logAverage: game.logPrice },
          })
          if (game.status !== 'running') break
          const shock = game.shock
          const hinted = game.schedule.some(
            (item) =>
              item.tick === (shock?.tick ?? 0) - 6 && item.direction !== 0,
          )
          if (shock !== null && shock.tick !== before && !hinted) {
            total += 1
            if (shock.direction === 1) favorable += 1
          }
        }
      }
      return favorable / total
    }

    expect(favorableShare(SEED_CASH)).toBeGreaterThan(0.65)
    expect(Math.abs(favorableShare(TARGET_EQUITY * 2) - 0.5)).toBeLessThan(0.1)
  })

  it('보통 사람은 열에 한 번쯤 2,000만 엔에 닿고, 1억 엔은 그보다 드물고, 3분 안에 끝나지 않는 판도 있다', () => {
    /** 쉬다가 아무 쪽이나 들어가고, ±50%면 닫고, 아빠가 오면 숨긴다. 은퇴는 하지 않는다. */
    function playCasual(seed: number, leverage: Leverage): TradeGame {
      let game = endless(seed, leverage)
      let decide = seed
      while (game.status === 'running' && game.tick < 1800 * TICKS_PER_SECOND) {
        game = hidePhone(game)
        decide = (Math.imul(decide, 1103515245) + 12345) | 0
        const coin = ((decide >>> 8) & 0xff) / 256
        if (game.position === null) {
          if (game.tick % 15 === 5)
            game = openPosition(game, coin < 0.5 ? 1 : -1)
        } else {
          const change = equityOf(game) / game.position.entryEquity - 1
          if (change >= 0.5 || change <= -0.5) game = closePosition(game)
        }
        game = stepGame(game)
      }
      return game
    }
    const all = LEVERAGES.flatMap((leverage) =>
      Array.from({ length: 300 }, (_, index) =>
        playCasual(index * 7919 + 1, leverage),
      ),
    )
    const share = (predicate: (game: TradeGame) => boolean) =>
      all.filter(predicate).length / all.length
    const rich = share((game) => game.stats.peakEquity >= TARGET_EQUITY)
    const oku = share((game) => game.stats.peakEquity >= 100_000_000)

    expect(rich).toBeGreaterThan(0.03)
    expect(rich).toBeLessThan(0.2)
    expect(oku).toBeLessThan(rich / 2)
    expect(share((game) => game.tick > FINAL_REPORT_TICK)).toBeGreaterThan(0.1)
  }, 30_000)
})

describe('trade-engine 승률 감각', () => {
  /** 보통 사람 흉내 — 쉬다가 아무 쪽이나 들어가고, ±50%면 닫고, 아빠가 오면 숨긴다. */
  function playCasual(seed: number, leverage: Leverage): TradeGame {
    let game = createGame({ seed, leverage })
    let decide = seed
    while (game.status === 'running') {
      game = hidePhone(game)
      decide = (Math.imul(decide, 1103515245) + 12345) | 0
      const coin = ((decide >>> 8) & 0xff) / 256
      if (game.position === null) {
        if (game.tick % 15 === 5) game = openPosition(game, coin < 0.5 ? 1 : -1)
      } else {
        const change = equityOf(game) / game.position.entryEquity - 1
        if (change >= 0.5 || change <= -0.5) game = closePosition(game)
      }
      game = stepGame(game)
    }
    return game
  }

  it('1000배는 대개 30초 안팎에 끝나고 25배는 1분을 넘기며, 3분 안에 모두 끝나고 청산이 개부자보다 많다', () => {
    const median = (values: number[]) =>
      [...values].sort((a, b) => a - b)[Math.floor(values.length / 2)]
    const results = LEVERAGES.map((leverage) =>
      Array.from({ length: 120 }, (_, index) =>
        playCasual(index * 7919 + 1, leverage),
      ),
    )
    const seconds = results.map((games) =>
      games.map((game) => game.tick / TICKS_PER_SECOND),
    )
    const all = results.flat()
    const richShare =
      all.filter((game) => game.status === 'rich').length / all.length

    expect(median(seconds[2])).toBeLessThanOrEqual(40)
    expect(median(seconds[0])).toBeGreaterThanOrEqual(60)
    expect(Math.max(...seconds.flat())).toBeLessThanOrEqual(170)
    expect(richShare).toBeGreaterThan(0.15)
    expect(richShare).toBeLessThan(0.5)
  })
})
