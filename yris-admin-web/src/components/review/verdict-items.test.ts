import { describe, expect, it } from 'vitest'
import type { ReviewViewDetail } from '@/schemas/review'
import { REVIEW_MESSAGES } from './messages'
import { buildApproveBlockers, buildVerdict } from './verdict-items'

function detailOf(overrides: Partial<ReviewViewDetail> = {}): ReviewViewDetail {
  return {
    status: 'validated',
    payload: {},
    payloadLen: 10,
    signals: {},
    gate1Passed: true,
    gate2Passed: true,
    reasons: {},
    quality: { decision: 'pass', stopReason: 'pass', findings: [] },
    sourceStatus: 'validated',
    maskTokenCount: 0,
    maskedSurfaces: [],
    pendingCommandCount: 0,
    quarantineConfirmedBy: null,
    quarantineConfirmedAt: null,
    generatedTraceUrl: null,
    cardTargets: [],
    adminEdited: false,
    rebuildPending: false,
    rebuildPendingAt: null,
    rebuildPendingOrigin: null,
    revisitView: false,
    ...overrides,
  }
}

describe('buildVerdict', () => {
  it('어긋난 것만 항목으로 세운다 — 통과한 게이트는 그리지 않는다', () => {
    const verdict = buildVerdict(
      detailOf({ signals: { harness: true, enrichedAuto: false } }),
      'ko',
    )

    expect(verdict.blocking.map((item) => item.key)).toStrictEqual(['harness'])
  })

  it('걸린 것이 없으면 항목이 하나도 서지 않는다', () => {
    const verdict = buildVerdict(detailOf(), 'ko')

    expect(verdict.blocking).toStrictEqual([])
    expect(verdict.advisory).toStrictEqual([])
    expect(verdict.sourceVerdict).toBeNull()
  })

  it('신호는 검수자 어휘로 세우고 모르는 키는 받은 문자열 그대로 남긴다', () => {
    const verdict = buildVerdict(
      detailOf({ signals: { nameAuto: true, sourceDrift: true } }),
      'ko',
    )

    expect(verdict.blocking.map((item) => item.label)).toStrictEqual([
      '임시 이름 표기',
      'sourceDrift',
    ])
  })

  it('하네스 카드는 지적 목록 대신 사유 코드 라벨과 수리 요약을 그린다', () => {
    const verdict = buildVerdict(
      detailOf({
        signals: { harness: true },
        reasons: {
          harness: {
            code: 'no_progress',
            roundsAttempted: 2,
            repairAdopted: false,
          },
        },
      }),
      'ko',
    )

    expect(verdict.blocking[0].detail).toBe(
      '수리를 시도했지만 개선되지 않아 중단했다 · 자동 수리 2회 시도, 반영 안 됨',
    )
    expect(verdict.blocking[0].findings).toStrictEqual([])
  })

  it('하네스 신호가 섰는데 사유가 없으면 결손 문구로 드러낸다', () => {
    const verdict = buildVerdict(detailOf({ signals: { harness: true } }), 'ko')

    expect(verdict.blocking[0].detail).toBe(REVIEW_MESSAGES.missingReason)
  })

  it('신호는 꺼졌는데 수리 이력이 남으면 참고 축에 이력 카드가 선다', () => {
    const verdict = buildVerdict(
      detailOf({
        reasons: {
          harness: {
            code: 'repaired',
            roundsAttempted: 1,
            repairAdopted: true,
          },
        },
      }),
      'ko',
    )

    expect(verdict.blocking).toStrictEqual([])
    expect(verdict.advisory[0].label).toBe(REVIEW_MESSAGES.harnessHistoryLabel)
    expect(verdict.advisory[0].detail).toContain('수리안 채택')
  })

  it('누출 근거는 사실 번역이 1순위이고, 없을 때만 좌표 폴백을 쓴다', () => {
    const withFacts = buildVerdict(
      detailOf({
        signals: { forwardBleed: true },
        reasons: {
          forwardBleed: {
            evidence: [{ line: 3, futureOrdinal: 14, evidenceValid: true }],
            evidenceFacts: [
              { futureOrdinal: 14, source: 'subtitle', content: '앞선 사실' },
            ],
          },
        },
      }),
      'ko',
    )

    expect(withFacts.blocking[0].facts).toHaveLength(1)
    expect(withFacts.blocking[0].evidence).toStrictEqual([])

    const coordsOnly = buildVerdict(
      detailOf({
        signals: { forwardBleed: true },
        reasons: {
          forwardBleed: {
            evidence: [{ line: 3, futureOrdinal: 14, evidenceValid: true }],
          },
        },
      }),
      'ko',
    )

    expect(coordsOnly.blocking[0].facts).toBeUndefined()
    expect(coordsOnly.blocking[0].evidence).toHaveLength(1)
  })

  it('격리는 계약 사유 코드로 갈래를 밝히고 위반 메시지를 근거로 싣는다', () => {
    const verdict = buildVerdict(
      detailOf({
        signals: { isolation: true },
        reasons: {
          isolation: {
            code: 'overlay_schema_reject',
            marker: 'schema_reject',
            errors: ['filler_overlay.view.badges[1].episodeRef: required 누락'],
          },
        },
      }),
      'ko',
    )

    expect(verdict.blocking[0].label).toBe(
      '격리(산출 불량) · 필러 회차 배지 산출 문제 — 본문은 온전',
    )
    expect(verdict.blocking[0].detail).toBe(
      REVIEW_MESSAGES.isolationOverlayItem,
    )
    expect(verdict.blocking[0].notes).toHaveLength(1)
  })

  it('검역·격리는 사람이 풀어야 하는 항목으로 표시한다', () => {
    const verdict = buildVerdict(
      detailOf({ signals: { forwardBleed: true, isolation: true } }),
      'ko',
    )

    expect(verdict.blocking.map((item) => item.requiresHuman)).toStrictEqual([
      true,
      true,
    ])
  })

  it('게이트가 어긋나면 그 자체로 항목이 된다', () => {
    const verdict = buildVerdict(
      detailOf({ gate1Passed: false, gate2Passed: false }),
      'ko',
    )

    expect(verdict.blocking.map((item) => item.key)).toStrictEqual([
      'gate1',
      'gate2',
    ])
  })

  it('게이트 열이 없는 응답에서는 게이트 항목이 서지 않는다 — 미상 ≠ 미통과', () => {
    const verdict = buildVerdict(
      detailOf({ gate1Passed: undefined, gate2Passed: null }),
      'ko',
    )

    expect(verdict.blocking).toStrictEqual([])
  })

  it('품질 판정은 차단 항목과 갈라 참고 축에 세우고 중단 사유를 검수자 어휘로 옮긴다', () => {
    const verdict = buildVerdict(
      detailOf({
        quality: {
          decision: 'fail',
          stopReason: 'k_reached',
          findings: [
            {
              criterion: 'coverage',
              target: '의심 열',
              reason: '근거 없는 추정',
              repairNote: null,
            },
          ],
        },
      }),
      'ko',
    )

    expect(verdict.blocking).toStrictEqual([])
    expect(verdict.advisory[0].findings).toHaveLength(1)
    expect(verdict.advisory[0].detail).toBe(
      '중단 사유 · 재생성 라운드 상한 도달',
    )
  })

  it('무판정은 불합격이 아니라 별도 참고 카드로 선다', () => {
    const verdict = buildVerdict(
      detailOf({
        quality: {
          decision: null,
          stopReason: 'judge_unavailable',
          findings: null,
        },
      }),
      'ko',
    )

    expect(verdict.blocking).toStrictEqual([])
    expect(verdict.advisory[0].label).toBe(REVIEW_MESSAGES.qualityNoJudgeLabel)
    expect(verdict.advisory[0].detail).toContain('불합격이 아닙니다')
  })

  it('판정도 사유도 없는 미채점 뷰에는 무판정 카드를 세우지 않는다', () => {
    const verdict = buildVerdict(
      detailOf({
        quality: { decision: null, stopReason: null, findings: null },
      }),
      'ko',
    )

    expect(verdict.advisory).toStrictEqual([])
  })

  it('환각 자문은 참고 축에만 서고 발췌를 문자열 근거로 싣는다', () => {
    const verdict = buildVerdict(
      detailOf({
        hallucination: {
          reasonCode: 'hallucination',
          count: 1,
          claims: ['The captain reveals the hidden half of the sea chart.'],
        },
      }),
      'ko',
    )

    expect(verdict.blocking).toStrictEqual([])
    expect(verdict.advisory[0].label).toBe('환각 자문 1건')
    expect(verdict.advisory[0].notes).toHaveLength(1)
  })

  it('원어 형제 fail은 참고 카드와 판정 값으로 함께 드러난다', () => {
    const verdict = buildVerdict(
      detailOf({
        sourceQuality: {
          decision: 'fail',
          stopReason: 'no_progress',
          findings: [
            {
              criterion: 'specificity',
              target: 'Secret Execution',
              reason: '축약 서술로 대체됐다',
              repairNote: null,
            },
          ],
        },
      }),
      'ko',
    )

    expect(verdict.sourceVerdict).toBe('fail')
    expect(verdict.advisory[0].label).toBe(
      '원어 내용 지적 1건 — 동반 승인 전 확인 필요',
    )
    expect(verdict.advisory[0].detail).toContain(
      '재수리해도 나아지지 않아 중단',
    )
  })

  it('원어 형제 pass는 카드 없이 판정 값 한 줄로만 남는다', () => {
    const verdict = buildVerdict(
      detailOf({
        sourceQuality: { decision: 'pass', stopReason: 'pass', findings: [] },
      }),
      'ko',
    )

    expect(verdict.sourceVerdict).toBe('pass')
    expect(verdict.advisory).toStrictEqual([])
  })

  it('원어(EN) 행에서는 원어 형제 축을 읽지 않는다', () => {
    const verdict = buildVerdict(
      detailOf({
        sourceQuality: { decision: 'fail', stopReason: null, findings: [] },
      }),
      'en',
    )

    expect(verdict.sourceVerdict).toBeNull()
    expect(verdict.advisory).toStrictEqual([])
  })
})

