import type { NicknameReviewRow } from '@/schemas/nickname-reviews'

/**
 * 점수 표시와 단계 — 칸마다 **판정 당시 그 질문의 기준값** 대비로 칠한다(LD-4).
 *
 * - 높음: 기준값의 80% 이상(기준값 0.70이면 0.56 이상) — 빨강
 * - 주의: 기준값의 절반 이상(0.35 이상) — 주황
 * - 낮음: 그 아래 — 칠하지 않는다
 *
 * 기준값 이상(저장이 막히는 점수)은 여기 오지 않는 것이 정상이지만, 기준값이 나중에 내려가면 올 수
 * 있다 — 그때도 높음으로 둔다.
 *
 * **비교는 화면에 보이는 소수 둘째 자리 값으로 한다.** 원값으로 가르면 「0.56」으로 보이는 0.5599가
 * 주의로 칠해져 화면과 어긋난다. 그래서 점수·경계 모두 100배 정수로 비교한다. 점수(NUMERIC(5,4))와
 * 기준값(NUMERIC(4,3))은 먼저 정수 자리로 옮긴 뒤 나눠, 부동소수 곱셈(0.7 × 0.8 = 0.5599…)이 경계를
 * 흔들지 않게 한다.
 */

export type ScoreTier = 'high' | 'caution' | 'low'

/** 점수 칸의 질문 — 응답 `thresholds` 키와 같고, 이 순서가 열 순서다. */
export const REVIEW_QUESTIONS = [
  'inappropriate',
  'political',
  'impersonation',
] as const

export type ReviewQuestion = (typeof REVIEW_QUESTIONS)[number]

/** 단계 경계 — 기준값에 곱하는 백분율. */
const HIGH_PERCENT = 80
const CAUTION_PERCENT = 50

/** 소수 둘째 자리로 반올림한 값의 100배 정수. 넷째 자리 정수로 먼저 옮겨 반올림이 흔들리지 않는다. */
function hundredths(value: number): number {
  return Math.round(Math.round(value * 10000) / 100)
}

/** 표시 글자 — 소수 둘째 자리(`0.20`). 점수와 기준값이 같이 쓴다. */
export function scoreText(score: number): string {
  return (hundredths(score) / 100).toFixed(2)
}

/** `round(기준값 × 100 × 비율)` — 기준값을 셋째 자리 정수로 옮긴 뒤 계산한다. */
function boundary(threshold: number, percent: number): number {
  return Math.round((Math.round(threshold * 1000) * percent) / 1000)
}

export function scoreTier(score: number, threshold: number): ScoreTier {
  // 기준값이 0 이하이면 비율이 성립하지 않는다 — 칠하지 않는다.
  if (!(threshold > 0)) return 'low'
  const value = hundredths(score)
  if (value >= boundary(threshold, HIGH_PERCENT)) return 'high'
  if (value >= boundary(threshold, CAUTION_PERCENT)) return 'caution'
  return 'low'
}

/**
 * 최고 점수를 낸 질문 — 최고 점수 칸은 이 질문의 기준값으로 칠한다. 같은 점수의 질문이 둘 이상이면
 * 기준값이 낮은 쪽(더 엄한 쪽), 그마저 같으면 열 순서가 앞인 쪽이다. 점수가 `maxScore`와 같은 질문이
 * 없으면(계약 위반) `null` — 그 칸은 칠하지 않는다.
 */
export function maxScoreQuestion(
  row: Pick<NicknameReviewRow, ReviewQuestion | 'maxScore' | 'thresholds'>,
): ReviewQuestion | null {
  let found: ReviewQuestion | null = null
  for (const question of REVIEW_QUESTIONS) {
    if (row[question] !== row.maxScore) continue
    if (found === null || row.thresholds[question] < row.thresholds[found]) {
      found = question
    }
  }
  return found
}

/** 단계 이름 — 색을 못 보는 사람에게 같은 뜻을 읽어 준다. 낮음은 말하지 않는다. */
export const TIER_LABELS: Record<ScoreTier, string | null> = {
  high: '높음',
  caution: '주의',
  low: null,
}

/**
 * 단계 색 — Astryx 브리지 토큰(`bg-*-subtle`·`text-*-vivid`)만 쓴다. hex 금지.
 * 낮음은 회색 글자로 가라앉혀 칠한 칸이 눈에 먼저 들어오게 한다.
 */
export const TIER_CLASSES: Record<ScoreTier, string> = {
  high: 'bg-red-subtle text-red-vivid font-bold',
  caution: 'bg-orange-subtle text-orange-vivid font-bold',
  low: 'text-secondary',
}
