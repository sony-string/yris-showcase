import type { HarnessFinding } from '@/schemas/enrichment'
import { CandidateDisclosure } from './CandidateDisclosure'
import { ENRICHMENT_MESSAGES } from './messages'

interface HarnessFindingsProps {
  findings: HarnessFinding[]
}

/**
 * 하네스 지적 — 조건 ④가 걸린 사유다(SD-1).
 *
 * 접힘이 걸리는 자리는 **두 번째부터**다. 첫 지적 한 건은 접힌 상태에서도 그대로 보이고, 여닫이
 * 이름에 남은 건수를 적는다 — 「무엇이 접혀 있는지와 그 건수」가 이름에 드러나야 한다(SPEC §3).
 */
export function HarnessFindings({ findings }: HarnessFindingsProps) {
  if (findings.length === 0) {
    return (
      <p className="text-secondary text-[12.5px]">
        {ENRICHMENT_MESSAGES.findingTitle} · {ENRICHMENT_MESSAGES.emptyFindings}
      </p>
    )
  }

  const [first, ...rest] = findings

  return (
    <div className="flex flex-col gap-2">
      <p className="text-secondary text-[12px]">
        {ENRICHMENT_MESSAGES.findingTitle} {findings.length}건
      </p>
      <FindingRow finding={first} />
      {rest.length > 0 && (
        <CandidateDisclosure
          openLabel={`${ENRICHMENT_MESSAGES.findingTitle} ${rest.length}건 더 보기`}
          closeLabel={`${ENRICHMENT_MESSAGES.findingTitle} ${rest.length}건 접기`}
        >
          <div className="flex w-full flex-col gap-2">
            {rest.map((finding, index) => (
              <FindingRow
                key={`${finding.criterion}-${index}`}
                finding={finding}
              />
            ))}
          </div>
        </CandidateDisclosure>
      )}
    </div>
  )
}

/**
 * 지적 한 건 — 채점 기준 · 대상 · 사유 · 근거 줄.
 *
 * 안쪽 키는 계약 JSON 원문이라 **snake_case 그대로**다(`evidence_line`). 근거 줄이 없는 지적은
 * 그 자리만 비고 나머지 세 칸은 그대로 선다.
 */
function FindingRow({ finding }: { finding: HarnessFinding }) {
  return (
    <div className="border-border bg-muted flex flex-col gap-1 rounded-[8px] border px-[12px] py-[9px] text-[12.5px]">
      <p className="text-primary">
        {ENRICHMENT_MESSAGES.findingCriterion} {finding.criterion} ·{' '}
        {ENRICHMENT_MESSAGES.findingTarget} {finding.target}
      </p>
      <p className="text-secondary">
        {ENRICHMENT_MESSAGES.findingReason} {finding.reason}
      </p>
      {finding.evidence_line !== null && (
        <p className="text-secondary">
          {ENRICHMENT_MESSAGES.findingEvidenceLine} {finding.evidence_line}
        </p>
      )}
    </div>
  )
}
