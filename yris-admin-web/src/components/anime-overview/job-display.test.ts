import { describe, expect, it } from 'vitest'
import type { StageState } from '@/schemas/anime-overview'
import {
  buildStageViews,
  describeJobType,
  describeStage,
  formatEpisodeRange,
  formatJobType,
} from './job-display'

const done: StageState = {
  status: 'done',
  unitCount: 0,
  isolatedCount: 0,
  succeededCount: 0,
}
const NINE = [
  'collect',
  'mapping_validate',
  'subtitle_derive',
  'extract',
  'reconcile',
  'score',
  'enrich',
  'process',
  'materialize',
]

describe('buildStageViews', () => {
  it('사실만 반영은 돌지 않는 여섯 단계를 건너뜀으로 표시한다', () => {
    const views = buildStageViews(
      Object.fromEntries(NINE.map((key) => [key, done])),
      'fact_apply',
    )

    expect(
      views.filter((view) => view.isSkipped).map((view) => view.key),
    ).toStrictEqual([
      'collect',
      'mapping_validate',
      'subtitle_derive',
      'extract',
      'reconcile',
      'enrich',
    ])
  })

  it('증분 잡은 건너뜀이 없고 모르는 단계는 아는 단계 뒤에 붙는다', () => {
    const views = buildStageViews(
      { extra: done, ...Object.fromEntries(NINE.map((key) => [key, done])) },
      'incremental',
    )

    expect(views.some((view) => view.isSkipped)).toBe(false)
    expect(views.map((view) => view.key).at(-1)).toBe('extra')
  })
})

describe('describeJobType', () => {
  it('사실만 반영만 이름을 붙이고 나머지는 원래 글자다', () => {
    expect(describeJobType('fact_apply')).toBe('사실만 반영')
    expect(describeJobType('incremental')).toBe('incremental')
    expect(formatJobType('fact_apply')).toBe('fact_apply · 사실만 반영')
    expect(formatJobType('onboarding')).toBe('onboarding')
  })

  it('사실만 반영의 물질화 단계와 범위는 그 유형의 글로 부른다', () => {
    expect(describeStage('materialize', 'fact_apply')).toBe('다시 만들 뷰 기록')
    expect(describeStage('materialize', 'incremental')).toBe('물질화')
    expect(formatEpisodeRange(null, true, 'fact_apply')).toBe(
      '회차 없음(사실만 반영)',
    )
  })
})
