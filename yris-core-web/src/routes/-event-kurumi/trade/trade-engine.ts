import { createRandom, hashIndex } from './rng'
import {
  PROPHECY_CONTRARIAN_ODDS,
  STOP_LOSS_FLOOR,
  STOP_LOSS_RATIO,
  TRADE_CHARACTER_PROFILES,
  VOLATILITY_LOVER,
  type Leverage,
  type TradeAbility,
  type TradeCharacter,
  type TradeCharacterProfile,
} from './trade-characters'
import {
  LINE_COUNTS,
  NEWS,
  NEWS_HINT_ODDS,
  ROCKET_NEWS,
  type LineCategory,
  type NewsId,
} from './trade-content'

/**
 * 「청산이냐 개부자냐」 FX 게임 엔진 — 화면·시계 없는 순수 함수다. 화면 훅이 `TICK_MS`마다 `stepGame`을 부르고,
 * 버튼은 `openPosition`·`closePosition`·`averageDown`·`hidePhone`을 부른다. 같은 시드에 같은 버튼이면 판이
 * 똑같이 흘러, 테스트가 판 하나를 끝까지 다시 돌릴 수 있다. 속보 일정·아빠 귀가 시각·고용지표의 운은 시드만으로
 * 미리 정해진다.
 *
 * 규칙(기획 정본 `temp/urgent-1028/event-v4/PLAN.md` 「게임 1」)
 * - 시드 30만 엔, 호주달러/엔. 진입은 잔고 × 레버리지의 절반(증거금 유지율 200%), 물타기는 지금 평가 잔고 ×
 *   레버리지의 4분의 1을 같은 쪽으로 더 산다(유지율이 내려간다). 한 번에 한 방향.
 * - 유지율 100% 아래 「마진콜」, 50% 이하면 강제 청산(게임 끝). 평가 잔고 2,000만 엔이면 개부자(게임 끝).
 * - 시간이 갈수록 흔들림이 커지고, 몇 초마다 속보가 뜬 뒤 1.2초 뒤 값이 크게 튄다. 힌트 있는 속보는 대개 힌트
 *   쪽으로, 힌트 없는 속보·몇 초짜리 추세는 대개 포지션 쪽으로 간다(「쿠루미의 감」 — 승률 맞춤, 아래 상수).
 * - 2:48 주문 마감, 2:49 포지션이 없으면 쿠루미가 대신 진입, 2:50 「운명의 고용지표」가 반드시 결판을 낸다.
 *
 * 승률 수치는 봇 시뮬레이션으로 맞췄다(분포는 `temp/urgent-1028/reports/v4-KB.md`).
 *
 * 손익은 `방향 × 명목 금액 × ln(현재가 / 평단가)`다. 작은 움직임에서 실제 FX 손익(가격 차이 × 수량)과 같고, 사자·
 * 팔자가 같은 크기로 움직인다(팔자도 위로 막히지 않음). 평단가는 명목 금액으로 가중한 기하 평균이다.
 *
 * 흔들림은 「평가 잔고 단위」(가격 로그 변화 × 레버리지)로 정하고 가격에는 레버리지로 나눠 싣는다. 그래야
 * 1000배가 대개 30초 안에, 25배는 1~3분에 끝난다(레버리지마다 시장 성격이 다른 것은 게임용 단순화다).
 *
 * 무한 모드(`mode: 'endless'`)는 같은 시장에서 시간 제한(2:48 마감·2:49 대신 진입·2:50 고용지표)과 2,000만 엔
 * 자동 승리를 뺀다. 판은 강제 청산되거나, 평가 잔고 2,000만 엔 이상에서 「은퇴」를 눌러야 끝난다.
 * - 속보·아빠 귀가는 끝없이 되풀이되고, 흔들림은 2:50의 크기에서 더 커지지 않는다.
 * - 평가 잔고가 2,000만 엔을 넘으면 「쿠루미의 감」이 사라져 시장이 공평해진다. 속보 힌트를 읽는 실력만 남아
 *   높은 등급으로 갈수록 드물어진다(`trade-result.ts`의 `ENDLESS_TIERS`).
 *
 * 인물 고르기(`character`, 없으면 쿠루미) — 시드·목표·시작가·레버리지·특수 능력이 `trade-characters.ts` 표를
 * 따른다. 위 금액(30만·2,000만 엔)은 쿠루미 값이고, 다른 인물은 표의 `startCash`·`target`이 그 자리에 든다.
 * 쿠루미 판은 같은 시드면 인물 고르기 전과 난수 순서까지 똑같이 흐른다(능력 분기는 다른 인물에서만 난수를 더 뽑는다).
 * - 모치코 `volatilityLover`: 속보가 1.5배 크게 튀고 한 벌에 대형 속보가 두 번(대형 속보에는 감이 없다).
 * - 메부키 `prophecy`: 힌트 없는 속보·대형 속보에 방향을 외치고(`headline.call`), 80%는 외친 반대로 튄다.
 *   외침과 튀는 쪽은 속보 일정을 짤 때 시드로 정한다 — 그 속보에는 「쿠루미의 감」이 없다.
 * - 야스코 `stopLoss`: 평가 잔고가 진입 때의 80% 아래면 강제 청산보다 먼저 자동 청산한다(`stats.autoCuts`).
 *   주문 마감 뒤에는 못 하고, 고용지표 운은 인물 표의 `finalWinOdds`로 낮다. 잘릴 잔고가 시드의 5%
 *   (`STOP_LOSS_FLOOR`) 아래면 자르지 않는다 — 보통 강제 청산(유지율 50%)이 판을 끝낸다. 무한 모드에서 늘 포지션을
 *   든 판이 0엔 근처까지 줄며 끝없이 이어지지 않게.
 */

