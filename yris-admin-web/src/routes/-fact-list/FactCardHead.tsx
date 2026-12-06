import { Badge } from '@astryxdesign/core/Badge'
import type { Fact } from '@/schemas/fact-list'
import {
  describeClaim,
  describeFactKind,
  describeLane,
  describeOrigin,
  riskBadgesOf,
} from './fact-display'
import { FACT_LIST_MESSAGES } from './messages'

/** 사실 카드 머리 — 회차·종류·정사/외전·기원과 어긋난 위험만(환각 지적은 펼쳐 본다). */
export function FactCardHead({ fact }: { fact: Fact }) {
  const risks = riskBadgesOf(fact.risk)
  const origin = describeOrigin(fact.origin.kind)
  const claims = fact.risk.hallucination ? fact.risk.hallucinationClaims : []

  return (
    <>
      <div className="flex flex-wrap items-center gap-2">
        <h3 className="text-primary text-[15px] font-bold">{fact.episode}화</h3>
        <Badge variant="info" label={describeFactKind(fact.kind)} />
        <span className="text-secondary text-[12.5px]">
          {describeLane(fact.lane, fact.fillerArcId)}
        </span>
        {origin && <Badge variant="neutral" label={origin} />}
        {fact.sameKeyCount > 1 && (
          <span className="text-secondary text-[12.5px]">
            순번 {fact.ordinal}
          </span>
        )}
      </div>

      {risks.length > 0 && (
        <div
          role="group"
          aria-label={FACT_LIST_MESSAGES.riskGroup}
          className="flex flex-wrap items-center gap-2"
        >
          {risks.map((risk) => (
            <Badge key={risk.label} variant={risk.variant} label={risk.label} />
          ))}
        </div>
      )}
      {claims.length > 0 && (
        <details className="text-[12.5px]">
          <summary className="text-secondary cursor-pointer">
            환각 지적 {claims.length}건
          </summary>
          <ul className="flex flex-col gap-1 pt-1">
            {claims.map((claim, position) => (
              <li key={position} className="text-primary">
                {describeClaim(claim)}
              </li>
            ))}
          </ul>
        </details>
      )}
    </>
  )
}
