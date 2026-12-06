import { z } from 'zod'
import {
  ALL_LEVERAGES,
  TRADE_CHARACTER_PROFILES,
  TRADE_CHARACTERS,
  type Leverage,
  type TradeCharacter,
} from './trade-characters'
import {
  startCashOf,
  TARGET_EQUITY,
  targetOf,
  TICKS_PER_SECOND,
  TRADE_MODES,
  type TradeGame,
  type TradeMode,
} from './trade-engine'

/**
 * 판이 끝난 뒤의 기록·칭호와 공유 주소(`/event/kurumi/trade?r=…`). 칭호 문구는 locales
 * `event.kurumi.trade.title.<칭호>.name`·`.desc`에 있다(쿠루미 아닌 인물은 `title.<칭호>.<인물>.*` 덮어쓰기가 먼저).
 *
 * 무한 모드 칭호는 최고 잔고로 정한다 — 은퇴(개부자)는 `ENDLESS_TIERS`, 강제 청산은 그 인물의 개부자 기준
 * (쿠루미 2,000만 엔)을 넘겼을 때 `greedy`·`icarus`이고 그 아래면 3분 승부와 같은 청산 칭호다. 결과 카드에 보이는
 * 숫자가 칭호를 정한 숫자다.
 */

export const LIQUIDATED_TITLES = [
  'speedrun',
  'busted',
  'averager',
  'nfpVictim',
  'righteous',
  'rollercoaster',
  'donor',
] as const

export const RICH_TITLES = [
  'kurumiCarry',
  'nfpGod',
  'audGod',
  'miracle',
  'recovered',
] as const

/** 무한 모드 은퇴 등급 — 최고 잔고가 `min`엔 이상이면 그 칭호다. 낮은 등급부터 적는다. */
export const ENDLESS_TIERS = [
  { title: 'earlyRetire', min: TARGET_EQUITY },
  { title: 'okuAnt', min: 100_000_000 },
  { title: 'towerMansion', min: 1_000_000_000 },
  { title: 'audWhale', min: 10_000_000_000 },
  { title: 'sydneyBaron', min: 100_000_000_000 },
  { title: 'bojWatchlist', min: 1_000_000_000_000 },
  { title: 'nationalBudget', min: 100_000_000_000_000 },
  { title: 'yenItself', min: 1_000_000_000_000_000 },
] as const

export type EndlessTier = (typeof ENDLESS_TIERS)[number]['title']

/** 무한 모드에서 개부자 기준을 넘기고 강제 청산된 칭호 — 이카로스는 100억 엔, 욕심쟁이는 그 인물의 개부자 기준부터. */
const ICARUS_MIN = 10_000_000_000
const ENDLESS_FALL_TITLES = ['icarus', 'greedy'] as const

/** 3분 승부 최고 잔고의 상한 — 개부자 기준의 500배(쿠루미 100억 엔). */
const CLASSIC_PEAK_CAP = 500

/** 무한 모드 강제 청산에 나올 수 있는 칭호 — 고용지표가 없어 `nfpVictim`은 빠진다. */
const ENDLESS_LIQUIDATED_TITLES = [
  ...LIQUIDATED_TITLES.filter((title) => title !== 'nfpVictim'),
  ...ENDLESS_FALL_TITLES,
] as const

export const TRADE_TITLES = [
  ...LIQUIDATED_TITLES,
  ...RICH_TITLES,
  ...ENDLESS_TIERS.map((tier) => tier.title),
  ...ENDLESS_FALL_TITLES,
] as const

export type TradeTitle = (typeof TRADE_TITLES)[number]
export type TradeOutcome = 'liquidated' | 'rich'

/** 결과 화면·공유가 쓰는 한 판의 기록. */
export interface TradeRecord {
  character: TradeCharacter
  mode: TradeMode
  outcome: TradeOutcome
  leverage: Leverage
  /** 버틴 시간(초, 내림). */
  seconds: number
  /** 최고 평가 잔고(엔, 반올림). */
  peak: number
  title: TradeTitle
}

export interface TradeRecordDetail extends TradeRecord {
  trades: number
  averages: number
}

/** 이 최고 잔고의 은퇴 등급 — 2,000만 엔 아래면 null. */
export function endlessTierOf(peak: number): EndlessTier | null {
  return ENDLESS_TIERS.findLast((tier) => peak >= tier.min)?.title ?? null
}

