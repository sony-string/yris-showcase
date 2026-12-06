import { describe, expect, it } from 'vitest'
import {
  reviewQueuePageSchema,
  reviewViewDetailSchema,
  viewVersionListSchema,
} from './review'

const DETAIL_BASE = {
  status: 'validated',
  payload: { view: { epNum: 1 } },
  payloadLen: 42,
  signals: { forwardBleed: false, harness: true },
  gate1Passed: true,
  gate2Passed: true,
  reasons: {},
  quality: { decision: null, stopReason: null, findings: [] },
  maskTokenCount: 0,
  maskedSurfaces: [],
  pendingCommandCount: 0,
  quarantineConfirmedBy: null,
  quarantineConfirmedAt: null,
  generatedTraceUrl: null,
  cardTargets: [],
}

describe('reviewQueuePageSchema', () => {
  it('뷰가 없는 작품은 maxBoundary가 null이다', () => {
    const parsed = reviewQueuePageSchema.parse({ maxBoundary: null, items: [] })

    expect(parsed.maxBoundary).toBe(null)
  })

  it('계약이 늘린 블록 종류·상태 문자열도 그대로 통과시킨다', () => {
    const parsed = reviewQueuePageSchema.parse({
      maxBoundary: 3,
      items: [
        {
          viewKey: '12:3:ko:spinoff-notes',
          blockType: 'spinoff-notes',
          status: 'quarantined',
          signalCount: 0,
          isBatchApprovable: false,
        },
      ],
    })

    expect(parsed.items[0]).toStrictEqual({
      viewKey: '12:3:ko:spinoff-notes',
      blockType: 'spinoff-notes',
      status: 'quarantined',
      signalCount: 0,
      isBatchApprovable: false,
      rebuildPending: false,
      rebuildPendingAt: null,
      rebuildPendingOrigin: null,
      revisitView: false,
    })
  })
})

describe('reviewViewDetailSchema', () => {
  it('다시 만들어질 까닭과 다시 볼 뷰가 없는 옛 응답은 null·거짓으로 읽는다', () => {
    const parsed = reviewViewDetailSchema.parse(DETAIL_BASE)

    expect([parsed.rebuildPendingOrigin, parsed.revisitView]).toStrictEqual([
      null,
      false,
    ])
  })

  it('모르는 신호 키가 섞여 있어도 상세가 파싱된다', () => {
    const parsed = reviewViewDetailSchema.parse({
      ...DETAIL_BASE,
      signals: { ...DETAIL_BASE.signals, sourceDrift: true },
    })

    expect(parsed.signals.sourceDrift).toBe(true)
  })

  it('사람 수정본 값이 없으면 거짓으로 읽는다', () => {
    const parsed = reviewViewDetailSchema.parse(DETAIL_BASE)

    expect(parsed.adminEdited).toBe(false)
  })

  it('카드 지목 행은 근원 축과 근원 방식 가능 여부를 읽는다', () => {
    const parsed = reviewViewDetailSchema.parse({
      ...DETAIL_BASE,
      cardTargets: [
        {
          viewPath: 'summaryBase.1',
          editableFields: ['title'],
          foldKey: 'fold-1',
          factPath: 'facts.0',
          episodeOrdinal: 4,
          factCardCount: 2,
          sourceEditable: true,
          removable: true,
          sources: [
            {
              foldKey: 'fold-1',
              episodeOrdinal: 2,
              factPath: 'facts.0',
              fields: { title: 'A' },
            },
            {
              foldKey: 'fold-1-alt',
              episodeOrdinal: 4,
              factPath: 'facts.0',
              fields: { title: 'B' },
            },
          ],
        },
      ],
    })

    expect(parsed.cardTargets[0]).toStrictEqual({
      viewPath: 'summaryBase.1',
      editableFields: ['title'],
      foldKey: 'fold-1',
      factPath: 'facts.0',
      episodeOrdinal: 4,
      factCardCount: 2,
      sourceEditable: true,
      removable: true,
      sources: [
        {
          foldKey: 'fold-1',
          episodeOrdinal: 2,
          factPath: 'facts.0',
          fields: { title: 'A' },
        },
        {
          foldKey: 'fold-1-alt',
          episodeOrdinal: 4,
          factPath: 'facts.0',
          fields: { title: 'B' },
        },
      ],
    })
  })

  it('근원 방식 칸이 없는 응답은 근원 방식을 닫은 채로 읽는다', () => {
    const parsed = reviewViewDetailSchema.parse({
      ...DETAIL_BASE,
      cardTargets: [{ viewPath: 'summaryBase.1', editableFields: ['title'] }],
    })

    expect(parsed.cardTargets[0]).toStrictEqual({
      viewPath: 'summaryBase.1',
      editableFields: ['title'],
      foldKey: null,
      factPath: null,
      episodeOrdinal: null,
      factCardCount: 1,
      sourceEditable: false,
      removable: false,
      sources: null,
    })
  })
})

describe('viewVersionListSchema', () => {
  it('판 목록에는 본문이 없다', () => {
    const parsed = viewVersionListSchema.parse({
      items: [
        {
          version: 6,
          isActive: true,
          status: 'validated',
          createdAt: '2026-08-14T02:40:00Z',
          versionPublishedAt: null,
          adminEdited: true,
        },
      ],
    })

    expect(parsed.items[0]).toStrictEqual({
      version: 6,
      isActive: true,
      status: 'validated',
      createdAt: '2026-08-14T02:40:00Z',
      versionPublishedAt: null,
      adminEdited: true,
    })
  })
})

describe('reviewViewDetailSchema — 계약 개정분', () => {
  it('하네스 사유는 지적 목록 없이 세 자리로 파싱된다', () => {
    const parsed = reviewViewDetailSchema.parse({
      ...DETAIL_BASE,
      reasons: {
        harness: {
          code: 'no_progress',
          roundsAttempted: 1,
          repairAdopted: false,
        },
      },
    })

    expect(parsed.reasons.harness).toStrictEqual({
      code: 'no_progress',
      roundsAttempted: 1,
      repairAdopted: false,
    })
  })

  it('원어 형제 상태는 결손을 허용하고 값은 그대로 읽는다', () => {
    expect(
      reviewViewDetailSchema.parse(DETAIL_BASE).sourceStatus,
    ).toBeUndefined()
    expect(
      reviewViewDetailSchema.parse({ ...DETAIL_BASE, sourceStatus: 'draft' })
        .sourceStatus,
    ).toBe('draft')
  })
})