export type { Leverage } from './trade-characters'
/** 쿠루미가 고를 수 있는 레버리지 — 다른 인물은 `profileOf(game).leverages`(인물 표)를 쓴다. */
export const LEVERAGES = [25, 100, 1000] as const
export type Direction = 1 | -1
/** 「3분 승부」 · 「무한 모드」 — 레버리지마다 둘 다 고를 수 있다. */
export const TRADE_MODES = ['classic', 'endless'] as const
export type TradeMode = (typeof TRADE_MODES)[number]

/** 쿠루미의 시드·개부자 기준 — 다른 인물은 `startCashOf`·`targetOf`로 인물 표에서 읽는다. */
export const SEED_CASH = TRADE_CHARACTER_PROFILES.kurumi.startCash
export const TARGET_EQUITY = TRADE_CHARACTER_PROFILES.kurumi.target

export const TICK_MS = 200
export const TICKS_PER_SECOND = 5
/** 봉 하나 = 1초. */
export const TICKS_PER_CANDLE = 5
const DT = 1 / TICKS_PER_SECOND

export const FINAL_COUNTDOWN_TICK = 160 * TICKS_PER_SECOND
export const FINAL_WARNING_TICK = 167 * TICKS_PER_SECOND
export const ORDER_LOCK_TICK = 168 * TICKS_PER_SECOND
export const AUTO_ENTRY_TICK = 169 * TICKS_PER_SECOND
export const FINAL_REPORT_TICK = 170 * TICKS_PER_SECOND

export const LOSS_CUT_LEVEL = 0.5
export const MARGIN_CALL_LEVEL = 1
/** 「여유」와 「위험」의 경계 — 유지율 150%. */
export const SAFE_LEVEL = 1.5
const ENTRY_SHARE = 0.5
const AVERAGE_SHARE = 0.25
/** 「아빠 귀가!」에서 폰을 숨길 시간 — 2초. */
export const DAD_WINDOW_TICKS = 2 * TICKS_PER_SECOND
/** 속보가 뜨고 값이 튀기까지 — 1.2초(읽고 누를 틈). */
const NEWS_LEAD_TICKS = 6
const LAST_NEWS_SECOND = 155
const CANDLE_KEEP = 60
/**
 * 버튼을 한 번도 안 누른 사람(아빠·쿠루미가 대신 들어감)의 고용지표 운 — 인물 표의 `finalWinOdds`(직접 누른
 * 사람의 운, 쿠루미 70%)에 이 몫을 곱한다. 구경만 해서 이기지 않게 낮춘다(쿠루미 35%).
 */
const LAZY_FINAL_WIN_SHARE = 0.5
/** 대형 속보가 보통 속보보다 몇 배 크게 튀나. */
const ROCKET_NEWS_SCALE = 2.5
/** 몇 초씩 이어지는 추세가 포지션 쪽일 확률. */
const LUCKY_DRIFT_ODDS = 0.65
/** 고용지표 갭이 차트에 남기는 크기(평가 잔고 단위) — 결판은 갭 크기와 상관없이 정해진다. */
const FINAL_GAP_X = 6
/** 무한 모드에서 아빠가 다시 올 때까지 — 30초 + 0~60초. */
const DAD_RETURN_SECONDS = 30
const DAD_RETURN_SPREAD = 61

interface Pace {
  /** 1초에 흔들리는 크기(평가 잔고 단위, 표준편차). */
  sigma: number
  /** 2:50에 흔들림이 처음의 (1 + grow)배. 시간의 제곱으로 커진다. */
  grow: number
  /** 몇 초씩 이어지는 추세의 세기(초당). */
  drift: number
  newsGapSeconds: readonly [number, number]
  newsJump: readonly [number, number]
  /** 힌트 없는 속보가 포지션 쪽으로 튈 확률 — 「쿠루미의 감」. 들고 버티는 사람도 가끔 이긴다. */
  luck: number
  dadSeconds: readonly [number, number]
}

