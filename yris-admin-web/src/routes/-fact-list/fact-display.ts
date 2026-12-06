import type { BadgeVariant } from '@astryxdesign/core/Badge'
import type { EntityNames, Fact, FactPendingCommand } from '@/schemas/fact-list'
import { describeFieldValue, ruleKeyOf, schemaPathOf } from './field-rows'
import type { FieldRuleIndex } from './field-rows'

/**
 * 사실 카드의 이름표 표. 종류·갈래·기원·위험 상태·쓰임은 계약이 늘릴 수 있는 값이라 모르는
 * 값은 받은 글자 그대로 그린다. 대기 단위·소화 실패 이름표는 명령 행과 같은 표를 쓴다
 * (`components/command-row-labels.ts`).
 */

const KIND_LABELS: Record<string, string> = {
  new: '새 정보',
  strengthen: '강화',
  dissipate: '소멸',
}

export function describeFactKind(kind: string) {
  return KIND_LABELS[kind] ?? kind
}

const LANE_LABELS: Record<string, string> = { canon: '정사', filler: '외전' }

/** 정사/외전 — 외전은 갈래가 있으면 붙인다. */
export function describeLane(lane: string, fillerArcId: Fact['fillerArcId']) {
  const label = LANE_LABELS[lane] ?? lane
  return lane === 'filler' && fillerArcId !== null
    ? `${label} · ${fillerArcId}`
    : label
}

const ORIGIN_LABELS: Record<string, string> = {
  corrected: '교정됨',
  'enriched-auto': '자막 보강(자동)',
  'enriched-manual': '자막 보강(수동)',
}

/** 기원 배지 — 추출 그대로(`extracted`)는 표시하지 않는다(null). */
export function describeOrigin(kind: string) {
  if (kind === 'extracted') return null
  return ORIGIN_LABELS[kind] ?? kind
}

export interface RiskBadge {
  label: string
  variant: BadgeVariant
}

const STATE_BADGES: Record<string, RiskBadge> = {
  scoring_incomplete: { label: '채점 미완', variant: 'warning' },
  not_scored: { label: '채점 전', variant: 'neutral' },
  unknown: { label: '채점 정보 없음', variant: 'neutral' },
}

/** 위험 표시 — 어긋난 것만. 채점이 끝나고 깃발이 없으면 빈 목록이다. */
export function riskBadgesOf(risk: Fact['risk']): RiskBadge[] {
  const badges: RiskBadge[] = []
  if (risk.forwardBleed) {
    badges.push({ label: '미래 회차 누출 의심', variant: 'error' })
  }
  if (risk.hallucination) {
    badges.push({ label: '환각 의심', variant: 'warning' })
  }
  const state =
    risk.state === 'scored'
      ? null
      : (STATE_BADGES[risk.state] ?? { label: risk.state, variant: 'neutral' })
  if (state) badges.push(state)
  return badges
}

/** 환각 지적 한 건 — 글이면 그대로, 아니면 JSON. */
export function describeClaim(claim: unknown) {
  return typeof claim === 'string' ? claim : JSON.stringify(claim)
}

const USE_KIND_LABELS: Record<string, string> = {
  card: '카드',
  compacted: '압축 표',
  season_title: '시즌 제목',
  unknown: '출처 기록 없음',
}

export function describeUseKind(useKind: string) {
  return USE_KIND_LABELS[useKind] ?? useKind
}

/**
 * 고치기·지우기가 막힌 사유 — 서버 깃발로만 판정한다(같은 키 수로 다시 계산하지 않는다).
 * 다시 맞붙은 교전 키면 재개전 사유, 그 밖에 고칠 수 없으면 같은 키 사유, 아니면 null.
 */
export function blockedKeyReason(fact: Fact) {
  if (!fact.removable.subject) {
    return '다시 맞붙은 교전 키라 사실 목록에서 고치거나 지울 수 없습니다'
  }
  if (!fact.editable) {
    return `같은 대상 키 사실이 이 회차에 ${fact.sameKeyCount}개 — 고치기·회차/항목 삭제 불가, 대상 전체 삭제만 됩니다`
  }
  return null
}

/**
 * 항목 줄에 붙일 대기 표시 — 항목 단위 명령만, 경로(숫자 마디 포함)가 같은 줄에. 고치기는
 * 「→ 대기 값: {이름표} {값} · …」, 삭제는 「삭제 대기」.
 */
export function itemMarkersOf(
  commands: readonly FactPendingCommand[],
  block: string,
  index: FieldRuleIndex,
  entityNames: EntityNames,
) {
  const byPath = new Map<string, { text: string }[]>()
  for (const command of commands) {
    const path = command.factPath
    if (command.scope !== 'item' || path === null) continue
    const text =
      command.action === 'remove'
        ? '삭제 대기'
        : `→ 대기 값: ${Object.entries(command.correctedFields ?? {})
            .map(([field, value]) => {
              const rule = index.get(
                ruleKeyOf(block, schemaPathOf(path), field),
              )
              return `${rule?.labelKo ?? field} ${describeFieldValue(value, rule, entityNames)}`
            })
            .join(' · ')}`
    byPath.set(path, [...(byPath.get(path) ?? []), { text }])
  }
  return byPath
}
