import { describe, expect, it } from 'vitest'
import {
  ALL_LEVERAGES,
  TRADE_CHARACTER_PROFILES,
  TRADE_CHARACTERS,
  type TradeCharacter,
} from './trade-characters'
import {
  canRetire,
  closePosition,
  createGame,
  equityOf,
  hidePhone,
  openPosition,
  retire,
  SEED_CASH,
  stepGame,
  TARGET_EQUITY,
  TICKS_PER_SECOND,
  TRADE_MODES,
  type TradeGame,
} from './trade-engine'
import {
  decideTitle,
  decodeRecord,
  encodeRecord,
  ENDLESS_TIERS,
  endlessTierOf,
  recordOf,
  resultKeyOf,
  TRADE_TITLES,
  tradeSearchSchema,
  type TradeRecord,
} from './trade-result'

/** 끝난 판을 흉내 낸다 — 칭호 판정에 쓰는 값만 바꾼다. */
function ended(overrides: {
  status: 'liquidated' | 'rich'
  seconds: number
  leverage?: 25 | 100 | 1000
  endReason?: TradeGame['endReason']
  stats?: Partial<TradeGame['stats']>
}): TradeGame {
  const base = createGame({ seed: 1, leverage: overrides.leverage ?? 100 })
  return {
    ...base,
    status: overrides.status,
    tick: overrides.seconds * TICKS_PER_SECOND,
    endReason:
      overrides.endReason ??
      (overrides.status === 'rich' ? 'target' : 'lossCut'),
    stats: {
      ...base.stats,
      peakEquity: overrides.status === 'rich' ? TARGET_EQUITY : SEED_CASH,
      ...overrides.stats,
    },
  }
}

describe('trade-result 칭호', () => {
  it('청산 칭호는 10초 안 → 아빠 → 물타기 3번 → 고용지표 → 1000배 → 두 배 갔다 옴 → 기부 순으로 먼저 맞는 하나다', () => {
    expect(
      decideTitle(
        ended({
          status: 'liquidated',
          seconds: 8,
          stats: { dadSlipped: true },
        }),
      ),
    ).toBe('speedrun')
    expect(
      decideTitle(
        ended({
          status: 'liquidated',
          seconds: 30,
          stats: { dadSlipped: true, averages: 5 },
        }),
      ),
    ).toBe('busted')
    expect(
      decideTitle(
        ended({ status: 'liquidated', seconds: 30, stats: { averages: 3 } }),
      ),
    ).toBe('averager')
    expect(
      decideTitle(
        ended({
          status: 'liquidated',
          seconds: 170,
          endReason: 'final',
          leverage: 1000,
        }),
      ),
    ).toBe('nfpVictim')
    expect(
      decideTitle(ended({ status: 'liquidated', seconds: 30, leverage: 1000 })),
    ).toBe('righteous')
    expect(
      decideTitle(
        ended({
          status: 'liquidated',
          seconds: 30,
          stats: { peakEquity: SEED_CASH * 2 },
        }),
      ),
    ).toBe('rollercoaster')
    expect(decideTitle(ended({ status: 'liquidated', seconds: 30 }))).toBe(
      'donor',
    )
  })

  it('개부자 칭호는 쿠루미 대신 진입 → 고용지표 → 1분 안 → 물타기 3번 → 회수 완료 순이다', () => {
    expect(
      decideTitle(
        ended({
          status: 'rich',
          seconds: 170,
          endReason: 'final',
          stats: { autoEntered: true },
        }),
      ),
    ).toBe('kurumiCarry')
    expect(
      decideTitle(ended({ status: 'rich', seconds: 170, endReason: 'final' })),
    ).toBe('nfpGod')
    expect(
      decideTitle(
        ended({ status: 'rich', seconds: 42, stats: { averages: 4 } }),
      ),
    ).toBe('audGod')
    expect(
      decideTitle(
        ended({ status: 'rich', seconds: 90, stats: { averages: 3 } }),
      ),
    ).toBe('miracle')
    expect(decideTitle(ended({ status: 'rich', seconds: 90 }))).toBe(
      'recovered',
    )
  })

  it('도는 판에는 기록이 없고, 끝난 판은 버틴 시간을 초로 내림해 적는다', () => {
    expect(recordOf(createGame({ seed: 1, leverage: 25 }))).toBeNull()
    expect(
      recordOf({ ...ended({ status: 'liquidated', seconds: 0 }), tick: 47 }),
    ).toMatchObject({ outcome: 'liquidated', seconds: 9, title: 'speedrun' })
  })
})