const PACE: Record<Leverage, Pace> = {
  25: {
    sigma: 0.08,
    grow: 3,
    drift: 0.03,
    newsGapSeconds: [9, 13],
    newsJump: [0.4, 0.9],
    luck: 0.75,
    dadSeconds: [30, 90],
  },
  100: {
    sigma: 0.11,
    grow: 2.5,
    drift: 0.06,
    newsGapSeconds: [7, 10],
    newsJump: [0.5, 1.1],
    luck: 0.8,
    dadSeconds: [15, 40],
  },
  // 메부키의 고정 레버리지 — 100배와 1000배 사이로 잡았다.
  500: {
    sigma: 0.17,
    grow: 2.2,
    drift: 0.09,
    newsGapSeconds: [5, 8],
    newsJump: [0.9, 1.9],
    luck: 0.82,
    dadSeconds: [10, 25],
  },
  1000: {
    sigma: 0.25,
    grow: 2,
    drift: 0.12,
    newsGapSeconds: [4, 7],
    newsJump: [1.2, 2.6],
    luck: 0.85,
    dadSeconds: [6, 15],
  },
}

export interface Candle {
  open: number
  high: number
  low: number
  close: number
}

export interface Position {
  direction: Direction
  /** 명목 금액(엔). */
  notional: number
  /** 평단가의 로그(명목 가중). */
  logAverage: number
  /** 진입 순간의 평가 잔고 — 쿠루미 표정의 기준. */
  entryEquity: number
  averages: number
}

export type TradeStatus = 'running' | 'liquidated' | 'rich'
export type EndReason = 'lossCut' | 'target' | 'final' | 'retire'
export type DadState = 'waiting' | 'active' | 'hidden' | 'slipped'
export type Mood = 'jackpot' | 'hopeful' | 'uneasy' | 'horrified' | 'meltdown'
export type MarginGauge = 'idle' | 'safe' | 'danger' | 'call'

export interface Speech {
  category: LineCategory
  /** 1부터 — locales 키 끝 번호. */
  index: number
  tick: number
}

interface ScheduledNews {
  tick: number
  id: NewsId
  /** 튀는 쪽(기준 통화) — 0이면 튀는 순간 정한다. */
  direction: Direction | 0
  /** 튀는 크기(평가 잔고 단위). */
  size: number
  /** 메부키가 외친 쪽 — 메부키 판의 힌트 없는 속보에만 있다. */
  call?: Direction
}

type PendingJump = Omit<ScheduledNews, 'id' | 'call'>

/** 지금 띄운 속보 — `call`은 메부키가 외친 쪽(1 오른다 · −1 내린다)이고 메부키 판에만 붙는다. */
export interface Headline {
  id: NewsId
  tick: number
  call?: Direction
}

export interface TradeStats {
  peakEquity: number
  /** 진입 수(쿠루미·아빠 때문에 들어간 것 포함). */
  trades: number
  averages: number
  dadSlipped: boolean
  autoEntered: boolean
  /** 직접 사자·팔자·청산·물타기를 한 번이라도 눌렀나 — 고용지표의 운이 갈린다. */
  hasPressed: boolean
  /** 야스코 칼손절이 자동 청산한 횟수 — 직접 누른 거래가 아니라 `hasPressed`와 상관없다. */
  autoCuts: number
}

export interface TradeGame {
  seed: number
  character: TradeCharacter
  leverage: Leverage
  mode: TradeMode
  tick: number
  logPrice: number
  /** 마지막이 지금 쌓이는 봉이다. */
  candles: readonly Candle[]
  cash: number
  position: Position | null
  status: TradeStatus
  endReason: EndReason | null
  rngState: number
  regime: { drift: number; untilTick: number }
  schedule: readonly ScheduledNews[]
  headline: Headline | null
  pendingJumps: readonly PendingJump[]
  /** 마지막으로 값이 크게 튄 순간 — 화면이 흔들림을 건다(움직임 줄이기면 안 건다). */
  shock: { tick: number; direction: Direction } | null
  dad: { tick: number; state: DadState }
  /** 고용지표가 내 편인가 — 시드로 미리 정해 둔다. 한 번도 안 누른 사람은 `lazyFinalWin`을 쓴다. */
  finalWin: boolean
  lazyFinalWin: boolean
  /** 고용지표 갭의 방향(호주달러 쪽) — 발표 뒤에만 있다. */
  finalGap: Direction | null
  autoDirection: Direction
  richBonus: number
  /** 포지션 없이 기다리기 시작한 틱 — 포지션이 있으면 null. */
  idleSince: number | null
  speech: Speech
  spokenMood: Mood
  stats: TradeStats
}

interface CreateGameOptions {
  seed: number
  leverage: Leverage
  /** 없으면 3분 승부. */
  mode?: TradeMode
  /** 없으면 쿠루미. 레버리지는 그 인물의 `leverages` 중 하나를 넘긴다(화면이 지킨다). */
  character?: TradeCharacter
}

