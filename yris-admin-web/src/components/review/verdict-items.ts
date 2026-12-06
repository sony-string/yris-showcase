import type { Finding, ReviewViewDetail } from '@/schemas/review'
import {
  REVIEW_MESSAGES,
  formatHallucinationLabel,
  formatHarnessRepairSummary,
  formatMaskAdvisory,
  formatPendingCommandBlock,
  formatQualityNoJudge,
  formatQualityStop,
  formatSourceQualityAdvisory,
  formatSourceQualityLabel,
} from './messages'
import {
  describeHarnessReason,
  describeIsolationCode,
  describeQualityStopReason,
  describeSignal,
  orderSignalKeys,
  requiresHumanResolution,
} from './signal-labels'

/**
 * 판정 재료를 「검수 판단」 한 덩이로 모은다 — 어긋난 것만 항목이 된다.
 *
 * 게이트 통과·마스킹 0건처럼 아무 판단도 바꾸지 않는 값은 항목이 되지 않는다. 상태를 내리지
 * 않는 참고 축(품질 판정)은 차단 항목과 갈라 세운다.
 */

export interface BleedEvidence {
  line: number
  futureOrdinal: number
  evidenceValid: boolean
}

/** 누출 근거의 사실 번역 한 건 — 「미래의 어떤 사실이 앞질러 실렸나」. */
export interface BleedFact {
  futureOrdinal: number
  source: string
  content: string
}

export interface VerdictItem {
  key: string
  label: string
  /** 항목 한 줄 설명. 원천이 사유를 싣지 않았으면 결손 문구가 들어온다. */
  detail: string | null
  findings: Finding[]
  evidence: BleedEvidence[]
  /** 누출 근거의 사실 번역 — 있으면 좌표 대신 이것이 1순위 근거다. */
  facts?: BleedFact[]
  /** 문자열 근거 목록 — 자문 발췌·격리 위반 메시지처럼 형태가 문장뿐인 근거. */
  notes?: string[]
  /** 사람이 풀어야 하는 항목 — 확인 체크로 넘길 수 없다. */
  requiresHuman: boolean
}

export type SourceVerdict = 'pass' | 'fail' | null

export interface Verdict {
  /** 승인을 막는 항목 — 신호·게이트. */
  blocking: VerdictItem[]
  /** 참고 축 — 품질 판정·자문·이력. 상태를 내리지 않는다. */
  advisory: VerdictItem[]
  /** 원어(EN) 형제 판의 판정 — fail은 참고 카드로도 선다. 무판정·원어 행은 null. */
  sourceVerdict: SourceVerdict
}

function buildSignalItem(
  signalKey: string,
  reasons: ReviewViewDetail['reasons'],
): VerdictItem {
  const item: VerdictItem = {
    key: signalKey,
    label: describeSignal(signalKey),
    detail: null,
    findings: [],
    evidence: [],
    requiresHuman: requiresHumanResolution(signalKey),
  }

  if (signalKey === 'harness') {
    // 지적 목록은 참고 축 품질 카드(quality.findings) 한 자리에서만 그린다 — 하네스 사유에는
    // 응답부터 지적 목록이 없다(마지막 수리 라운드 기록이라 반려된 수리판의 지적일 수 있어서다).
    const reason = reasons.harness
    item.detail = reason
      ? formatHarnessRepairSummary(
          describeHarnessReason(reason.code),
          reason.roundsAttempted,
          reason.repairAdopted,
        )
      : REVIEW_MESSAGES.missingReason
    return item
  }
  if (signalKey === 'forwardBleed') {
    // 자막 원문은 저장하지 않으므로 파생 사실 문면이 1순위 근거다 — 없을 때만 좌표 폴백.
    const facts = reasons.forwardBleed?.evidenceFacts ?? []
    if (facts.length > 0) {
      item.facts = facts
    } else {
      item.evidence = reasons.forwardBleed?.evidence ?? []
    }
    item.detail = REVIEW_MESSAGES.quarantineItem
    return item
  }
  if (signalKey === 'isolation') {
    // 갈래의 정본은 계약 사유 코드다. 격리는 사람이 푸는 잠금이 아니라 재생성이 새 판을 만들어야 풀린다.
    const reason = reasons.isolation
    if (reason) {
      item.label = `${describeSignal(signalKey)} · ${describeIsolationCode(reason.code)}`
      item.notes = reason.errors ?? []
    }
    item.detail =
      reason?.code === 'overlay_schema_reject'
        ? REVIEW_MESSAGES.isolationOverlayItem
        : REVIEW_MESSAGES.isolationItem
    return item
  }
  // 사유 축이 없는 신호는 라벨만으로 선다 — 없는 사유를 결손이라 부르지 않는다.
  return item
}

