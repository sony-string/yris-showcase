import { describe, expect, it } from 'vitest'
import {
  ANIME,
  AXIS_LETTERS,
  QUESTIONS,
  WATCH_TYPES,
  axisReadingsOf,
  badMatchOf,
  compatSummaryOf,
  compatibilityOf,
  decodeAnswers,
  encodeAnswers,
  goodMatchOf,
  revealedAnswers,
  scoreAnswers,
  sharedRecommendations,
  typeByCode,
  typeBySlug,
} from './watch-type-data'

describe('시청 유형 테스트 데이터', () => {
  it('유형은 16개이고 코드·슬러그가 겹치지 않는다', () => {
    expect(WATCH_TYPES).toHaveLength(16)
    expect(new Set(WATCH_TYPES.map((type) => type.code)).size).toBe(16)
    expect(new Set(WATCH_TYPES.map((type) => type.slug)).size).toBe(16)
  })

  it('네 축의 글자 조합 16가지가 전부 유형으로 있다', () => {
    const codes = new Set(WATCH_TYPES.map((type) => type.code))
    for (const a of AXIS_LETTERS[0])
      for (const b of AXIS_LETTERS[1])
        for (const c of AXIS_LETTERS[2])
          for (const d of AXIS_LETTERS[3])
            expect(codes.has(`${a}${b}${c}${d}`)).toBe(true)
  })

  it('문항은 12개이고 선택지마다 넷이며 가중치는 축 번호 0~3만 가리킨다', () => {
    expect(QUESTIONS).toHaveLength(12)
    for (const question of QUESTIONS) {
      expect(question.options).toHaveLength(4)
      for (const option of question.options) {
        expect(option.weights.length).toBeGreaterThan(0)
        for (const [axis, weight] of option.weights) {
          expect([0, 1, 2, 3]).toContain(axis)
          expect(weight).not.toBe(0)
        }
      }
    }
  })

  it('모든 축이 양쪽으로 기울 수 있다 — 한쪽 글자만 나오는 축이 없다', () => {
    for (const axis of [0, 1, 2, 3] as const) {
      let max = 0
      let min = 0
      for (const question of QUESTIONS) {
        const sums = question.options.map((option) =>
          option.weights
            .filter(([a]) => a === axis)
            .reduce((total, [, w]) => total + w, 0),
        )
        max += Math.max(...sums)
        min += Math.min(...sums)
      }
      expect(max).toBeGreaterThan(0)
      expect(min).toBeLessThan(0)
    }
  })

  it('답 묶음으로 유형 코드를 낸다 — 첫 선택지만 고르면 정주행·전개·떡밥·혼자 쪽이 많다', () => {
    const allFirst = QUESTIONS.map(() => 0)
    expect(scoreAnswers(allFirst)).toMatch(/^[BS][AE][TP][OC]$/)
    expect(scoreAnswers(allFirst)).toBe('BATO')
  })

  it('잘 맞는 유형은 끌리는 것만 반대이고, 안 맞는 유형은 네 축이 전부 반대다', () => {
    const afterglow = typeBySlug('afterglow-keeper')
    expect(afterglow).not.toBeNull()
    if (afterglow === null) return
    expect(goodMatchOf(afterglow).code).toBe('SATO')
    expect(badMatchOf(afterglow).code).toBe('BAPC')
  })

  it('궁합은 잘 맞는 짝이 100, 정반대 짝이 30이다', () => {
    const afterglow = typeBySlug('afterglow-keeper')
    if (afterglow === null) throw new Error('afterglow-keeper 유형이 없다')
    expect(compatibilityOf(afterglow, goodMatchOf(afterglow))).toBe(100)
    expect(compatibilityOf(afterglow, badMatchOf(afterglow))).toBe(30)
    expect(compatibilityOf(afterglow, afterglow)).toBe(93)
  })

  it('추천작은 유형마다 셋이고 전부 작품 표에 있으며, 같이 볼 작품은 겹치지 않는 셋이다', () => {
    for (const type of WATCH_TYPES) {
      expect(type.recommendations).toHaveLength(3)
      for (const key of type.recommendations) expect(ANIME[key]).toBeDefined()
    }
    const afterglow = typeBySlug('afterglow-keeper')
    if (afterglow === null) throw new Error('afterglow-keeper 유형이 없다')
    const shared = sharedRecommendations(afterglow, goodMatchOf(afterglow))
    expect(shared).toHaveLength(3)
    expect(new Set(shared.map((anime) => anime.key)).size).toBe(3)
  })

  it('유형마다 특징·행복·괴로움·자주 듣는 말이 있고, 닮은 캐릭터는 작품 이름·닮은 이유·1화 가이드 주소를 갖는다', () => {
    for (const type of WATCH_TYPES) {
      expect(type.traits.length).toBeGreaterThanOrEqual(4)
      expect(type.happy).not.toBe('')
      expect(type.sad).not.toBe('')
      expect(type.quote).not.toBe('')
      expect(type.character.animeTitle).not.toBe('')
      expect(type.character.why).not.toBe('')
      expect(type.character.guidePath).toBe(
        `/anime/${type.character.animeId}/guide/1/1`,
      )
    }
  })

  it('유형마다 결과 화면 그림과 공유 미리보기 그림 파일이 public에 있다', () => {
    // 파일 목록은 `node:fs`가 아니라 Vite의 `import.meta.glob`으로 본다 — 앱 tsconfig에 node 타입이 없다.
    const files = new Set(
      Object.keys(
        import.meta.glob([
          '/public/event/watch-type/types/*.webp',
          '/public/event/watch-type/og/*.png',
        ]),
      ),
    )
    for (const type of WATCH_TYPES) {
      expect(type.image).toBe(`/event/watch-type/types/${type.slug}.webp`)
      expect(files.has(`/public${type.image}`)).toBe(true)
      expect(files.has(`/public/event/watch-type/og/${type.slug}.png`)).toBe(
        true,
      )
    }
  })

  it('선택지마다 해석 한 줄이 있다', () => {
    for (const question of QUESTIONS)
      for (const option of question.options) expect(option.reading).not.toBe('')
  })

  it('추천 작품은 전부 그 작품의 1화 가이드로 간다', () => {
    for (const anime of Object.values(ANIME))
      expect(anime.path).toBe(`/anime/${anime.animeId}/guide/1/1`)
  })

  it('답 묶음은 문항마다 한 자리로 주소에 실리고, 모양이 틀리면 버린다', () => {
    const answers = QUESTIONS.map((_, index) => index % 4)
    expect(decodeAnswers(encodeAnswers(answers))).toEqual(answers)
    expect(decodeAnswers(undefined)).toBeNull()
    expect(decodeAnswers('abcd')).toBeNull()
    expect(decodeAnswers('e'.repeat(QUESTIONS.length))).toBeNull()
    expect(decodeAnswers('0'.repeat(QUESTIONS.length))).toBeNull()
  })

  it('내 답에서 보였어요는 유형 쪽으로 민 답만 서로 다른 축을 먼저 골라 최대 셋을 문항 순서대로 보여 준다', () => {
    const answers = QUESTIONS.map(() => 0)
    const endingFirst = typeByCode(scoreAnswers(answers))
    const revealed = revealedAnswers(endingFirst, answers)
    expect(revealed).toHaveLength(3)
    const indexes = revealed.map((item) => item.questionIndex)
    expect(indexes).toEqual([...indexes].sort((a, b) => a - b))
    // 점수가 같은 답이 많아도 서로 다른 축을 드러낸 답을 먼저 고른다 — 셋의 주된 축이 겹치지 않는다.
    const mainAxes = revealed.map(
      ({ option }) =>
        option.weights.reduce((best, current) =>
          Math.abs(current[1]) > Math.abs(best[1]) ? current : best,
        )[0],
    )
    expect(new Set(mainAxes).size).toBe(3)
    // 정반대 유형에게는 같은 답이 하나도 유형 쪽으로 밀지 않는다 — 고를 답이 줄거나 없다.
    for (const item of revealedAnswers(badMatchOf(endingFirst), answers))
      expect(
        item.option.weights.reduce(
          (total, [axis, weight]) =>
            total +
            (badMatchOf(endingFirst).code[axis] === AXIS_LETTERS[axis][0]
              ? weight
              : -weight),
          0,
        ),
      ).toBeGreaterThan(0)
  })

  it('성향 한 줄은 반반에 가까운 축(60% 미만)과 뚜렷한 축·아주 강한 축에 다른 문장을 쓴다', () => {
    const [weak, middle, strong] = [55, 68, 90].map(
      (percent) => axisReadingsOf([percent, 50, 50, 50])[0],
    )
    expect(weak.lean).toBe('B')
    expect(new Set([weak.line, middle.line, strong.line]).size).toBe(3)
    // 50 아래면 뒤 글자 쪽으로 기운다.
    expect(axisReadingsOf([30, 50, 50, 50])[0]).toMatchObject({
      lean: 'S',
      percent: 70,
    })
  })

  it('궁합 카드는 실제로 다른 축만 다르다고 하고, 잘 맞는 짝·정반대 짝이 아니면 가장 부딪히는 축의 조언을 쓴다', () => {
    const crier = typeBySlug('prepared-crier')
    const sharer = typeBySlug('scene-sharer')
    if (crier === null || sharer === null) throw new Error('유형이 없다')
    // 예습형 눈물러(BETO)와 명장면 전파자(SETC)는 속도·보는 방식 둘이 다르다.
    const summary = compatSummaryOf(crier, sharer)
    expect(summary.differ).toEqual([
      ['정주행파', '음미파'],
      ['혼자 보기', '같이 보기'],
    ])
    expect(summary.alike).toEqual(['감정파', '떡밥 수집'])
    expect(summary.line).not.toBe(crier.goodWhy)
    expect(summary.line).not.toBe(crier.badWhy)
    expect(compatSummaryOf(crier, goodMatchOf(crier)).line).toBe(crier.goodWhy)
    expect(compatSummaryOf(crier, badMatchOf(crier)).line).toBe(crier.badWhy)
  })

  it('모르는 슬러그는 null이다', () => {
    expect(typeBySlug('dragon')).toBeNull()
  })
})