/** 새 판 — 시장 일정(속보·아빠 귀가·고용지표의 운)을 시드로 모두 미리 정한다. */
export function createGame({
  seed,
  leverage,
  mode = 'classic',
  character = 'kurumi',
}: CreateGameOptions): TradeGame {
  const profile = TRADE_CHARACTER_PROFILES[character]
  const random = createRandom(seed)
  const pace = PACE[leverage]
  const price = random.range(...profile.priceRange)
  const schedule = scheduleNews(random, pace, profile.ability)
  const dadTick = Math.round(
    random.range(...pace.dadSeconds) * TICKS_PER_SECOND,
  )
  const finalWin = random.next() < profile.finalWinOdds
  const autoDirection: Direction = random.next() < 0.5 ? 1 : -1
  const richBonus = random.range(0, 0.25)
  const lazyFinalWin =
    random.next() < profile.finalWinOdds * LAZY_FINAL_WIN_SHARE
  const logPrice = Math.log(price)

  return {
    seed,
    character,
    leverage,
    mode,
    tick: 0,
    logPrice,
    candles: [{ open: price, high: price, low: price, close: price }],
    cash: profile.startCash,
    position: null,
    status: 'running',
    endReason: null,
    rngState: random.state(),
    regime: { drift: 0, untilTick: 0 },
    schedule,
    headline: null,
    pendingJumps: [],
    shock: null,
    dad: { tick: dadTick, state: 'waiting' },
    finalWin,
    lazyFinalWin,
    finalGap: null,
    autoDirection,
    richBonus,
    idleSince: 0,
    speech: speak(seed, 0, 'start'),
    spokenMood: 'hopeful',
    stats: {
      peakEquity: profile.startCash,
      trades: 0,
      averages: 0,
      dadSlipped: false,
      autoEntered: false,
      hasPressed: false,
      autoCuts: 0,
    },
  }
}

/** 이 판 인물의 표 한 줄. */
export function profileOf(game: TradeGame): TradeCharacterProfile {
  return TRADE_CHARACTER_PROFILES[game.character]
}

/** 이 판의 시작 자금(엔). */
export function startCashOf(game: TradeGame): number {
  return profileOf(game).startCash
}

/** 이 판의 개부자 기준(엔). */
export function targetOf(game: TradeGame): number {
  return profileOf(game).target
}

/** 속보 한 벌 — `after`초 뒤부터 155초 치. 3분 승부는 판에 한 벌, 무한 모드는 바닥날 때마다 다음 벌을 짠다. */
function scheduleNews(
  random: ReturnType<typeof createRandom>,
  pace: Pace,
  ability: TradeAbility,
  after = 0,
): ScheduledNews[] {
  const schedule: ScheduledNews[] = []
  // 같은 속보가 바로 다시 나오지 않게 섞은 순서(피셔–예이츠)대로 돈다.
  const order: (typeof NEWS)[number][] = [...NEWS]
  for (let index = order.length - 1; index > 0; index -= 1) {
    const swap = Math.floor(random.next() * (index + 1))
    ;[order[index], order[swap]] = [order[swap], order[index]]
  }
  // 두~네 번째 속보 자리에 한 번 「대형 속보」(로켓)가 뜬다 — 크게 튀고, 쪽은 쿠루미의 감을 따른다.
  const rocketSlots = [1 + Math.floor(random.next() * 3)]
  // 모치코 판은 대형 속보가 한 번 더 — 앞 로켓에서 네~일곱 자리 뒤(쿠루미 판은 난수를 더 뽑지 않는다).
  const rockets = ability === 'volatilityLover' ? VOLATILITY_LOVER.rockets : 1
  while (rocketSlots.length < rockets) {
    rocketSlots.push(
      rocketSlots[rocketSlots.length - 1] + 4 + Math.floor(random.next() * 4),
    )
  }
  const jumpScale =
    ability === 'volatilityLover' ? VOLATILITY_LOVER.jumpScale : 1
  let seconds = after + random.range(3, 5)
  let slot = 0
  let index = 0
  while (seconds <= after + LAST_NEWS_SECOND) {
    const isRocket = rocketSlots.includes(slot)
    const news = isRocket ? ROCKET_NEWS : order[index % order.length]
    // 힌트 없는 속보는 튀는 순간 포지션 쪽으로 갈 때가 많다(`Pace.luck`) — 방향은 그때 정한다.
    let direction: Direction | 0 = 0
    let call: Direction | undefined
    if (news.bias !== 0) {
      direction = random.next() < NEWS_HINT_ODDS ? news.bias : flip(news.bias)
    } else if (ability === 'prophecy') {
      // 메부키는 힌트 없는 속보에 방향을 외치고, 대개 그 반대로 간다(역지표) — 지금 정해 버튼이 못 바꾼다.
      call = random.next() < 0.5 ? 1 : -1
      direction = random.next() < PROPHECY_CONTRARIAN_ODDS ? flip(call) : call
    } else if (
      isRocket &&
      ability === 'volatilityLover' &&
      !VOLATILITY_LOVER.luckyRockets
    ) {
      // 모치코의 대형 속보는 쿠루미의 감 없이 반반 — 지금 정해 버튼이 못 바꾼다.
      direction = random.next() < 0.5 ? 1 : -1
    }
    // 모치코 전화는 시장과 상관없는 재촉이라 작게 흔든다.
    const scale =
      (news.id === 'mochikoCall' ? 0.3 : isRocket ? ROCKET_NEWS_SCALE : 1) *
      jumpScale
    const size =
      random.range(...pace.newsJump) *
      scale *
      (1 + (0.8 * Math.min(seconds, 170)) / 170)
    const item: ScheduledNews = {
      tick: Math.round(seconds * TICKS_PER_SECOND),
      id: news.id,
      direction,
      size,
    }
    schedule.push(call === undefined ? item : { ...item, call })
    seconds += random.range(...pace.newsGapSeconds)
    slot += 1
    if (!isRocket) index += 1
  }
  return schedule
}