describe('trade-result 무한 모드 칭호', () => {
  function endless(
    status: 'liquidated' | 'rich',
    peakEquity: number,
    seconds = 300,
  ): TradeGame {
    return {
      ...createGame({ seed: 1, leverage: 100, mode: 'endless' }),
      status,
      tick: seconds * TICKS_PER_SECOND,
      endReason: status === 'rich' ? 'retire' : 'lossCut',
      stats: { ...createGame({ seed: 1, leverage: 100 }).stats, peakEquity },
    }
  }

  it.each(ENDLESS_TIERS.map((tier) => [tier.title, tier.min] as const))(
    '은퇴 칭호는 최고 잔고 등급으로 정한다 — %s는 %d엔부터',
    (title, min) => {
      expect(decideTitle(endless('rich', min))).toBe(title)
      expect(endlessTierOf(min)).toBe(title)
    },
  )

  it('등급 경계 바로 아래는 한 등급 낮고, 2,000만 엔 아래에는 등급이 없다', () => {
    expect(decideTitle(endless('rich', 99_999_999))).toBe('earlyRetire')
    expect(endlessTierOf(TARGET_EQUITY - 1)).toBeNull()
  })

  it('강제 청산은 최고 잔고가 100억 엔이면 이카로스, 2,000만 엔이면 은퇴를 놓친 개부자, 그 아래면 3분 승부와 같은 칭호다', () => {
    expect(decideTitle(endless('liquidated', 10_000_000_000))).toBe('icarus')
    expect(decideTitle(endless('liquidated', 9_999_999_999))).toBe('greedy')
    expect(decideTitle(endless('liquidated', TARGET_EQUITY))).toBe('greedy')
    expect(decideTitle(endless('liquidated', TARGET_EQUITY - 1))).toBe(
      'rollercoaster',
    )
    expect(decideTitle(endless('liquidated', SEED_CASH, 5))).toBe('speedrun')
  })

  it('기록에 모드가 남고, 은퇴 문구는 무한 모드의 개부자에만 쓴다', () => {
    const retired = recordOf(endless('rich', 3_400_000_000))

    expect(retired).toMatchObject({ mode: 'endless', outcome: 'rich' })
    expect(resultKeyOf(retired as TradeRecord)).toBe('retire')
    expect(resultKeyOf({ ...(retired as TradeRecord), mode: 'classic' })).toBe(
      'rich',
    )
    expect(
      resultKeyOf(recordOf(endless('liquidated', SEED_CASH)) as TradeRecord),
    ).toBe('liquidated')
  })

  it('잔고가 안전한 정수를 넘어도 기록은 읽을 수 있는 공유 값으로 남는다', () => {
    const record = recordOf(endless('rich', 1e22)) as TradeRecord

    expect(record.peak).toBe(Number.MAX_SAFE_INTEGER)
    expect(decodeRecord(encodeRecord(record))).toMatchObject({
      title: 'yenItself',
      peak: Number.MAX_SAFE_INTEGER,
    })
  })
})

