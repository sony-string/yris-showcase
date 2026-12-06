import { Badge } from '@astryxdesign/core'
import type { PolicyStatus } from '@/schemas/policies'
import { POLICY_STATUS_LABELS } from './messages'

/**
 * 상태 3종 알약 (SPEC-FDH-289-admin-fe §3.3).
 *
 * 작성 중은 `Badge` neutral, 시행 중은 `Badge` green. 지난 버전은 Astryx 변형에 없는 「흰 바탕 +
 * 회색 테두리」라 span으로 그린다(Figma `4200:104`).
 */
export function StatusPill({ status }: { status: PolicyStatus }) {
  if (status === 'DRAFT') {
    return <Badge variant="neutral" label={POLICY_STATUS_LABELS.DRAFT} />
  }
  if (status === 'ACTIVE') {
    return <Badge variant="green" label={POLICY_STATUS_LABELS.ACTIVE} />
  }
  return (
    <span className="border-border-strong bg-surface text-secondary inline-flex items-center rounded-full border px-2 py-[2px] text-[11px] leading-[16px] font-medium whitespace-nowrap">
      {POLICY_STATUS_LABELS.SUPERSEDED}
    </span>
  )
}