function speak(seed: number, tick: number, category: LineCategory): Speech {
  return {
    category,
    index: hashIndex(seed, tick, category, LINE_COUNTS[category]) + 1,
    tick,
  }
}

export function priceOf(game: TradeGame): number {
  return Math.exp(game.logPrice)
}

export function averagePriceOf(position: Position): number {
  return Math.exp(position.logAverage)
}

function pnlAt(position: Position, logPrice: number): number {
  return (
    position.direction * position.notional * (logPrice - position.logAverage)
  )
}

/** 평가 잔고 = 잔고 + 포지션 평가 손익. */
export function equityOf(game: TradeGame): number {
  return (
    game.cash +
    (game.position === null ? 0 : pnlAt(game.position, game.logPrice))
  )
}

/** 증거금 유지율(1 = 100%) — 포지션이 없으면 null. */
export function marginLevelOf(game: TradeGame): number | null {
  if (game.position === null) return null
  return equityOf(game) / (game.position.notional / game.leverage)
}

export function marginGaugeOf(game: TradeGame): MarginGauge {
  const level = marginLevelOf(game)
  if (level === null) return 'idle'
  if (level < MARGIN_CALL_LEVEL) return 'call'
  if (level < SAFE_LEVEL) return 'danger'
  return 'safe'
}

/**
 * 쿠루미 표정 5단계 — 포지션이 있으면 진입 때 평가 잔고 대비(±30%), 없으면 시드 대비(2배·본전·절반)로 정한다.
 * 유지율 100% 아래(마진콜)는 무조건 멘붕이다.
 */
export function moodOf(game: TradeGame): Mood {
  if (game.status === 'rich') return 'jackpot'
  if (game.status === 'liquidated') return 'meltdown'
  const equity = equityOf(game)
  if (game.position !== null) {
    const level = marginLevelOf(game) ?? Infinity
    if (level < MARGIN_CALL_LEVEL) return 'meltdown'
    const change = equity / game.position.entryEquity - 1
    if (change >= 0.3) return 'jackpot'
    if (change >= 0) return 'hopeful'
    if (change >= -0.3) return 'uneasy'
    return 'horrified'
  }
  const ratio = equity / startCashOf(game)
  if (ratio >= 2) return 'jackpot'
  if (ratio >= 1) return 'hopeful'
  if (ratio >= 0.5) return 'uneasy'
  return 'horrified'
}

export function elapsedSecondsOf(game: TradeGame): number {
  return game.tick / TICKS_PER_SECOND
}

/** 고용지표 직전 주문 마감인가 — 3분 승부에만 있다. */
export function isOrderLocked(game: TradeGame): boolean {
  return game.mode === 'classic' && game.tick >= ORDER_LOCK_TICK
}

/** 주문을 받는가 — 끝났거나, 아빠가 와 있거나, 고용지표 직전이면 못 누른다. */
export function canTrade(game: TradeGame): boolean {
  return (
    game.status === 'running' &&
    game.dad.state !== 'active' &&
    !isOrderLocked(game)
  )
}

/** 「은퇴」를 받는가 — 무한 모드에서 평가 잔고가 개부자 기준(쿠루미 2,000만 엔) 이상일 때만. */
export function canRetire(game: TradeGame): boolean {
  return (
    game.mode === 'endless' &&
    canTrade(game) &&
    equityOf(game) >= targetOf(game)
  )
}

function withPosition(
  game: TradeGame,
  direction: Direction,
  category: LineCategory,
): TradeGame {
  const equity = equityOf(game)
  return {
    ...game,
    position: {
      direction,
      notional: equity * game.leverage * ENTRY_SHARE,
      logAverage: game.logPrice,
      entryEquity: equity,
      averages: 0,
    },
    idleSince: null,
    speech: speak(game.seed, game.tick, category),
    stats: { ...game.stats, trades: game.stats.trades + 1 },
  }
}

