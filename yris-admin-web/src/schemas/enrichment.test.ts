import { describe, expect, it } from 'vitest'
import {
  enrichmentCandidatePageSchema,
  enrichmentCandidateSchema,
} from './enrichment'

/**
 * 카드 행 스키마 — SPEC-FDH-143-web §7 태스크 1~3 체크포인트.
 *
 * 계약이 값을 하나 늘리거나 키를 하나 더해도 쪽이 파싱에서 죽지 않는 것이 이 스키마의 존재
 * 이유다(ARCH §5). 반대로 판정 축은 서버가 만든 값이라 갈리면 통과시키지 않는다.
 */

const FULL_ROW = {
  candidateId: 'e0000000-0000-4000-8000-000000000001',
  episodeN: 1,
  targetLabel: '1화 · 별을 줍는 아이',
  blockType: 'ability-table',
  confidenceScore: 0.912,
  thresholdT: 0.85,
  candidateContent: '루카의 별빛 감응은 달빛 아래에서만 배율이 두 배가 된다.',
  candidatePayload: {
    content: '루카의 별빛 감응',
    block_type: 'ability-table',
  },
  citationLines: [12, 48],
  entityRefs: ['21:character:luca'],
  conditionLineCite: true,
  conditionConfidence: true,
  conditionNoForwardBleed: true,
  conditionHarness: false,
  conditionNoNewEntity: true,
  harnessStopReason: 'k_reached',
  harnessFindings: [
    {
      criterion: 'naming-consistency',
      target: '본문 2문장',
      reason: "'쇠금봉'은 '금쇄봉'의 오기로 보인다",
      evidence_line: 48,
    },
  ],
  decision: 'none',
}

describe('enrichmentCandidateSchema', () => {
  it('칸 18종이 모두 찬 행을 그대로 통과시킨다', () => {
    const parsed = enrichmentCandidateSchema.parse(FULL_ROW)

    expect(Object.keys(parsed)).toHaveLength(18)
    expect(parsed.candidatePayload).toStrictEqual(FULL_ROW.candidatePayload)
    expect(parsed.citationLines).toStrictEqual([12, 48])
    expect(parsed.conditionHarness).toBe(false)
  })

  it('빈 값 여덟 갈래를 원값 그대로 통과시킨다 — 하나로 뭉치지 않는다', () => {
    const parsed = enrichmentCandidateSchema.parse({
      ...FULL_ROW,
      targetLabel: null,
      confidenceScore: null,
      thresholdT: null,
      candidateContent: '',
      citationLines: [],
      entityRefs: [],
      harnessStopReason: null,
      harnessFindings: [],
    })

    expect(parsed.targetLabel).toBeNull()
    expect(parsed.confidenceScore).toBeNull()
    expect(parsed.thresholdT).toBeNull()
    expect(parsed.candidateContent).toBe('')
    expect(parsed.citationLines).toStrictEqual([])
    expect(parsed.entityRefs).toStrictEqual([])
    expect(parsed.harnessStopReason).toBeNull()
    expect(parsed.harnessFindings).toStrictEqual([])
  })

  it('미지 blockType·미지 harnessStopReason도 원값으로 통과한다', () => {
    const parsed = enrichmentCandidateSchema.parse({
      ...FULL_ROW,
      blockType: 'future-block',
      harnessStopReason: 'future_stop',
    })

    expect(parsed.blockType).toBe('future-block')
    expect(parsed.harnessStopReason).toBe('future_stop')
  })

  it('하네스 지적의 evidence_line 이 null 이어도 통과한다 — 밑줄 이름 그대로다', () => {
    const parsed = enrichmentCandidateSchema.parse({
      ...FULL_ROW,
      harnessFindings: [
        {
          criterion: 'citation-scope',
          target: '본문 전체',
          reason: '근거 줄이 지목되지 않았다',
          evidence_line: null,
        },
      ],
    })

    expect(parsed.harnessFindings[0].evidence_line).toBeNull()
    expect(parsed.harnessFindings[0].criterion).toBe('citation-scope')
  })

  it('계약이 더한 미지 키는 지적 안팎 어디에 있어도 파싱을 깨지 않는다', () => {
    const parsed = enrichmentCandidateSchema.parse({
      ...FULL_ROW,
      futureColumn: 'ignored',
      harnessFindings: [
        {
          criterion: 'safety',
          target: '본문 1문장',
          reason: '다음 회차 전개가 섞여 있다',
          evidence_line: 21,
          severity: 'high',
        },
      ],
    })

    expect(parsed.harnessFindings[0].severity).toBe('high')
    expect(parsed).not.toHaveProperty('futureColumn')
  })

  it('판정 축은 어휘 밖 값을 통과시키지 않는다 — 카드 자격이 통째로 틀어진다', () => {
    expect(() =>
      enrichmentCandidateSchema.parse({ ...FULL_ROW, decision: 'approve' }),
    ).toThrow()
  })
})

describe('enrichmentCandidatePageSchema', () => {
  it('쪽 봉투 네 칸을 읽는다 — 쪽 크기는 서버가 접은 실효값이다', () => {
    const parsed = enrichmentCandidatePageSchema.parse({
      items: [FULL_ROW],
      page: 2,
      size: 20,
      totalCount: 121,
    })

    expect(parsed.items).toHaveLength(1)
    expect(parsed.size).toBe(20)
    expect(parsed.totalCount).toBe(121)
  })

  it('빈 쪽도 통과한다 — 전체 건수 0이 「큐가 실제로 비었다」의 성립 형태다', () => {
    const parsed = enrichmentCandidatePageSchema.parse({
      items: [],
      page: 1,
      size: 20,
      totalCount: 0,
    })

    expect(parsed.items).toStrictEqual([])
    expect(parsed.totalCount).toBe(0)
  })
})
