import { describe, expect, it } from 'vitest'
import { NEWS } from './trade-content'
import {
  STOP_LOSS_FLOOR,
  TRADE_CHARACTER_PROFILES,
  TRADE_CHARACTERS,
  type TradeCharacter,
} from './trade-characters'
import {
  closePosition,
  createGame,
  DAD_WINDOW_TICKS,
  equityOf,
  FINAL_REPORT_TICK,
  hidePhone,
  ORDER_LOCK_TICK,
  marginLevelOf,
  openPosition,
  priceOf,
  profileOf,
  startCashOf,
  stepGame,
  targetOf,
  TICKS_PER_SECOND,
  type Leverage,
  type TradeGame,
} from './trade-engine'

function steps(game: TradeGame, count: number): TradeGame {
  let next = game
  for (let index = 0; index < count; index += 1) next = stepGame(next)
  return next
}

/** 끼어들기가 오면 바로 숨기며 `tick`까지(또는 판이 끝날 때까지) 민다. */
function runHiding(game: TradeGame, tick: number): TradeGame {
  let next = game
  while (next.status === 'running' && next.tick < tick) {
    next = stepGame(hidePhone(next))
  }
  return next
}

/** 가격(로그)을 `move`만큼 옮긴다 — 다음 틱의 흔들림보다 훨씬 크게 준다. */
function moved(game: TradeGame, move: number): TradeGame {
  return { ...game, logPrice: game.logPrice + move }
}

/** 시드 1~`count`의 판 — 그 인물의 첫 레버리지로. */
function gamesOf(character: TradeCharacter, count: number): TradeGame[] {
  const leverage = TRADE_CHARACTER_PROFILES[character].leverages[0]
  return Array.from({ length: count }, (_, index) =>
    createGame({ seed: index + 1, leverage, character }),
  )
}

const HINT_IDS = new Set<string>(
  NEWS.filter((news) => news.bias !== 0).map((news) => news.id),
)

describe('trade-characters 인물 표', () => {
  it.each(TRADE_CHARACTERS)(
    '%s는 표의 시드로 시작하고, 시작가는 표의 범위 안이며, 목표는 시드보다 크다',
    (character) => {
      const profile = TRADE_CHARACTER_PROFILES[character]
      for (const leverage of profile.leverages) {
        const game = createGame({ seed: 7, leverage, character })

        expect(game.character).toBe(character)
        expect(game.cash).toBe(profile.startCash)
        expect(game.stats.peakEquity).toBe(profile.startCash)
        expect(startCashOf(game)).toBe(profile.startCash)
        expect(targetOf(game)).toBe(profile.target)
        expect(profileOf(game)).toBe(profile)
        expect(priceOf(game)).toBeGreaterThanOrEqual(profile.priceRange[0])
        expect(priceOf(game)).toBeLessThan(profile.priceRange[1])
      }
      expect(profile.target).toBeGreaterThan(profile.startCash)
    },
  )

  it('인물 표의 숫자는 기획대로다 — 인물은 넷이고, 메부키 500배·야스코 25배 고정', () => {
    expect(TRADE_CHARACTERS).toStrictEqual([
      'kurumi',
      'mochiko',
      'mebuki',
      'yasuko',
    ])
    expect(TRADE_CHARACTER_PROFILES.kurumi.leverages).toStrictEqual([
      25, 100, 1000,
    ])
    expect(TRADE_CHARACTER_PROFILES.mochiko.leverages).toStrictEqual([
      25, 100, 1000,
    ])
    expect(TRADE_CHARACTER_PROFILES.mebuki.leverages).toStrictEqual([500])
    expect(TRADE_CHARACTER_PROFILES.yasuko.leverages).toStrictEqual([25])
    expect(TRADE_CHARACTER_PROFILES.mochiko.target).toBe(100_000_000)
    expect(TRADE_CHARACTER_PROFILES.yasuko).toMatchObject({
      pair: 'eurusd',
      priceDigits: 5,
    })
  })
})