describe('buildApproveBlockers', () => {
  it('걸린 항목이 없고 검증 상태면 막는 사유가 없다', () => {
    const detail = detailOf()

    expect(
      buildApproveBlockers(detail, buildVerdict(detail, 'ko'), false, 'ko'),
    ).toStrictEqual([])
  })

  it('환각 자문만 실린 뷰는 승인 자격에 영향이 없다', () => {
    const detail = detailOf({
      hallucination: { reasonCode: 'hallucination', count: 1, claims: [] },
    })

    expect(
      buildApproveBlockers(detail, buildVerdict(detail, 'ko'), false, 'ko'),
    ).toStrictEqual([])
  })

  it('항목이 서 있으면 확인 체크 전까지 승인을 막는다', () => {
    const detail = detailOf({ signals: { nameAuto: true } })
    const verdict = buildVerdict(detail, 'ko')

    expect(buildApproveBlockers(detail, verdict, false, 'ko')).toStrictEqual([
      REVIEW_MESSAGES.approveBlockedByCheck,
    ])
    expect(buildApproveBlockers(detail, verdict, true, 'ko')).toStrictEqual([])
  })

  it('검역·격리는 확인 체크로 넘길 수 없다', () => {
    const detail = detailOf({ signals: { isolation: true } })

    expect(
      buildApproveBlockers(detail, buildVerdict(detail, 'ko'), true, 'ko'),
    ).toStrictEqual([REVIEW_MESSAGES.approveBlockedByHuman])
  })

  it('미소화 명령이 남아 있으면 건수와 함께 사유를 낸다', () => {
    const detail = detailOf({ pendingCommandCount: 2 })

    expect(
      buildApproveBlockers(detail, buildVerdict(detail, 'ko'), false, 'ko'),
    ).toStrictEqual([
      '미소화 명령 2건 — 소화되거나 취소되어야 승인할 수 있습니다',
    ])
  })

  it('검증 상태가 아닌 뷰는 승인 자격이 없다', () => {
    const detail = detailOf({ status: 'approved' })

    expect(
      buildApproveBlockers(detail, buildVerdict(detail, 'ko'), false, 'ko'),
    ).toStrictEqual([REVIEW_MESSAGES.approveBlockedByStatus])
  })
})

