import { describe, expect, it } from 'vitest'
import { HEROINE_IDS, QUESTIONS } from './quiz-data'
import type { HeroineId } from './quiz-data'
import { pickResult, rankHeroines } from './quiz-score'

/** 문항마다 보기 하나씩 고른 모든 답 조합 — 5명 × 7문항이면 5^7 = 78,125가지다. */
function allAnswerSets(): HeroineId[][] {
  return QUESTIONS.reduce<HeroineId[][]>(
    (sets, question) =>
      sets.flatMap((set) =>
        question.options.map((option) => [...set, option.heroineId]),
      ),
    [[]],
  )
}

describe('rankHeroines', () => {
  it('고른 보기마다 그 히로인이 1점을 얻고 점수가 높은 순서로 선다', () => {
    expect(
      rankHeroines([
        'hisako',
        'arisu',
        'hisako',
        'arisu',
        'hisako',
        'komaro',
        'hisako',
      ]),
    ).toStrictEqual(['hisako', 'arisu', 'komaro', 'satomi', 'tan'])
  })

  it('동점이면 동점 히로인 중 가장 나중 문항에서 고른 히로인이 앞선다', () => {
    // 히사코·아리스·코마로가 2점씩 — 마지막으로 고른 문항이 코마로 7번, 아리스 5번, 히사코 2번이다.
    expect(
      rankHeroines([
        'hisako',
        'hisako',
        'arisu',
        'komaro',
        'arisu',
        'satomi',
        'komaro',
      ]).slice(0, 3),
    ).toStrictEqual(['komaro', 'arisu', 'hisako'])
  })

  it('한 번도 고르지 않은 히로인끼리는 등록 순서대로 뒤에 선다', () => {
    expect(rankHeroines(['satomi', 'satomi', 'satomi'])).toStrictEqual([
      'satomi',
      'hisako',
      'arisu',
      'komaro',
      'tan',
    ])
  })

  it('답이 하나도 없으면 던진다', () => {
    expect(() => rankHeroines([])).toThrow()
  })
})

describe('pickResult', () => {
  it('1위와 2위 히로인을 돌려준다', () => {
    expect(
      pickResult([
        'hisako',
        'arisu',
        'hisako',
        'arisu',
        'hisako',
        'komaro',
        'hisako',
      ]),
    ).toStrictEqual({ winner: 'hisako', runnerUp: 'arisu' })
  })

  it('세 명 이상이 동점이어도 가장 나중 문항에서 고른 동점 히로인이 1위다', () => {
    // 코마로·사토미·히사코가 2점씩 — 가장 나중은 7번 문항의 코마로, 그다음은 6번 문항의 히사코다.
    expect(
      pickResult([
        'komaro',
        'satomi',
        'hisako',
        'satomi',
        'arisu',
        'hisako',
        'komaro',
      ]),
    ).toStrictEqual({ winner: 'komaro', runnerUp: 'hisako' })
  })

  it('점수가 가장 높은 히로인은 나중 문항의 동점 아닌 히로인보다 앞선다', () => {
    expect(
      pickResult([
        'arisu',
        'arisu',
        'arisu',
        'komaro',
        'komaro',
        'hisako',
        'satomi',
      ]),
    ).toStrictEqual({ winner: 'arisu', runnerUp: 'komaro' })
  })
})

describe('아무렇게나 답했을 때', () => {
  it('모든 답 조합(5^7)을 따지면 다섯 명이 똑같은 수만큼 1위가 된다', () => {
    const sets = allAnswerSets()
    const wins = new Map<HeroineId, number>()
    for (const answers of sets) {
      const { winner } = pickResult(answers)
      wins.set(winner, (wins.get(winner) ?? 0) + 1)
    }

    expect(sets).toHaveLength(5 ** QUESTIONS.length)
    expect(HEROINE_IDS.map((id) => wins.get(id))).toStrictEqual(
      HEROINE_IDS.map(() => sets.length / HEROINE_IDS.length),
    )
  })

  it('탄도 1위가 되고, 다른 후보가 1위일 때 2위로도 나온다', () => {
    expect(
      pickResult(['tan', 'tan', 'hisako', 'tan', 'arisu', 'tan', 'komaro']),
    ).toStrictEqual({ winner: 'tan', runnerUp: 'komaro' })
    expect(
      pickResult(['arisu', 'tan', 'arisu', 'tan', 'arisu', 'satomi', 'tan']),
    ).toStrictEqual({ winner: 'tan', runnerUp: 'arisu' })
    expect(
      pickResult([
        'satomi',
        'tan',
        'satomi',
        'tan',
        'satomi',
        'hisako',
        'komaro',
      ]),
    ).toStrictEqual({ winner: 'satomi', runnerUp: 'tan' })
  })
})