describe('trade-characters 쿠루미 회귀', () => {
  it('인물을 넘기지 않으면 쿠루미 판이고, 쿠루미를 넘긴 판과 끝까지 똑같이 흐른다', () => {
    const implicit = steps(createGame({ seed: 42, leverage: 100 }), 400)
    const explicit = steps(
      createGame({ seed: 42, leverage: 100, character: 'kurumi' }),
      400,
    )

    expect(implicit.character).toBe('kurumi')
    expect(explicit).toStrictEqual(implicit)
    expect(implicit.schedule.every((news) => news.call === undefined)).toBe(
      true,
    )
  })

  it.each([
    ['classic', 1000, 42, 'liquidated', 850, 4.64799767749728],
    ['classic', 25, 777, 'rich', 850, 5.199333778113553],
    ['endless', 100, 777, 'running', 2000, 4.7160313465138115],
  ] as const)(
    '쿠루미 판은 인물 고르기 전 엔진과 같은 시장이다(%s %d배 시드 %d 지문)',
    (mode, leverage, seed, status, tick, logPrice) => {
      // 지문은 인물 고르기 전 엔진으로 같은 동작(사자로 들어가 숨기기만)을 돌려 적어 둔 값이다.
      let game = openPosition(createGame({ seed, leverage, mode }), 1)
      game = runHiding(game, 2000)

      expect(game.status).toBe(status)
      expect(game.tick).toBe(tick)
      expect(game.logPrice).toBeCloseTo(logPrice, 10)
    },
  )
})

describe('trade-characters 500배', () => {
  it('메부키 500배는 잔고 × 500의 절반으로 진입하고, 3분 승부는 2분 50초 안에 끝난다', () => {
    const opened = openPosition(
      createGame({ seed: 3, leverage: 500, character: 'mebuki' }),
      1,
    )
    expect(opened.position?.notional).toBe(
      TRADE_CHARACTER_PROFILES.mebuki.startCash * 500 * 0.5,
    )
    expect(marginLevelOf(opened)).toBeCloseTo(2)

    for (let seed = 1; seed <= 20; seed += 1) {
      const ended = runHiding(
        openPosition(
          createGame({ seed, leverage: 500, character: 'mebuki' }),
          1,
        ),
        FINAL_REPORT_TICK + 10,
      )
      expect(ended.status).not.toBe('running')
      expect(ended.tick).toBeLessThanOrEqual(FINAL_REPORT_TICK)
    }
  })
})

describe('trade-characters 메부키 역지표', () => {
  it('힌트 없는 속보·대형 속보마다 메부키가 방향을 외치고, 힌트 있는 속보에는 외치지 않는다', () => {
    for (const game of gamesOf('mebuki', 20)) {
      for (const news of game.schedule) {
        if (HINT_IDS.has(news.id)) {
          expect(news.call).toBeUndefined()
        } else {
          expect(news.call).toBeDefined()
          expect(news.direction).not.toBe(0)
        }
      }
    }
  })

  it('외친 반대로 튀는 판이 80% 안팎이다(역지표)', () => {
    let opposite = 0
    let total = 0
    for (const game of gamesOf('mebuki', 400)) {
      for (const news of game.schedule) {
        if (news.call === undefined) continue
        total += 1
        if (news.direction === -news.call) opposite += 1
      }
    }

    expect(total).toBeGreaterThan(1000)
    expect(opposite / total).toBeGreaterThan(0.76)
    expect(opposite / total).toBeLessThan(0.84)
  })

  it('외친 속보가 뜨면 머리기사에 외친 쪽이 붙고 메부키 외침 대사가 나온다', () => {
    const game = createGame({ seed: 5, leverage: 500, character: 'mebuki' })
    const news = game.schedule.find((item) => item.call !== undefined)
    if (news === undefined) throw new Error('외친 속보가 없다')
    const shown = runHiding(game, news.tick)

    expect(shown.headline).toStrictEqual({
      id: news.id,
      tick: news.tick,
      call: news.call,
    })
    expect(shown.speech.category).toBe(
      news.call === 1 ? 'prophecyUp' : 'prophecyDown',
    )
  })

  it('외침과 튀는 쪽은 시드로 정해져 버튼이 바꾸지 못한다 — 사자·팔자 어느 쪽을 들어도 같은 쪽으로 튄다', () => {
    let checked = 0
    for (const game of gamesOf('mebuki', 100)) {
      const news = game.schedule.find((item) => item.call !== undefined)
      if (news === undefined) continue
      // 속보가 뜨는 틱에 들어가 1.2초 뒤 튀는 순간을 본다.
      const shown = runHiding(game, news.tick)
      const jumpTick = news.tick + 6
      const long = runHiding(openPosition(shown, 1), jumpTick)
      const short = runHiding(openPosition(shown, -1), jumpTick)
      if (long.status !== 'running' || short.status !== 'running') continue

      expect(long.shock).toStrictEqual({
        tick: jumpTick,
        direction: news.direction,
      })
      expect(short.shock).toStrictEqual(long.shock)
      checked += 1
    }
    expect(checked).toBeGreaterThan(10)
  })
})

