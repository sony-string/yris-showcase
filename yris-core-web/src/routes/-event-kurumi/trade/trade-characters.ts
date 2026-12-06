/**
 * 「청산이냐 개부자냐」에서 고를 수 있는 인물 — 인물마다 다른 숫자는 전부 이 표 한 곳에 둔다(시드·목표·통화쌍·
 * 시작가·레버리지·특수 능력). 엔진·기록·화면은 이 표만 읽는다. 쿠루미는 예전 게임 그대로다.
 *
 * 문구는 locales `event.kurumi.trade.character.<인물>.*`에 있다.
 *
 * 엔진을 런타임에 불러오지 않는다(엔진이 이 파일을 부르므로 순환을 막는다).
 */

export const TRADE_CHARACTERS = [
  'kurumi',
  'mochiko',
  'mebuki',
  'yasuko',
] as const
export type TradeCharacter = (typeof TRADE_CHARACTERS)[number]

/** 게임에 나오는 레버리지 전부 — 인물마다 이 중 몇 개만 고를 수 있다(`TradeCharacterProfile.leverages`). */
export const ALL_LEVERAGES = [25, 100, 500, 1000] as const
export type Leverage = (typeof ALL_LEVERAGES)[number]

export type TradePair = 'audjpy' | 'usdjpy' | 'gbpjpy' | 'eurusd'

/**
 * 특수 능력 — `kurumiSense` 「쿠루미의 감」(예전 동작) · `volatilityLover` 속보가 크게·대형 속보 두 번 ·
 * `prophecy` 역지표 외침 · `stopLoss` 칼손절.
 */
export type TradeAbility =
  'kurumiSense' | 'volatilityLover' | 'prophecy' | 'stopLoss'

export interface TradeCharacterProfile {
  /** 시작 자금(엔). */
  startCash: number
  /** 개부자 기준 — 3분 승부는 여기 닿으면 끝, 무한 모드는 여기부터 은퇴할 수 있다. */
  target: number
  pair: TradePair
  /** 시작가 범위 — 이 안에서 시드로 고른다. */
  priceRange: readonly [number, number]
  /** 가격 표기 소수 자릿수. */
  priceDigits: number
  /** 고를 수 있는 레버리지 — 하나뿐이면 원작대로 고정이다. */
  leverages: readonly Leverage[]
  ability: TradeAbility
  /**
   * 직접 누른 사람이 고용지표에 이길 확률(한 번도 안 누른 사람은 이것의 절반) — 판마다 시드로 정한다. 야스코는
   * 칼손절로 고용지표까지 거의 늘 살아남아, 지표 운을 낮춰 승률을 다른 인물과 맞췄다(봇 맞춤).
   */
  finalWinOdds: number
}

/**
 * 인물 표. 시드는 원작 레이스 시작 때의 잔고다(만화 대결 장면 — 5화 시청자 댓글의 1,200만 엔·7만 6천 엔과도
 * 맞는다). 쿠루미는 레이스 때 금액이 알려지지 않아 1화 시드 그대로 둔다. 목표는 「최소 2,000만, 시드가 크면 대략
 * 시드 10배」 감각이다(모치코는 원작 대사 「억만장자도 될 수 있다」).
 */
export const TRADE_CHARACTER_PROFILES: Record<
  TradeCharacter,
  TradeCharacterProfile
> = {
  kurumi: {
    startCash: 300_000,
    target: 20_000_000,
    pair: 'audjpy',
    priceRange: [96, 104],
    priceDigits: 3,
    leverages: [25, 100, 1000],
    ability: 'kurumiSense',
    finalWinOdds: 0.7,
  },
  mochiko: {
    startCash: 12_014_110,
    target: 100_000_000,
    pair: 'usdjpy',
    priceRange: [145, 155],
    priceDigits: 3,
    leverages: [25, 100, 1000],
    ability: 'volatilityLover',
    finalWinOdds: 0.7,
  },
  mebuki: {
    startCash: 613_200,
    target: 20_000_000,
    pair: 'gbpjpy',
    priceRange: [185, 195],
    priceDigits: 3,
    leverages: [500],
    ability: 'prophecy',
    finalWinOdds: 0.7,
  },
  yasuko: {
    startCash: 76_573,
    target: 20_000_000,
    pair: 'eurusd',
    priceRange: [1.05, 1.12],
    priceDigits: 5,
    leverages: [25],
    ability: 'stopLoss',
    finalWinOdds: 0.35,
  },
}

/**
 * 모치코 「변동성 러버」 — 속보가 튀는 크기 배수, 속보 한 벌의 대형 속보 수, 대형 속보에 「쿠루미의 감」이 붙나.
 * 모치코는 목표가 시드의 약 8배라 감까지 붙으면 대형 속보 두 번이 거의 개부자 직행이다 — 대형 속보는 감 없이 반반으로
 * 튄다(봇 맞춤).
 */
export const VOLATILITY_LOVER = {
  jumpScale: 1.5,
  rockets: 2,
  luckyRockets: false,
} as const

/** 메부키 「역지표」 — 외친 반대로 튈 확률. */
export const PROPHECY_CONTRARIAN_ODDS = 0.8

/** 야스코 「칼손절」 — 평가 잔고가 진입 때의 이 비율 아래면 자동 청산한다. */
export const STOP_LOSS_RATIO = 0.8

/**
 * 야스코 「칼손절」의 바닥 — 평가 잔고가 시드의 이 비율 아래면 칼손절이 꺼지고 보통 강제 청산(유지율 50%)이 판을
 * 끝낸다. 칼손절은 잔고를 0으로 만들지 않아, 바닥이 없으면 무한 모드에서 늘 포지션을 든 판이 0.01엔까지 줄며 끝나지
 * 않는다.
 */
export const STOP_LOSS_FLOOR = 0.05

export function isTradeCharacter(value: string): value is TradeCharacter {
  return (TRADE_CHARACTERS as readonly string[]).includes(value)
}

export function profileOfCharacter(
  character: TradeCharacter,
): TradeCharacterProfile {
  return TRADE_CHARACTER_PROFILES[character]
}
