import type { ReactNode } from 'react'
import type { PolicyStatus } from '@/schemas/policies'
import { formatPolicyDateTime } from './format'
import { POLICY_MESSAGES, savedCell } from './messages'
import { StatusPill } from './StatusPill'

interface VersionInfoCardProps {
  status: PolicyStatus
  publishedAt: string | null
  publishedBy: string | null
  lastSaved: { actorName: string; at: string } | null
}

/** 시행본의 버전 정보 4줄 — 상태·시행 시각·시행한 사람·마지막 저장(시안 4A·4B). */
export function VersionInfoCard({
  status,
  publishedAt,
  publishedBy,
  lastSaved,
}: VersionInfoCardProps) {
  return (
    <section
      aria-label={POLICY_MESSAGES.versionInfoTitle}
      className="bg-surface flex flex-col gap-2 rounded-[14px] px-5 py-5"
    >
      <h2 className="text-primary text-[13px] font-bold">
        {POLICY_MESSAGES.versionInfoTitle}
      </h2>
      <dl className="divide-border flex flex-col divide-y">
        <Row term={POLICY_MESSAGES.infoStatus}>
          <StatusPill status={status} />
        </Row>
        <Row term={POLICY_MESSAGES.infoPublishedAt}>
          {publishedAt === null
            ? POLICY_MESSAGES.empty
            : formatPolicyDateTime(publishedAt)}
        </Row>
        <Row term={POLICY_MESSAGES.infoPublishedBy}>
          {publishedBy ?? POLICY_MESSAGES.empty}
        </Row>
        <Row term={POLICY_MESSAGES.infoLastSaved}>
          {savedCell(lastSaved?.actorName ?? null, lastSaved?.at ?? null)}
        </Row>
      </dl>
    </section>
  )
}

function Row({ term, children }: { term: string; children: ReactNode }) {
  return (
    <div className="flex items-center gap-4 py-2.5">
      <dt className="text-secondary w-[80px] shrink-0 text-[10px]">{term}</dt>
      <dd className="text-primary text-[11px]">{children}</dd>
    </div>
  )
}