describe('trade-characters 야스코 칼손절', () => {
  /** 끼어들기를 못 숨겨 손이 미끄러져 사자로 들어간 판 — 버튼은 한 번도 안 눌렀다. */
  function slippedIn(character: TradeCharacter): TradeGame {
    const game = createGame({ seed: 2, leverage: 25, character })
    return steps(
      { ...game, dad: { tick: 1, state: 'waiting' } },
      1 + DAD_WINDOW_TICKS,
    )
  }

  it('평가 잔고가 진입 때의 80% 아래로 떨어지면 강제 청산 전에 자동 청산하고, 직접 누른 거래로 치지 않는다', () => {
    const opened = slippedIn('yasuko')
    expect(opened.stats.hasPressed).toBe(false)
    expect(opened.position).not.toBeNull()
    // 25배 진입은 가격이 1% 내리면 평가 잔고가 12.5% 빠진다 — 2% 내리면 75%대(유지율 150%대).
    const cut = stepGame(moved(opened, -0.02))

    expect(cut.status).toBe('running')
    expect(cut.position).toBeNull()
    expect(cut.cash).toBeGreaterThan(0)
    expect(cut.cash).toBeLessThan(opened.position?.entryEquity ?? 0)
    expect(cut.speech.category).toBe('autoCut')
    expect(cut.stats.autoCuts).toBe(1)
    expect(cut.stats.hasPressed).toBe(false)
  })

  it('80% 위에서는 손대지 않고, 다른 인물은 같은 낙폭에도 포지션이 남는다', () => {
    const yasuko = stepGame(moved(slippedIn('yasuko'), -0.01))
    expect(yasuko.position).not.toBeNull()
    expect(yasuko.stats.autoCuts).toBe(0)

    const kurumi = stepGame(moved(slippedIn('kurumi'), -0.02))
    expect(kurumi.position).not.toBeNull()
    expect(kurumi.stats.autoCuts).toBe(0)
  })

  it('직접 청산은 자동 청산으로 세지 않는다', () => {
    const opened = openPosition(
      createGame({ seed: 4, leverage: 25, character: 'yasuko' }),
      -1,
    )
    const closed = closePosition(moved(opened, -0.01))

    expect(closed.speech.category).toBe('takeProfit')
    expect(closed.stats.autoCuts).toBe(0)
  })

  it('주문 마감(2:48) 뒤에는 칼손절이 없어 포지션이 고용지표까지 남고, 3분 승부는 반드시 결판이 난다', () => {
    const locked = runHiding(
      createGame({ seed: 4, leverage: 25, character: 'yasuko' }),
      ORDER_LOCK_TICK,
    )
    const held = {
      ...locked,
      position: {
        direction: 1 as const,
        notional: locked.cash * 25 * 0.5,
        logAverage: locked.logPrice,
        entryEquity: locked.cash,
        averages: 0,
      },
    }
    const dropped = stepGame(moved(held, -0.02))
    expect(dropped.position).not.toBeNull()
    expect(dropped.stats.autoCuts).toBe(0)

    for (let seed = 1; seed <= 30; seed += 1) {
      const ended = runHiding(
        openPosition(
          createGame({ seed, leverage: 25, character: 'yasuko' }),
          1,
        ),
        FINAL_REPORT_TICK + 10,
      )
      expect(ended.status).not.toBe('running')
    }
  })

  it('잔고가 시드의 5% 바닥 아래면 칼손절이 꺼져 자르지 않고, 포지션은 보통 강제 청산(유지율 50%)으로 끝난다', () => {
    const opened = slippedIn('yasuko')
    const position = opened.position
    if (position === null) throw new Error('포지션이 없다')
    // 시드의 4%만 남은 채 같은 크기(잔고 × 25 × 절반)로 들어간 판.
    const broke = startCashOf(opened) * 0.04
    const poor = {
      ...opened,
      cash: broke,
      position: { ...position, notional: broke * 12.5, entryEquity: broke },
    }

    const dropped = stepGame(moved(poor, -0.02))
    expect(dropped.status).toBe('running')
    expect(dropped.position).not.toBeNull()
    expect(dropped.stats.autoCuts).toBe(0)

    const ended = stepGame(moved(dropped, -0.05))
    expect(ended.status).toBe('liquidated')
    expect(ended.endReason).toBe('lossCut')
  })

  it('무한 모드에서 늘 포지션을 든 판은 시장이 계속 거꾸로 가도 칼손절로 잔고가 끝없이 줄지 않고 20초 안에 강제 청산으로 끝난다', () => {
    let game = createGame({
      seed: 4,
      leverage: 25,
      mode: 'endless',
      character: 'yasuko',
    })
    const floor = startCashOf(game) * STOP_LOSS_FLOOR
    // 틱마다 가격이 2%씩 포지션 반대로 간다 — 평가 잔고가 틱마다 25%씩 빠져 칼손절이 매번 걸린다.
    while (game.status === 'running' && game.tick < 20 * TICKS_PER_SECOND) {
      if (game.position === null) game = openPosition(game, 1)
      game = stepGame(hidePhone(moved(game, -0.02)))
    }

    expect(game.status).toBe('liquidated')
    expect(game.endReason).toBe('lossCut')
    expect(game.stats.autoCuts).toBeGreaterThan(5)
    expect(game.cash).toBeLessThan(floor)
  })

  it('무한 모드에서 늘 포지션을 든 보통 판들도 칼손절로 잔고가 시드의 5% 아래에 머물지 않는다 — 줄어든 판은 20분 안에 끝난다', () => {
    const maxTicks = 20 * 60 * TICKS_PER_SECOND
    let ended = 0
    for (let seed = 1; seed <= 40; seed += 1) {
      let game = createGame({
        seed,
        leverage: 25,
        mode: 'endless',
        character: 'yasuko',
      })
      const floor = startCashOf(game) * STOP_LOSS_FLOOR
      while (game.status === 'running' && game.tick < maxTicks) {
        if (game.position === null) {
          game = openPosition(game, seed % 2 === 0 ? 1 : -1)
        }
        game = stepGame(hidePhone(game))
      }
      if (game.status === 'running') {
        expect(game.cash).toBeGreaterThanOrEqual(floor)
      } else {
        ended += 1
      }
    }

    expect(ended).toBeGreaterThan(0)
  })

  it('야스코는 고용지표 운이 낮다 — 직접 누른 사람도 이기는 판이 35% 안팎이다', () => {
    const wins = gamesOf('yasuko', 2000).filter((game) => game.finalWin).length

    expect(TRADE_CHARACTER_PROFILES.yasuko.finalWinOdds).toBeLessThan(
      TRADE_CHARACTER_PROFILES.kurumi.finalWinOdds,
    )
    expect(wins / 2000).toBeGreaterThan(0.31)
    expect(wins / 2000).toBeLessThan(0.39)
  })
})