function withAverage(game: TradeGame, category: LineCategory): TradeGame {
  const position = game.position
  if (position === null) return game
  const added = equityOf(game) * game.leverage * AVERAGE_SHARE
  const notional = position.notional + added
  return {
    ...game,
    position: {
      ...position,
      notional,
      logAverage:
        (position.notional * position.logAverage + added * game.logPrice) /
        notional,
      averages: position.averages + 1,
    },
    speech: speak(game.seed, game.tick, category),
    stats: { ...game.stats, averages: game.stats.averages + 1 },
  }
}

/** 「오른다 ↑ 사자」(1) · 「내린다 ↓ 팔자」(−1) — 포지션이 없을 때만. */
export function openPosition(game: TradeGame, direction: Direction): TradeGame {
  if (!canTrade(game) || game.position !== null || game.cash <= 0) return game
  return pressed(withPosition(game, direction, 'open'))
}

/** 「청산」 — 평가 손익을 잔고에 넣고 포지션을 닫는다. */
export function closePosition(game: TradeGame): TradeGame {
  if (!canTrade(game) || game.position === null) return game
  const equity = equityOf(game)
  return pressed({
    ...game,
    cash: equity,
    position: null,
    idleSince: game.tick,
    speech: speak(
      game.seed,
      game.tick,
      equity >= game.position.entryEquity ? 'takeProfit' : 'cutLoss',
    ),
  })
}

/** 「물타기」 — 같은 쪽으로 더 산다. */
export function averageDown(game: TradeGame): TradeGame {
  if (!canTrade(game) || game.position === null) return game
  return pressed(withAverage(game, 'average'))
}

/** 「은퇴」 — 평가 잔고를 확정하고 개부자로 판을 끝낸다(무한 모드의 유일한 승리). */
export function retire(game: TradeGame): TradeGame {
  if (!canRetire(game)) return game
  return {
    ...game,
    cash: equityOf(game),
    position: null,
    status: 'rich',
    endReason: 'retire',
    speech: speak(game.seed, game.tick, 'jackpot'),
  }
}

/** 직접 누른 거래라고 적는다(아빠·쿠루미가 대신 넣은 것과 가른다). */
function pressed(game: TradeGame): TradeGame {
  return game.stats.hasPressed
    ? game
    : { ...game, stats: { ...game.stats, hasPressed: true } }
}

/** 「폰 숨기기」 — 아빠가 와 있는 2초 안에만. */
export function hidePhone(game: TradeGame): TradeGame {
  if (game.status !== 'running' || game.dad.state !== 'active') return game
  return {
    ...game,
    dad: { ...game.dad, state: 'hidden' },
    speech: speak(game.seed, game.tick, 'dadHidden'),
  }
}

/** 한 틱(0.2초) 앞으로 — 가격·봉·속보·아빠·고용지표·결판·대사를 차례로 처리한다. */
export function stepGame(game: TradeGame): TradeGame {
  if (game.status !== 'running') return game
  let next = moveMarket(game)
  next = runSchedule(next)
  next = settle(next)
  return next.status === 'running' ? updateMoodSpeech(next) : next
}

function moveMarket(game: TradeGame): TradeGame {
  const tick = game.tick + 1
  const random = createRandom(game.rngState)
  const pace = PACE[game.leverage]
  const seconds = Math.min(tick / TICKS_PER_SECOND, 170)

  const held = game.position?.direction ?? null
  let regime = game.regime
  if (tick >= regime.untilTick) {
    const sign = leanDirection(
      random.next(),
      held,
      luckOf(game, LUCKY_DRIFT_ODDS),
    )
    const strength = random.next() < 0.3 ? 0 : random.range(0.5, 1.5)
    regime = {
      drift: sign * strength * pace.drift,
      untilTick: tick + Math.round(random.range(3, 8) * TICKS_PER_SECOND),
    }
  }
  const growth = 1 + pace.grow * (seconds / 170) ** 2
  let move =
    regime.drift * DT + pace.sigma * growth * Math.sqrt(DT) * random.gaussian()

  let headline = game.headline
  let shock = game.shock
  let pendingJumps = game.pendingJumps.filter((jump) => {
    if (jump.tick !== tick) return true
    const draw = random.next()
    const direction =
      jump.direction === 0
        ? leanDirection(draw, held, luckOf(game, pace.luck))
        : jump.direction
    move += direction * jump.size
    shock = { tick, direction }
    return false
  })
  const schedule = refilledSchedule(game, random, tick)
  const news = schedule.find((item) => item.tick === tick)
  let speech = game.speech
  if (news !== undefined) {
    headline =
      news.call === undefined
        ? { id: news.id, tick }
        : { id: news.id, tick, call: news.call }
    pendingJumps = [
      ...pendingJumps,
      {
        tick: tick + NEWS_LEAD_TICKS,
        direction: news.direction,
        size: news.size,
      },
    ]
    speech = speak(
      game.seed,
      tick,
      news.call === undefined
        ? 'news'
        : news.call === 1
          ? 'prophecyUp'
          : 'prophecyDown',
    )
  }

  const logPrice = game.logPrice + move / game.leverage
  return {
    ...game,
    tick,
    logPrice,
    candles: pushPrice(game.candles, Math.exp(logPrice), tick),
    rngState: random.state(),
    regime,
    schedule,
    headline,
    pendingJumps,
    shock,
    speech,
  }
}

