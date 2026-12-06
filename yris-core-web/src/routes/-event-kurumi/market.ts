import type { KurumiMarket, MarketIndex } from '@/schemas/event-kurumi'

/**
 * 「오늘의 시장」 화면 계산 — 어떤 지수를 그릴지, 등락 방향, 헤드라인 구간, 숫자·시각 모양. 화면과 떼어 둔
 * 순수 함수라 서버 값이 바뀌어도 여기만 본다.
 */

/** 화면이 그리는 지수 — 이 순서로 그린다. 서버가 다른 지수를 더 실어도 무시한다. */
export const MARKET_INDEX_CODES = ['KOSPI', 'KOSDAQ'] as const

export type MarketIndexCode = (typeof MARKET_INDEX_CODES)[number]

export type MarketDirection = 'up' | 'down' | 'flat'

/** 헤드라인 구간 — 기준 지수(코스피, 없으면 코스닥)의 등락률로 고른다. */
export type MarketMood = 'bigDown' | 'down' | 'flat' | 'up' | 'bigUp'

/** 이 폭(%) 안이면 보합 헤드라인, 이 폭 이상이면 「크게」 헤드라인이다. */
const FLAT_BAND = 0.3
const BIG_MOVE = 1.5

export interface KnownMarketIndex extends MarketIndex {
  code: MarketIndexCode
}

function isKnownIndex(index: MarketIndex): index is KnownMarketIndex {
  return (MARKET_INDEX_CODES as readonly string[]).includes(index.code)
}

/** 화면이 아는 지수만 정해진 순서로 — 같은 이름이 둘이면 앞의 것. */
export function pickMarketIndices(market: KurumiMarket): KnownMarketIndex[] {
  return MARKET_INDEX_CODES.flatMap((code) => {
    const found = market.indices.find(
      (index): index is KnownMarketIndex =>
        isKnownIndex(index) && index.code === code,
    )
    return found === undefined ? [] : [found]
  })
}

export function marketDirection(change: number): MarketDirection {
  if (change > 0) return 'up'
  if (change < 0) return 'down'
  return 'flat'
}

export function marketMood(changeRate: number): MarketMood {
  if (changeRate <= -BIG_MOVE) return 'bigDown'
  if (changeRate < -FLAT_BAND) return 'down'
  if (changeRate <= FLAT_BAND) return 'flat'
  if (changeRate < BIG_MOVE) return 'up'
  return 'bigUp'
}

/** 소수 둘째 자리까지, 언어별 자릿수 구분 — 부호는 붙이지 않는다(방향은 ▲·▼가 맡는다). */
export function formatMarketNumber(value: number, language: string): string {
  return Math.abs(value).toLocaleString(language, {
    minimumFractionDigits: 2,
    maximumFractionDigits: 2,
  })
}

/** 기준 시각 — 기기 시간대와 상관없이 한국 시각으로(「10월 29일 14:20」). */
export function formatMarketTime(asOf: string, language: string): string {
  return new Intl.DateTimeFormat(language, {
    timeZone: 'Asia/Seoul',
    month: 'long',
    day: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
    hourCycle: 'h23',
  }).format(new Date(asOf))
}