describe('trade-characters 끼어들기', () => {
  it('모든 인물에 끼어들기가 온다', () => {
    for (const character of TRADE_CHARACTERS) {
      const game = createGame({
        seed: 11,
        leverage: TRADE_CHARACTER_PROFILES[character].leverages[0],
        character,
      })
      expect(Number.isFinite(game.dad.tick)).toBe(true)
    }
  })
})

describe('trade-characters 모치코 변동성 러버', () => {
  /** 보통 속보(대형·모치코 전화 빼고)의 평균 튐 크기. */
  function averageJump(character: TradeCharacter, leverage: Leverage): number {
    const sizes = Array.from({ length: 300 }, (_, index) =>
      createGame({ seed: index + 1, leverage, character }),
    ).flatMap((game) =>
      game.schedule
        .filter((news) => news.id !== 'rocket' && news.id !== 'mochikoCall')
        .map((news) => news.size),
    )
    return sizes.reduce((sum, size) => sum + size, 0) / sizes.length
  }

  it('속보 한 벌에 대형 속보가 두 번 뜬다(쿠루미는 한 번)', () => {
    for (const leverage of [25, 100, 1000] as const) {
      for (let seed = 1; seed <= 30; seed += 1) {
        const rockets = (character: TradeCharacter) =>
          createGame({ seed, leverage, character }).schedule.filter(
            (news) => news.id === 'rocket',
          ).length
        expect(rockets('mochiko')).toBe(2)
        expect(rockets('kurumi')).toBe(1)
      }
    }
  })

  it('대형 속보는 쿠루미의 감 없이 일정을 짤 때 반반으로 쪽이 정해진다', () => {
    const rockets = gamesOf('mochiko', 400).flatMap((game) =>
      game.schedule.filter((news) => news.id === 'rocket'),
    )
    const ups = rockets.filter((news) => news.direction === 1).length

    expect(rockets.every((news) => news.direction !== 0)).toBe(true)
    expect(ups / rockets.length).toBeGreaterThan(0.44)
    expect(ups / rockets.length).toBeLessThan(0.56)
    expect(
      gamesOf('kurumi', 20).every((game) =>
        game.schedule.some(
          (news) => news.id === 'rocket' && news.direction === 0,
        ),
      ),
    ).toBe(true)
  })

  it('속보가 쿠루미 판보다 1.5배쯤 크게 튄다', () => {
    const ratio = averageJump('mochiko', 100) / averageJump('kurumi', 100)

    expect(ratio).toBeGreaterThan(1.4)
    expect(ratio).toBeLessThan(1.6)
  })
})