/** 무한 모드는 속보 일정이 바닥나면 다음 벌을 짠다 — 틱으로만 정해져 누른 버튼이 시장을 바꾸지 않는다. */
function refilledSchedule(
  game: TradeGame,
  random: ReturnType<typeof createRandom>,
  tick: number,
): readonly ScheduledNews[] {
  const last = game.schedule[game.schedule.length - 1]
  if (game.mode === 'classic' || tick <= last.tick) return game.schedule
  return scheduleNews(
    random,
    PACE[game.leverage],
    profileOf(game).ability,
    tick / TICKS_PER_SECOND,
  )
}

/** 포지션 쪽으로 기우는 확률 — 무한 모드에서 개부자 기준을 넘기면 「쿠루미의 감」이 사라져 반반이 된다. */
function luckOf(game: TradeGame, odds: number): number {
  return game.mode === 'endless' && equityOf(game) >= targetOf(game)
    ? 0.5
    : odds
}

/** 운이 기운 쪽 — 포지션이 있으면 `odds` 확률로 그쪽, 없으면 반반이다. 난수는 늘 하나만 쓴다. */
function leanDirection(
  draw: number,
  held: Direction | null,
  odds: number,
): Direction {
  if (held === null) return draw < 0.5 ? 1 : -1
  return draw < odds ? held : flip(held)
}

function flip(direction: Direction): Direction {
  return direction === 1 ? -1 : 1
}

function pushPrice(
  candles: readonly Candle[],
  price: number,
  tick: number,
): Candle[] {
  const last = candles[candles.length - 1]
  const updated: Candle = {
    open: last.open,
    high: Math.max(last.high, price),
    low: Math.min(last.low, price),
    close: price,
  }
  const result = [...candles.slice(0, -1), updated]
  if (tick % TICKS_PER_CANDLE === 0) {
    result.push({ open: price, high: price, low: price, close: price })
  }
  return result.slice(-CANDLE_KEEP)
}

function runSchedule(game: TradeGame): TradeGame {
  let next = game
  const { tick } = game

  if (next.dad.state === 'waiting' && tick >= next.dad.tick) {
    next = {
      ...next,
      dad: { ...next.dad, state: 'active' },
      speech: speak(next.seed, tick, 'dad'),
    }
  } else if (
    next.dad.state === 'active' &&
    tick >= next.dad.tick + DAD_WINDOW_TICKS
  ) {
    // 손이 미끄러져 물타기 한 번(포지션이 없으면 사자)이 들어간다.
    next = { ...next, dad: { ...next.dad, state: 'slipped' } }
    next =
      next.position === null
        ? withPosition(next, 1, 'dadSlip')
        : withAverage(next, 'dadSlip')
    next = { ...next, stats: { ...next.stats, dadSlipped: true } }
  }
  if (next.mode === 'endless') return dadComesBack(next)

  if (tick === FINAL_COUNTDOWN_TICK) {
    next = {
      ...next,
      headline: { id: 'nfpCountdown', tick },
      speech: speak(next.seed, tick, 'final'),
    }
  }
  if (tick === FINAL_WARNING_TICK) {
    next = { ...next, headline: { id: 'nfpWarning', tick } }
  }
  if (tick === AUTO_ENTRY_TICK && next.position === null) {
    next = withPosition(next, next.autoDirection, 'auto')
    next = { ...next, stats: { ...next.stats, autoEntered: true } }
  }
  if (tick === FINAL_REPORT_TICK) {
    next = applyFinalReport(next)
  }
  return next
}

/** 무한 모드 — 숨겼든 들켰든 아빠는 다시 온다. 시장 난수를 쓰지 않아 숨긴 시각이 시장을 바꾸지 않는다. */
function dadComesBack(game: TradeGame): TradeGame {
  if (game.dad.state !== 'hidden' && game.dad.state !== 'slipped') return game
  const seconds =
    DAD_RETURN_SECONDS +
    hashIndex(game.seed, game.tick, 'dad', DAD_RETURN_SPREAD)
  return {
    ...game,
    dad: { tick: game.tick + seconds * TICKS_PER_SECOND, state: 'waiting' },
  }
}