describe('trade-result 공유 주소', () => {
  const record: TradeRecord = {
    character: 'kurumi',
    mode: 'classic',
    outcome: 'rich',
    leverage: 1000,
    seconds: 27,
    peak: 21_345_678,
    title: 'audGod',
  }

  it('결과·레버리지·시간·최고 잔고·칭호를 점으로 이어 싣고 그대로 다시 읽는다', () => {
    expect(encodeRecord(record)).toBe('r.1000.27.21345678.audGod')
    expect(decodeRecord(encodeRecord(record))).toStrictEqual(record)
    expect(decodeRecord('l.25.170.0.nfpVictim')).toStrictEqual({
      character: 'kurumi',
      mode: 'classic',
      outcome: 'liquidated',
      leverage: 25,
      seconds: 170,
      peak: 0,
      title: 'nfpVictim',
    })
  })

  it('무한 모드는 결과 기호 앞에 e를 붙여 싣고 3분 넘는 시간·100억 엔 넘는 잔고도 그대로 다시 읽는다', () => {
    const endless: TradeRecord = {
      character: 'kurumi',
      mode: 'endless',
      outcome: 'rich',
      leverage: 25,
      seconds: 5120,
      peak: 34_000_000_000,
      title: 'audWhale',
    }
    const code = encodeRecord(endless)

    expect(code).toBe('er.25.5120.34000000000.audWhale')
    expect(code).toMatch(/^[A-Za-z0-9.]{1,64}$/)
    expect(decodeRecord(code)).toStrictEqual(endless)
    expect(decodeRecord('el.1000.900.25000000000.icarus')).toMatchObject({
      mode: 'endless',
      outcome: 'liquidated',
      title: 'icarus',
    })
    expect(decodeRecord('el.100.12.300000.donor')).toMatchObject({
      mode: 'endless',
      title: 'donor',
    })
  })

  it.each([
    ['칸 수가 다름', 'r.1000.27.21345678'],
    ['결과 기호가 아님', 'x.1000.27.21345678.audGod'],
    ['없는 레버리지', 'r.50.27.21345678.audGod'],
    ['3분 넘는 시간', 'l.25.999.300000.donor'],
    ['지수 표기 숫자', 'l.25.30.3e5.donor'],
    ['앞에 0이 붙은 숫자', 'l.025.30.300000.donor'],
    ['음수', 'l.25.-1.300000.donor'],
    ['개부자에 청산 칭호', 'r.1000.27.21345678.speedrun'],
    ['청산에 개부자 칭호', 'l.1000.27.21345678.audGod'],
    ['개부자인데 2,000만 엔 미만', 'r.1000.27.19999999.audGod'],
    ['없는 칭호', 'l.25.30.300000.mother'],
    ['3분 승부에 은퇴 등급', 'r.25.30.34000000000.audWhale'],
    ['3분 승부에 100억 엔 초과', 'r.25.30.34000000000.recovered'],
    ['무한 모드에 3분 승부 개부자 칭호', 'er.25.30.34000000000.recovered'],
    ['무한 모드에 고용지표 칭호', 'el.25.30.300000.nfpVictim'],
    ['은퇴에 청산 칭호', 'er.25.30.34000000000.icarus'],
    ['청산에 은퇴 등급', 'el.25.30.34000000000.audWhale'],
    ['등급에 못 미치는 최고 잔고', 'er.25.30.20000000.audWhale'],
    ['청산 칭호에 못 미치는 최고 잔고', 'el.25.30.300000.greedy'],
    ['안전한 정수를 넘는 잔고', 'er.25.30.9007199254740993.yenItself'],
    ['없는 결과 기호', 'ee.25.30.300000.donor'],
  ])('깨진 공유 값(%s)은 읽지 않는다', (_case, value) => {
    expect(decodeRecord(value)).toBeNull()
    expect(tradeSearchSchema.parse({ r: value })).toStrictEqual({
      r: undefined,
    })
  })

  it('쿼리가 문자열이 아니어도 오류 없이 없는 것으로 떨어진다', () => {
    expect(tradeSearchSchema.parse({ r: 12 })).toStrictEqual({ r: undefined })
    expect(tradeSearchSchema.parse({}).r).toBeUndefined()
  })
})

describe('trade-result 인물', () => {
  /** 그 인물의 끝난 판 — 칭호 판정에 쓰는 값만 바꾼다. */
  function endedAs(
    character: TradeCharacter,
    overrides: {
      status: 'liquidated' | 'rich'
      mode?: 'classic' | 'endless'
      seconds?: number
      endReason?: TradeGame['endReason']
      stats?: Partial<TradeGame['stats']>
    },
  ): TradeGame {
    const profile = TRADE_CHARACTER_PROFILES[character]
    const base = createGame({
      seed: 1,
      leverage: profile.leverages[0],
      mode: overrides.mode ?? 'classic',
      character,
    })
    return {
      ...base,
      status: overrides.status,
      tick: (overrides.seconds ?? 30) * TICKS_PER_SECOND,
      endReason:
        overrides.endReason ??
        (overrides.status === 'rich'
          ? overrides.mode === 'endless'
            ? 'retire'
            : 'target'
          : 'lossCut'),
      stats: {
        ...base.stats,
        peakEquity:
          overrides.status === 'rich' ? profile.target : profile.startCash,
        ...overrides.stats,
      },
    }
  }

  it('다른 인물은 쿠루미와 같은 칭호 규칙이되, 욕심쟁이·롤러코스터 기준은 그 인물의 목표·시드다', () => {
    const mochiko = TRADE_CHARACTER_PROFILES.mochiko
    expect(
      decideTitle(
        endedAs('mochiko', {
          status: 'liquidated',
          mode: 'endless',
          stats: { peakEquity: mochiko.target - 1 },
        }),
      ),
    ).toBe('rollercoaster')
    expect(
      decideTitle(
        endedAs('mochiko', {
          status: 'liquidated',
          mode: 'endless',
          stats: { peakEquity: mochiko.target },
        }),
      ),
    ).toBe('greedy')
    expect(
      decideTitle(
        endedAs('mochiko', {
          status: 'liquidated',
          stats: { peakEquity: mochiko.startCash * 2 - 1 },
        }),
      ),
    ).toBe('donor')
    expect(
      decideTitle(
        endedAs('yasuko', {
          status: 'liquidated',
          stats: {
            peakEquity: TRADE_CHARACTER_PROFILES.yasuko.startCash * 2,
          },
        }),
      ),
    ).toBe('rollercoaster')
    expect(
      decideTitle(endedAs('mebuki', { status: 'rich', seconds: 30 })),
    ).toBe('audGod')
  })

  it('기록에 인물이 남는다', () => {
    expect(recordOf(endedAs('mebuki', { status: 'liquidated' }))).toMatchObject(
      { character: 'mebuki', leverage: 500 },
    )
    expect(
      recordOf({ ...createGame({ seed: 1, leverage: 25 }), status: 'rich' }),
    ).toMatchObject({ character: 'kurumi' })
  })
})