/** 무한 모드 강제 청산의 높은 칭호 — 개부자 기준(`target`) 아래면 null(3분 승부와 같은 청산 칭호로 간다). */
function endlessFallOf(
  peak: number,
  target: number,
): (typeof ENDLESS_FALL_TITLES)[number] | null {
  if (peak >= ICARUS_MIN) return 'icarus'
  if (peak >= target) return 'greedy'
  return null
}

/** 칭호 — 위에서부터 먼저 맞는 것 하나. */
export function decideTitle(game: TradeGame): TradeTitle {
  const seconds = game.tick / TICKS_PER_SECOND
  const { stats } = game
  if (game.mode === 'endless') {
    const peak = stats.peakEquity
    if (game.status === 'rich') {
      return endlessTierOf(peak) ?? ENDLESS_TIERS[0].title
    }
    const fall = endlessFallOf(peak, targetOf(game))
    if (fall !== null) return fall
  } else if (game.status === 'rich') {
    if (stats.autoEntered) return 'kurumiCarry'
    if (game.endReason === 'final') return 'nfpGod'
    if (seconds < 60) return 'audGod'
    if (stats.averages >= 3) return 'miracle'
    return 'recovered'
  }
  if (seconds < 10) return 'speedrun'
  if (stats.dadSlipped) return 'busted'
  if (stats.averages >= 3) return 'averager'
  if (game.endReason === 'final') return 'nfpVictim'
  if (game.leverage === 1000) return 'righteous'
  if (stats.peakEquity >= startCashOf(game) * 2) return 'rollercoaster'
  return 'donor'
}

/** 끝난 판의 기록 — 아직 도는 판이면 null. */
export function recordOf(game: TradeGame): TradeRecordDetail | null {
  if (game.status === 'running') return null
  return {
    character: game.character,
    mode: game.mode,
    outcome: game.status,
    leverage: game.leverage,
    seconds: Math.floor(game.tick / TICKS_PER_SECOND),
    // 공유 값은 십진 정수라야 한다 — 무한 모드 잔고는 끝이 없어 이 값에서 멈춘다.
    peak: Math.min(Math.round(game.stats.peakEquity), Number.MAX_SAFE_INTEGER),
    title: decideTitle(game),
    trades: game.stats.trades,
    averages: game.stats.averages,
  }
}

/** 결과 문구 키 — 무한 모드의 개부자는 은퇴로 끝난 판이라 문구가 따로 있다. */
export function resultKeyOf(record: TradeRecord): TradeOutcome | 'retire' {
  return record.mode === 'endless' && record.outcome === 'rich'
    ? 'retire'
    : record.outcome
}

const OUTCOME_CODE: Record<TradeOutcome, string> = {
  liquidated: 'l',
  rich: 'r',
}

/**
 * 공유 쿼리 값 — `<결과 l|r>.<레버리지>.<초>.<최고 잔고>.<칭호>`(예: `l.1000.8.412000.speedrun`). 무한 모드는
 * 결과 기호 앞에 `e`가 붙는다(예: `er.25.512.3400000000.towerMansion`). 쿠루미 아닌 인물은 여섯째 조각에 인물
 * 키가 붙는다(예: `r.500.170.21000000.nfpGod.mebuki`) — 쿠루미 판 주소는 인물 고르기 전과 똑같다. 훈수 결과
 * 코드로도 쓰여 서버 형식(영문·숫자·점 64자 이내) 안에 든다(가장 긴 값도 64자 — 테스트가 지킨다).
 */
export function encodeRecord(record: TradeRecord): string {
  const parts = [
    `${record.mode === 'endless' ? 'e' : ''}${OUTCOME_CODE[record.outcome]}`,
    record.leverage,
    record.seconds,
    record.peak,
    record.title,
  ]
  if (record.character !== 'kurumi') parts.push(record.character)
  return parts.join('.')
}

/**
 * 이 인물·모드·결과에서 나올 수 있는 칭호. 무한 모드 은퇴는 개부자 기준 이상에서만 하니 그 기준이 든 등급부터다
 * (모치코 1억 엔은 `okuAnt`부터 — `earlyRetire`는 안 나온다).
 */
