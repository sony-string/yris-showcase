import { describe, expect, it } from 'vitest'
import {
  factEvidenceSchema,
  factFieldRuleSchema,
  factPageSchema,
  factRemovalRequestSchema,
} from './fact-list'
import { pendingCommandSchema } from './pending-command'

const FACT = {
  episode: 7,
  foldKey: 'eren',
  ordinal: 1,
  sameKeyCount: 1,
  kind: 'resurrect',
  lane: 'spinoff',
  fillerArcId: null,
  payload: {},
  itemDigests: {},
  origin: { kind: 'imported', version: null, extractedAt: null },
  risk: {
    state: 'rescored',
    forwardBleed: false,
    hallucination: false,
    hallucinationClaims: [{ claim: 'x' }],
  },
  editable: true,
  removable: { item: true, fact: true, subject: true },
  usage: {
    viewCount: 0,
    firstBoundary: null,
    useKinds: ['banner'],
    unknownViewCount: 0,
  },
}

describe('factPageSchema', () => {
  it('계약이 늘린 종류·상태 글자와 널 칸을 그대로 받고 빠진 목록은 빈 배열로 채운다', () => {
    const parsed = factPageSchema.parse({
      subjects: [
        {
          block: 'spinoff-notes',
          subjectKey: 'eren',
          labelEn: 'Eren',
          labelKo: null,
          foldKeys: ['eren'],
          hasRisk: false,
          firstEpisode: 7,
          facts: [FACT],
        },
      ],
      entityNames: { eren: { en: 'Eren', ko: null } },
      requiredBlockFacts: {},
      summary: {
        pendingSourceCommandCount: 0,
        failedSourceCommandCount: 0,
        readOnlyHiddenCount: 0,
      },
      nextCursor: null,
    })

    expect(parsed.subjects[0].facts[0]).toStrictEqual({
      ...FACT,
      nonRemovableItemPaths: [],
      pendingCommands: [],
    })
    expect(parsed.nextCursor).toBe(null)
  })
})

describe('factEvidenceSchema', () => {
  it('위키 없는 근거와 문장 없는 근거를 받는다', () => {
    const evidence = {
      episode: 9,
      block: 'timeline',
      foldKey: 't',
      ordinal: 1,
      evidenceKind: 'synopsis_sentences',
      plotBasis: null,
      state: 'source_changed',
      preCorrection: false,
      lines: null,
      wiki: null,
      enrichment: null,
    }

    expect(factEvidenceSchema.parse(evidence)).toStrictEqual(evidence)
  })
})

describe('factFieldRuleSchema', () => {
  it('허용 값이 없으면 빈 배열로 읽는다', () => {
    const parsed = factFieldRuleSchema.parse({
      itemPath: '',
      field: 'note',
      valueKind: 'text',
      editable: true,
      allowedValues: null,
      allowEmpty: false,
      minItems: null,
      maxItems: null,
      topic: false,
      labelKo: null,
    })

    expect(parsed.allowedValues).toStrictEqual([])
  })
})

describe('factRemovalRequestSchema', () => {
  const fact = {
    episode: 7,
    block: 'character-graph',
    foldKey: 'eren',
    ordinal: 1,
  }

  it('항목 단위만 경로와 지문을 싣는다', () => {
    expect(
      factRemovalRequestSchema.safeParse({ unit: 'fact', fact, reason: '중복' })
        .success,
    ).toBe(true)
    expect(
      factRemovalRequestSchema.safeParse({
        unit: 'fact',
        fact,
        itemPath: 'characters.0',
        itemDigest: 'a'.repeat(64),
        reason: '중복',
      }).success,
    ).toBe(false)
  })

  it('다시 맞붙은 교전 키와 빈 사유는 거절한다', () => {
    expect(
      factRemovalRequestSchema.safeParse({
        unit: 'subject',
        fact: { ...fact, foldKey: 'battle#2' },
        reason: '중복',
      }).success,
    ).toBe(false)
    expect(
      factRemovalRequestSchema.safeParse({ unit: 'fact', fact, reason: '  ' })
        .success,
    ).toBe(false)
  })
})

describe('pendingCommandSchema', () => {
  it('새 칸이 없는 옛 응답도 null 기본값으로 읽는다', () => {
    const row = {
      commandId: 'cmd-1',
      commandType: 'block_regen',
      targetLabel: '12화 · KO · 인물 관계도',
      createdAt: '2026-08-13T05:20:00Z',
    }

    expect(pendingCommandSchema.parse(row)).toStrictEqual({
      ...row,
      actorName: null,
      sourceFact: null,
      digestFailure: null,
    })
  })
})