describe('원어 형제 축', () => {
  it('원어 형제 무판정은 카드도 판정 값도 세우지 않는다', () => {
    const verdict = buildVerdict(
      detailOf({
        sourceQuality: { decision: null, stopReason: null, findings: null },
      }),
      'ko',
    )

    expect(verdict.sourceVerdict).toBeNull()
    expect(verdict.advisory).toStrictEqual([])
  })

  it('번역 행은 원어 판이 검증 상태가 아니면 승인이 막힌다', () => {
    const detail = detailOf({ sourceStatus: 'draft' })

    expect(
      buildApproveBlockers(detail, buildVerdict(detail, 'ko'), false, 'ko'),
    ).toStrictEqual([REVIEW_MESSAGES.approveBlockedBySource])
  })

  it('원어 판 상태가 없어도(형제 부재) 승인이 막힌다', () => {
    const detail = detailOf({ sourceStatus: null })

    expect(
      buildApproveBlockers(detail, buildVerdict(detail, 'ko'), false, 'ko'),
    ).toContain(REVIEW_MESSAGES.approveBlockedBySource)
  })

  it('원어(EN) 행은 원어 형제 축으로 승인을 막지 않는다', () => {
    const detail = detailOf({ sourceStatus: null })

    expect(
      buildApproveBlockers(detail, buildVerdict(detail, 'en'), false, 'en'),
    ).toStrictEqual([])
  })
})
