import { describe, expect, it } from 'vitest'
import {
  MAX_POINTS,
  SAITAMA_TOTAL,
  WRITTEN_BANK,
  WRITTEN_COUNT,
  disasterLevelOf,
  drawWritten,
  gradeOf,
  isAlternateStep,
  jumpAccuracy,
  jumpMeters,
  jumpPoints,
  jumpTotalMeters,
  memberNumberOf,
  punchPoints,
  rankOf,
  reactionPoints,
  sidePoints,
  strengthsOf,
  totalPoints,
} from './hero-rank-data'

/** 늘 같은 순서를 내는 난수 — 테스트가 섞기 결과를 고정한다. */
function fixedRandom(seed = 0.37) {
  let value = seed
  return () => {
    value = ((value * 9301 + 49297) % 233280) / 233280
    return value
  }
}

describe('체력 시험 점수', () => {
  it('펀치 측정은 20회까지 0점, 90회부터 만점이다', () => {
    expect(punchPoints(20)).toBe(0)
    expect(punchPoints(55)).toBe(10)
    expect(punchPoints(90)).toBe(MAX_POINTS.punch)
    expect(punchPoints(150)).toBe(MAX_POINTS.punch)
  })

  it('반응 속도는 200ms 이하면 만점, 600ms 이상이면 0점이다', () => {
    expect(reactionPoints(180)).toBe(MAX_POINTS.reaction)
    expect(reactionPoints(400)).toBe(10)
    expect(reactionPoints(1000)).toBe(0)
  })

  it('멀리뛰기는 한가운데(0.5)에서 멈추면 정확도 1·3.2m, 양 끝이면 0·1.2m다', () => {
    expect(jumpAccuracy(0.5)).toBe(1)
    expect(jumpAccuracy(0)).toBe(0)
    expect(jumpAccuracy(1)).toBe(0)
    expect(jumpMeters(1)).toBe(3.2)
    expect(jumpMeters(0)).toBe(1.2)
  })

  it('멀리뛰기는 두 번 뛴 거리를 더하고, 합계 2.4m면 0점·6.0m 이상이면 만점이다', () => {
    expect(jumpTotalMeters([1, 0.5])).toBe(5.4)
    expect(jumpPoints([0.9, 0.9])).toBe(MAX_POINTS.jump)
    expect(jumpPoints([1, 1])).toBe(MAX_POINTS.jump)
    expect(jumpPoints([1, 0.5])).toBe(12.5)
    expect(jumpPoints([0, 0])).toBe(0)
  })

  it('반복옆뛰기는 왼쪽·오른쪽을 번갈아 누를 때만 한 번으로 치고, 15회까지 0점·100회면 만점이다', () => {
    expect(isAlternateStep(null, 'left')).toBe(true)
    expect(isAlternateStep('left', 'right')).toBe(true)
    expect(isAlternateStep('right', 'right')).toBe(false)
    expect(sidePoints(15)).toBe(0)
    expect(sidePoints(70)).toBe(9.7)
    expect(sidePoints(100)).toBe(MAX_POINTS.side)
    expect(sidePoints(130)).toBe(MAX_POINTS.side)
  })

  it('배점을 다 더하면 100점이다', () => {
    expect(
      Object.values(MAX_POINTS).reduce((sum, value) => sum + value, 0),
    ).toBe(100)
  })
})

describe('등급·순위', () => {
  it('95점 이상 S급, 85점 이상 A급, 75점 이상 B급, 70점 이상 C급, 그 아래는 불합격이다', () => {
    expect(gradeOf(100)).toBe('S')
    expect(gradeOf(95)).toBe('S')
    expect(gradeOf(94.9)).toBe('A')
    expect(gradeOf(85)).toBe('A')
    expect(gradeOf(80)).toBe('B')
    expect(gradeOf(70)).toBe('C')
    expect(gradeOf(69.9)).toBe('fail')
  })

  it('순위는 등급 최저점이면 그 등급의 맨 끝, 최고점이면 1위이고 불합격은 순위가 없다', () => {
    expect(rankOf(75)).toBe(100)
    expect(rankOf(84.9)).toBe(1)
    expect(rankOf(82.3)).toBe(27)
    expect(rankOf(70)).toBe(400)
    expect(rankOf(100)).toBe(1)
    expect(rankOf(50)).toBeNull()
  })
})

describe('회원증', () => {
  const scores = { punch: 4, reaction: 20, jump: 9, side: 9, written: 24 }

  it('특기는 만점 대비 가장 잘한 체력 시험, 보완 과제는 가장 못한 시험이다', () => {
    expect(strengthsOf(scores)).toEqual({ best: 'reaction', worst: 'punch' })
  })

  it('넷이 고르면 특기·보완 과제를 꼽지 않는다', () => {
    expect(
      strengthsOf({
        punch: 10,
        reaction: 10,
        jump: 7.5,
        side: 7.5,
        written: 0,
      }),
    ).toBeNull()
  })

  it('맡길 수 있는 재해 레벨은 C급 늑대부터 S급 용까지고, 불합격은 없다', () => {
    expect(disasterLevelOf('C')).toBe('wolf')
    expect(disasterLevelOf('B')).toBe('tiger')
    expect(disasterLevelOf('A')).toBe('demon')
    expect(disasterLevelOf('S')).toBe('dragon')
    expect(disasterLevelOf('fail')).toBeNull()
  })

  it('회원 번호는 등급 글자와 순위 네 자리이고, 불합격은 번호가 없다', () => {
    expect(memberNumberOf(82.3)).toBe('B-0027')
    expect(memberNumberOf(50)).toBeNull()
  })

  it('사이타마의 입회 시험 총점은 71점이라 C급이다', () => {
    expect(gradeOf(SAITAMA_TOTAL)).toBe('C')
  })

  it('총점은 다섯 시험 점수의 합을 소수 한 자리로 낸다', () => {
    expect(totalPoints(scores)).toBe(66)
  })
})

describe('필기 문제', () => {
  it('문제 은행의 문제마다 선택지 넷이 서로 다르다', () => {
    for (const question of WRITTEN_BANK) {
      expect(new Set(question.options).size).toBe(4)
    }
    expect(new Set(WRITTEN_BANK.map((question) => question.id)).size).toBe(
      WRITTEN_BANK.length,
    )
  })

  it('한 판에 서로 다른 다섯 문제를 뽑고, 섞은 선택지에서 정답 자리를 바로 가리킨다', () => {
    const drawn = drawWritten(fixedRandom())
    expect(drawn).toHaveLength(WRITTEN_COUNT)
    expect(new Set(drawn.map((entry) => entry.question.id)).size).toBe(
      WRITTEN_COUNT,
    )
    for (const entry of drawn) {
      expect(entry.options[entry.answerIndex]).toBe(entry.question.options[0])
    }
  })
})
