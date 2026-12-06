import { HEROINE_IDS } from './quiz-data'
import type { HeroineId } from './quiz-data'

/**
 * 히로인 순위 — 고른 보기 하나가 그 히로인 +1점이고, 점수가 높은 순서다.
 *
 * 동점이면 동점인 히로인 가운데 가장 나중 문항(마지막 → 1번 거꾸로)에서 고른 히로인이 앞선다. 한 번도 고르지
 * 않은 히로인끼리(0점)는 등록 순서(`HEROINE_IDS`)대로 뒤에 선다. 답은 문항 순서대로 받는다(`answers[0]` =
 * 1번 문항). 1위는 늘 1점 이상이라 등록 순서로 정해지는 일이 없다.
 */
export function rankHeroines(answers: readonly HeroineId[]): HeroineId[] {
  if (answers.length === 0) {
    throw new Error('답이 하나도 없어 결과를 낼 수 없어요')
  }
  const scores = new Map<HeroineId, number>()
  const lastPicked = new Map<HeroineId, number>()
  for (const [index, id] of answers.entries()) {
    scores.set(id, (scores.get(id) ?? 0) + 1)
    lastPicked.set(id, index)
  }
  return [...HEROINE_IDS].sort(
    (a, b) =>
      (scores.get(b) ?? 0) - (scores.get(a) ?? 0) ||
      (lastPicked.get(b) ?? -1) - (lastPicked.get(a) ?? -1),
  )
}

/** 결과 — 1위 히로인과 2위 히로인. */
export function pickResult(answers: readonly HeroineId[]): {
  winner: HeroineId
  runnerUp: HeroineId
} {
  const [winner, runnerUp] = rankHeroines(answers)
  return { winner, runnerUp }
}