describe('trade-result 인물 공유 주소', () => {
  it('쿠루미는 인물 고르기 전과 같은 다섯 조각이고, 다섯 조각 주소는 쿠루미로 읽는다', () => {
    const record: TradeRecord = {
      character: 'kurumi',
      mode: 'classic',
      outcome: 'liquidated',
      leverage: 1000,
      seconds: 8,
      peak: 412_000,
      title: 'speedrun',
    }

    expect(encodeRecord(record)).toBe('l.1000.8.412000.speedrun')
    expect(decodeRecord('l.1000.8.412000.speedrun')).toStrictEqual(record)
  })

  it.each([
    [
      'mochiko',
      {
        mode: 'classic',
        outcome: 'rich',
        leverage: 1000,
        seconds: 21,
        peak: 120_000_000,
        title: 'audGod',
      },
    ],
    [
      'mebuki',
      {
        mode: 'classic',
        outcome: 'rich',
        leverage: 500,
        seconds: 170,
        peak: 21_000_000,
        title: 'nfpGod',
      },
    ],
    [
      'yasuko',
      {
        mode: 'endless',
        outcome: 'liquidated',
        leverage: 25,
        seconds: 512,
        peak: 150_000,
        title: 'rollercoaster',
      },
    ],
  ] as const)(
    '%s는 여섯째 조각에 인물 키를 붙여 싣고 그대로 다시 읽는다',
    (character, fields) => {
      const record: TradeRecord = { character, ...fields }
      const code = encodeRecord(record)

      expect(code.split('.')).toHaveLength(6)
      expect(code.endsWith(`.${character}`)).toBe(true)
      expect(decodeRecord(code)).toStrictEqual(record)
      expect(tradeSearchSchema.parse({ r: code })).toStrictEqual({ r: code })
    },
  )

  it('예시 주소 r.500.170.21000000.nfpGod.mebuki를 메부키 기록으로 읽는다', () => {
    expect(decodeRecord('r.500.170.21000000.nfpGod.mebuki')).toMatchObject({
      character: 'mebuki',
      leverage: 500,
      title: 'nfpGod',
    })
  })

  it.each([
    ['메부키에 1000배', 'r.1000.27.21000000.audGod.mebuki'],
    ['야스코에 100배', 'l.100.30.70000.donor.yasuko'],
    ['쿠루미에 500배', 'l.500.30.300000.donor'],
    ['야스코 개부자인데 2,000만 엔 미만', 'r.25.170.19999999.nfpGod.yasuko'],
    ['모치코 개부자인데 1억 엔 미만', 'r.100.170.99999999.nfpGod.mochiko'],
    ['모치코 욕심쟁이인데 1억 엔 미만', 'el.100.300.50000000.greedy.mochiko'],
    ['3분 승부에 목표의 500배 초과', 'r.25.30.10000000001.recovered.yasuko'],
    ['없는 인물', 'l.25.30.300000.donor.mother'],
    ['1000배가 아닌 의인', 'l.100.30.300000.righteous'],
    ['25배 의인', 'l.25.30.300000.righteous'],
    ['메부키 500배 의인', 'l.500.30.700000.righteous.mebuki'],
    ['야스코 25배 의인', 'el.25.300.70000.righteous.yasuko'],
    [
      '모치코 은퇴에 개부자 기준 아래 등급',
      'er.100.300.150000000.earlyRetire.mochiko',
    ],
    ['쿠루미를 여섯째 조각에', 'l.25.30.300000.donor.kurumi'],
    ['빈 여섯째 조각', 'l.25.30.300000.donor.'],
    ['일곱 조각', 'l.25.30.300000.donor.mebuki.mebuki'],
  ])('깨진 인물 공유 값(%s)은 읽지 않는다', (_case, value) => {
    expect(decodeRecord(value)).toBeNull()
    expect(tradeSearchSchema.parse({ r: value })).toStrictEqual({
      r: undefined,
    })
  })

  it('의인은 1000배 청산에만, 무한 모드 은퇴 등급은 그 인물의 개부자 기준이 든 등급부터 읽는다', () => {
    expect(decodeRecord('l.1000.30.300000.righteous')).toMatchObject({
      leverage: 1000,
      title: 'righteous',
    })
    expect(decodeRecord('el.1000.30.12000000.righteous.mochiko')).toMatchObject(
      { character: 'mochiko', title: 'righteous' },
    )
    expect(
      decodeRecord('er.500.300.25000000.earlyRetire.mebuki'),
    ).toMatchObject({ character: 'mebuki', title: 'earlyRetire' })
    expect(decodeRecord('er.100.300.150000000.okuAnt.mochiko')).toMatchObject({
      character: 'mochiko',
      title: 'okuAnt',
    })
  })

  it.each([
    'er.1000.300.250000000.okuAnt.mom',
    'l.1000.12.20000000.donor.mom',
    'r.1000.95.230000000.audGod.mom',
  ])(
    '고를 수 있는 인물이 아닌 mom을 여섯째 조각에 단 공유 값(%s)은 모양이 맞아도 읽지 않는다',
    (value) => {
      expect(decodeRecord(value)).toBeNull()
      expect(tradeSearchSchema.parse({ r: value })).toStrictEqual({
        r: undefined,
      })
    },
  )

  it('엔진이 실제로 낸 기록은 인물·레버리지·모드마다 모두 공유 값으로 다시 읽힌다(쿠루미 포함)', () => {
    const maxTicks = 10 * 60 * TICKS_PER_SECOND
    let checked = 0
    for (const character of TRADE_CHARACTERS) {
      for (const leverage of TRADE_CHARACTER_PROFILES[character].leverages) {
        for (const mode of TRADE_MODES) {
          for (let seed = 1; seed <= 25; seed += 1) {
            // 보통 사람 — 3초마다 아무 쪽이나 들고 ±50%면 닫고, 끼어들기는 숨기고, 은퇴할 수 있으면 은퇴한다.
            let game = createGame({ seed, leverage, mode, character })
            while (game.status === 'running' && game.tick < maxTicks) {
              if (canRetire(game) && seed % 3 !== 0) game = retire(game)
              else if (game.position === null && game.tick % 15 === 5) {
                game = openPosition(game, (seed + game.tick) % 2 ? 1 : -1)
              } else if (game.position !== null) {
                const change = equityOf(game) / game.position.entryEquity - 1
                if (Math.abs(change) >= 0.5) game = closePosition(game)
              }
              game = stepGame(hidePhone(game))
            }
            const record = recordOf(game)
            if (record === null) continue
            const shared: TradeRecord = {
              character: record.character,
              mode: record.mode,
              outcome: record.outcome,
              leverage: record.leverage,
              seconds: record.seconds,
              peak: record.peak,
              title: record.title,
            }
            expect(decodeRecord(encodeRecord(shared))).toStrictEqual(shared)
            checked += 1
          }
        }
      }
    }

    expect(checked).toBeGreaterThan(300)
  })

  it('모치코의 3분 승부 상한은 목표의 500배라 쿠루미가 못 싣는 잔고도 읽는다', () => {
    expect(decodeRecord('r.100.30.40000000000.recovered')).toBeNull()
    expect(
      decodeRecord('r.100.30.40000000000.recovered.mochiko'),
    ).toMatchObject({ character: 'mochiko', peak: 40_000_000_000 })
  })

  it('가장 긴 공유 값도 훈수 결과 코드 형식(영문·숫자·점 64자 이내)에 든다', () => {
    const longest = <T extends string | number>(values: readonly T[]) =>
      values.reduce((best, value) =>
        String(value).length > String(best).length ? value : best,
      )
    const code = encodeRecord({
      character: longest(TRADE_CHARACTERS.filter((key) => key !== 'kurumi')),
      mode: 'endless',
      outcome: 'liquidated',
      leverage: longest(ALL_LEVERAGES),
      seconds: Number.MAX_SAFE_INTEGER,
      peak: Number.MAX_SAFE_INTEGER,
      title: longest(TRADE_TITLES),
    })

    expect(code).toMatch(/^[A-Za-z0-9.]{1,64}$/)
  })
})