/** 운명의 고용지표 — 내 편이면 2,000만 엔을 넘기고(개부자), 아니면 잔고가 바닥난다(청산). */
function applyFinalReport(game: TradeGame): TradeGame {
  const position = game.position
  if (position === null) return game
  const isWin = game.stats.hasPressed ? game.finalWin : game.lazyFinalWin
  const gap = isWin ? position.direction : flip(position.direction)
  const logPrice = game.logPrice + (gap * FINAL_GAP_X) / game.leverage
  const price = Math.exp(logPrice)
  const last = game.candles[game.candles.length - 1]
  const cash = isWin ? Math.round(targetOf(game) * (1 + game.richBonus)) : 0
  return {
    ...game,
    logPrice,
    candles: [
      ...game.candles.slice(0, -1),
      {
        ...last,
        high: Math.max(last.high, price),
        low: Math.min(last.low, price),
        close: price,
      },
    ],
    headline: { id: 'nfpNow', tick: game.tick },
    shock: { tick: game.tick, direction: gap },
    finalGap: gap,
    cash,
    position: null,
    status: isWin ? 'rich' : 'liquidated',
    endReason: 'final',
    speech: speak(game.seed, game.tick, isWin ? 'jackpot' : 'meltdown'),
    stats: {
      ...game.stats,
      peakEquity: Math.max(game.stats.peakEquity, cash),
    },
  }
}

/** 최고 잔고를 적고, 목표 도달·강제 청산을 판정한다. 끝나는 순간 쿠루미는 활짝·멘붕 대사를 한다. */
function settle(game: TradeGame): TradeGame {
  if (game.status !== 'running') return game
  const equity = equityOf(game)
  const stats =
    equity > game.stats.peakEquity
      ? { ...game.stats, peakEquity: equity }
      : game.stats
  if (game.mode === 'classic' && equity >= targetOf(game)) {
    return {
      ...game,
      cash: equity,
      position: null,
      status: 'rich',
      endReason: 'target',
      speech: speak(game.seed, game.tick, 'jackpot'),
      stats,
    }
  }
  if (isStopLossHit(game, equity)) {
    // 야스코 칼손절 — 직접 누른 거래가 아니라 `hasPressed`는 그대로 둔다.
    return {
      ...game,
      cash: equity,
      position: null,
      idleSince: game.tick,
      speech: speak(game.seed, game.tick, 'autoCut'),
      stats: { ...stats, autoCuts: stats.autoCuts + 1 },
    }
  }
  const level = marginLevelOf(game)
  if (level !== null && level <= LOSS_CUT_LEVEL) {
    return {
      ...game,
      cash: Math.max(0, equity),
      position: null,
      status: 'liquidated',
      endReason: 'lossCut',
      speech: speak(game.seed, game.tick, 'meltdown'),
      stats,
    }
  }
  return stats === game.stats ? game : { ...game, stats }
}

/**
 * 야스코 칼손절에 걸렸나 — 평가 잔고가 진입 때의 80% 아래이고, 아직 바닥(시드의 5%) 위다. 바닥 아래면 자르지 않고
 * 포지션을 그대로 둬 보통 강제 청산(유지율 50%)이 판을 끝낸다 — 칼손절은 잔고를 0으로 만들지 않아, 바닥이 없으면
 * 무한 모드에서 0.01엔까지 줄며 끝나지 않는다. 주문 마감(2:48) 뒤에는 칼손절도 주문이라 못 낸다 — 고용지표 앞에서
 * 포지션이 사라져 판이 결판 없이 이어지지 않게.
 */
function isStopLossHit(game: TradeGame, equity: number): boolean {
  const position = game.position
  return (
    position !== null &&
    profileOf(game).ability === 'stopLoss' &&
    !isOrderLocked(game) &&
    equity >= startCashOf(game) * STOP_LOSS_FLOOR &&
    equity < position.entryEquity * STOP_LOSS_RATIO
  )
}

const IDLE_NAG_TICKS = 6 * TICKS_PER_SECOND
const MOOD_SPEECH_GAP_TICKS = 12

/** 사건 대사가 없을 때 표정이 바뀌면 표정 대사로, 오래 안 누르면 재촉 대사로 바꾼다. */
function updateMoodSpeech(game: TradeGame): TradeGame {
  const { tick } = game
  const sinceSpeech = tick - game.speech.tick
  const mood = moodOf(game)
  if (mood !== game.spokenMood && game.position !== null) {
    if (sinceSpeech < MOOD_SPEECH_GAP_TICKS && mood !== 'meltdown') return game
    return { ...game, spokenMood: mood, speech: speak(game.seed, tick, mood) }
  }
  if (
    game.idleSince !== null &&
    tick - game.idleSince >= IDLE_NAG_TICKS &&
    sinceSpeech >= IDLE_NAG_TICKS
  ) {
    return { ...game, speech: speak(game.seed, tick, 'idle') }
  }
  return game
}