export function buildVerdict(detail: ReviewViewDetail, lang: string): Verdict {
  const blocking = orderSignalKeys(detail.signals).map((signalKey) =>
    buildSignalItem(signalKey, detail.reasons),
  )

  // 게이트 열은 계약 가산 전이라 결손이 정상 — 미상을 미통과로 읽지 않는다(엄격 비교).
  if (detail.gate1Passed === false) {
    blocking.push({
      key: 'gate1',
      label: '구조 검사 미통과',
      detail: null,
      findings: [],
      evidence: [],
      requiresHuman: false,
    })
  }
  if (detail.gate2Passed === false) {
    blocking.push({
      key: 'gate2',
      label: '표기 검사 미통과',
      detail: null,
      findings: [],
      evidence: [],
      requiresHuman: false,
    })
  }

  const advisory: VerdictItem[] = []

  // 신호는 꺼졌는데 수리 이력이 남은 판 — 침묵하면 「자동으로 고쳐진 적 있음」이 안 보인다.
  if (!detail.signals.harness && detail.reasons.harness) {
    const reason = detail.reasons.harness
    advisory.push({
      key: 'harnessHistory',
      label: REVIEW_MESSAGES.harnessHistoryLabel,
      detail: formatHarnessRepairSummary(
        describeHarnessReason(reason.code),
        reason.roundsAttempted,
        reason.repairAdopted,
      ),
      findings: [],
      evidence: [],
      requiresHuman: false,
    })
  }

  // 가려진 이름은 정상 동작의 흔적이라 상태를 내리지 않는다 — 어디가 가려졌는지만 짚어 준다.
  if (detail.maskTokenCount > 0) {
    advisory.push({
      key: 'mask',
      label: `가려진 이름 ${detail.maskTokenCount}개`,
      detail: formatMaskAdvisory(detail.maskedSurfaces),
      findings: [],
      evidence: [],
      requiresHuman: false,
    })
  }
  if (detail.quality.decision === 'fail') {
    advisory.push({
      key: 'quality',
      label: '품질 판정 미통과',
      detail: detail.quality.stopReason
        ? formatQualityStop(
            describeQualityStopReason(detail.quality.stopReason),
          )
        : null,
      findings: detail.quality.findings ?? [],
      evidence: [],
      requiresHuman: false,
    })
  } else if (
    detail.quality.decision === null &&
    detail.quality.stopReason !== null
  ) {
    // 무판정 ≠ 불합격 — 심판이 판정 자체를 못 낸 사실만 참고로 밝힌다(둘 다 NULL인 미채점은 침묵).
    advisory.push({
      key: 'qualityNoJudge',
      label: REVIEW_MESSAGES.qualityNoJudgeLabel,
      detail: formatQualityNoJudge(
        describeQualityStopReason(detail.quality.stopReason),
      ),
      findings: [],
      evidence: [],
      requiresHuman: false,
    })
  }

  // 환각 자문(비차단) — 참고 축에만 선다. 승인 자격·신호 수에 안 섞는다.
  const hallucination = detail.hallucination
  if (hallucination?.reasonCode) {
    advisory.push({
      key: 'hallucination',
      label: formatHallucinationLabel(
        hallucination.count ?? (hallucination.claims.length || 1),
      ),
      detail: REVIEW_MESSAGES.hallucinationAdvisory,
      findings: [],
      evidence: [],
      notes: hallucination.claims,
      requiresHuman: false,
    })
  }

  // 원어(EN) 형제 판정 — fail은 펼쳐 세우고, pass는 한 줄, 무판정은 그리지 않는다.
  let sourceVerdict: SourceVerdict = null
  const sourceQuality = detail.sourceQuality
  if (lang !== 'en' && sourceQuality) {
    if (sourceQuality.decision === 'fail') {
      sourceVerdict = 'fail'
      const sourceFindings = sourceQuality.findings ?? []
      advisory.push({
        key: 'sourceQuality',
        label: formatSourceQualityLabel(sourceFindings.length),
        detail: formatSourceQualityAdvisory(
          sourceQuality.stopReason
            ? describeQualityStopReason(sourceQuality.stopReason)
            : null,
        ),
        findings: sourceFindings,
        evidence: [],
        requiresHuman: false,
      })
    } else if (sourceQuality.decision === 'pass') {
      sourceVerdict = 'pass'
    }
  }

  return { blocking, advisory, sourceVerdict }
}

/** 원어 판이 이 상태 중 하나여야 KO 승인이 동반 승인으로 이어진다(검역 걸린 validated는 계약상 없다). */
const SOURCE_APPROVABLE = new Set(['validated', 'approved', 'published'])

/** 승인이 막힌 사유 — 서버 재료(상태·미소화 명령·신호·원어 형제 상태)에서만 나온다. */
export function buildApproveBlockers(
  detail: ReviewViewDetail,
  verdict: Verdict,
  isAcknowledged: boolean,
  lang: string,
): string[] {
  const blockers: string[] = []

  if (detail.status !== 'validated') {
    blockers.push(REVIEW_MESSAGES.approveBlockedByStatus)
  }
  // KO 승인은 원어 판을 동반 승인한다 — 원어가 검증 상태가 아니면(부재 포함) 계약 함수가 전량 거부한다.
  if (lang !== 'en' && !SOURCE_APPROVABLE.has(detail.sourceStatus ?? '')) {
    blockers.push(REVIEW_MESSAGES.approveBlockedBySource)
  }
  if (detail.pendingCommandCount > 0) {
    blockers.push(formatPendingCommandBlock(detail.pendingCommandCount))
  }
  if (verdict.blocking.some((item) => item.requiresHuman)) {
    blockers.push(REVIEW_MESSAGES.approveBlockedByHuman)
  }
  if (verdict.blocking.length > 0 && !isAcknowledged) {
    blockers.push(REVIEW_MESSAGES.approveBlockedByCheck)
  }

  return blockers
}