describe('trade-characters 인물별 목표', () => {
  it('모치코 3분 승부는 1억 엔에 닿아야 개부자로 끝나고, 2,000만 엔으로는 끝나지 않는다', () => {
    const base = createGame({ seed: 9, leverage: 25, character: 'mochiko' })
    const near = { ...base, cash: 30_000_000 }
    const passed = stepGame(moved(openPosition(near, 1), 0.01))
    expect(equityOf(passed)).toBeGreaterThan(20_000_000)
    expect(passed.status).toBe('running')

    const rich = stepGame(
      moved(openPosition({ ...base, cash: 95_000_000 }, 1), 0.01),
    )
    expect(rich.status).toBe('rich')
    expect(rich.cash).toBeGreaterThanOrEqual(100_000_000)
  })

  it('고용지표에 이기면 그 인물의 개부자 기준 이상으로 끝난다', () => {
    for (let seed = 1; seed <= 40; seed += 1) {
      const game = createGame({ seed, leverage: 25, character: 'mochiko' })
      if (!game.finalWin) continue
      // 직접 누른 사람이 되도록 들어갔다 나온 뒤, 아무것도 안 들고 대신 진입·고용지표까지 간다.
      const ended = runHiding(
        closePosition(openPosition(game, 1)),
        FINAL_REPORT_TICK,
      )
      expect(ended.status).toBe('rich')
      expect(ended.cash).toBeGreaterThanOrEqual(100_000_000)
      return
    }
    throw new Error('고용지표에 이기는 시드가 없다')
  })
})