function allowedTitlesOf(record: TradeRecord): readonly TradeTitle[] {
  if (record.outcome === 'rich') {
    if (record.mode === 'endless') {
      const { target } = TRADE_CHARACTER_PROFILES[record.character]
      const lowest = ENDLESS_TIERS.findLastIndex((tier) => tier.min <= target)
      return ENDLESS_TIERS.slice(Math.max(lowest, 0)).map((tier) => tier.title)
    }
    return RICH_TITLES
  }
  return record.mode === 'endless'
    ? ENDLESS_LIQUIDATED_TITLES
    : LIQUIDATED_TITLES
}

/** 칭호가 요구하는 최고 잔고 — 은퇴 등급·이카로스·욕심쟁이(그 인물의 개부자 기준)만 있다. */
function titleMinOf(title: TradeTitle, target: number): number {
  if (title === 'icarus') return ICARUS_MIN
  if (title === 'greedy') return target
  return ENDLESS_TIERS.find((tier) => tier.title === title)?.min ?? 0
}

/**
 * 기록의 짝 — 레버리지가 그 인물의 보기에 있고, 결과·모드·인물과 칭호가 맞고, 개부자면 그 인물의 개부자 기준
 * 이상이고, 칭호가 정한 최고 잔고에 닿았다. 3분 승부는 3분 안·개부자 기준의 500배 안이다. 「의인」은 1000배
 * 청산에만 붙는다(`decideTitle`).
 */
function isConsistentRecord(record: TradeRecord): boolean {
  const { leverages, target } = TRADE_CHARACTER_PROFILES[record.character]
  if (!leverages.includes(record.leverage)) return false
  if (record.title === 'righteous' && record.leverage !== 1000) return false
  if (
    record.mode === 'classic' &&
    (record.seconds > 180 || record.peak > target * CLASSIC_PEAK_CAP)
  ) {
    return false
  }
  if (record.outcome === 'rich' && record.peak < target) return false
  if (record.peak < titleMinOf(record.title, target)) return false
  return allowedTitlesOf(record).includes(record.title)
}

const recordSchema = z
  .object({
    character: z.enum(TRADE_CHARACTERS),
    mode: z.enum(TRADE_MODES),
    outcome: z.enum(['liquidated', 'rich']),
    leverage: z.union(ALL_LEVERAGES.map((value) => z.literal(value))),
    seconds: z.number().int().min(0),
    peak: z.number().int().min(0),
    title: z.enum(TRADE_TITLES),
  })
  .refine(isConsistentRecord)

/** 숫자 칸 — 0 또는 0으로 시작하지 않는 십진 정수만(지수·소수·부호 없음). */
const INTEGER = /^(0|[1-9]\d*)$/

/**
 * 공유 쿼리 값을 읽는다 — 모양·범위·짝(결과·인물과 칭호)이 하나라도 어긋나면 null. 다섯 조각이면 쿠루미이고,
 * 여섯째 조각은 쿠루미 아닌 인물 키만 받는다(쿠루미 주소가 두 가지로 쓰이지 않게).
 */
export function decodeRecord(value: string): TradeRecord | null {
  const parts = value.split('.')
  if (parts.length !== 5 && parts.length !== 6) return null
  const [code, leverage, seconds, peak, title] = parts
  const character = parts.length === 6 ? parts[5] : 'kurumi'
  if (parts.length === 6 && character === 'kurumi') return null
  if (![leverage, seconds, peak].every((part) => INTEGER.test(part))) {
    return null
  }
  const outcomeCode = code.replace(/^e/, '')
  const parsed = recordSchema.safeParse({
    character,
    mode: code.startsWith('e') ? 'endless' : 'classic',
    outcome:
      outcomeCode === 'l'
        ? 'liquidated'
        : outcomeCode === 'r'
          ? 'rich'
          : undefined,
    leverage: Number(leverage),
    seconds: Number(seconds),
    peak: Number(peak),
    title,
  })
  return parsed.success ? parsed.data : null
}

/**
 * 게임 화면 주소 쿼리 — `r`은 친구가 공유한 결과다. 주소창에서 고칠 수 있는 값이라 깨졌으면 조용히 없는 것으로
 * 떨어진다(오류 화면이 될 이유가 없다). 값은 문자열 그대로 두고(다른 화면의 쿼리 타입과 섞이지 않게) 화면에서
 * `decodeRecord`로 읽는다.
 */
export const tradeSearchSchema = z.object({
  r: z
    .string()
    .max(80)
    .refine((value) => decodeRecord(value) !== null)
    .optional()
    .catch(undefined),
})
