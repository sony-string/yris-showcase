import type { Finding } from '@/schemas/review'
import { REVIEW_MESSAGES } from './messages'
import type { VerdictItem } from './verdict-items'

/** 지적 한 건의 네 자리 — 어느 기준으로 무엇을, 왜 지적했고 어떻게 고치라 했는지. */
function FindingView({ finding }: { finding: Finding }) {
  const rows: [string, string][] = [
    ['기준', finding.criterion],
    ['대상', finding.target],
    ['사유', finding.reason.trim() || REVIEW_MESSAGES.missingReason],
    ['수리 지침', finding.repairNote?.trim() || REVIEW_MESSAGES.missingReason],
  ]

  return (
    <dl className="border-border/60 flex flex-col gap-0.5 border-t pt-2">
      {rows.map(([label, value]) => (
        <div key={label} className="flex gap-2 text-[12px]">
          <dt className="text-secondary w-14 shrink-0">{label}</dt>
          <dd className="text-primary min-w-0">{value}</dd>
        </div>
      ))}
    </dl>
  )
}

/**
 * 검수 판단 항목 하나 — 걸린 것은 주황 틴트, 참고 축은 무채색으로 선다.
 *
 * 사람이 풀어야 하는 항목(검역·격리)은 확인 체크로 넘길 수 없으므로 그 사실을 문면으로 남긴다.
 */
export function VerdictItemView({
  item,
  isBlocking,
}: {
  item: VerdictItem
  isBlocking: boolean
}) {
  // 근거류(지적·사실·발췌·좌표)는 접어 두고 요지만 세운다 — 펼침은 검수자의 선택이다.
  const hasEvidence =
    item.findings.length > 0 ||
    item.evidence.length > 0 ||
    (item.facts?.length ?? 0) > 0 ||
    (item.notes?.length ?? 0) > 0

  return (
    <li
      className={`flex flex-col gap-2 rounded-[8px] px-4 py-3 ${
        isBlocking ? 'bg-flag-surface' : 'bg-muted'
      }`}
    >
      <p
        className={`text-[13px] font-bold ${
          isBlocking ? 'text-flag-text' : 'text-primary'
        }`}
      >
        {isBlocking ? item.label : `참고 · ${item.label}`}
      </p>
      {item.detail && (
        <p className="text-secondary text-[12px] leading-[1.55]">
          {item.detail}
        </p>
      )}

      {hasEvidence && (
        <details>
          <summary className="text-secondary cursor-pointer text-[12px] font-medium select-none">
            {REVIEW_MESSAGES.evidenceFold}
          </summary>
          <div className="flex flex-col gap-2 pt-2">
            {item.findings.map((finding, index) => (
              <FindingView
                key={`${finding.criterion}-${index}`}
                finding={finding}
              />
            ))}

            {item.facts && item.facts.length > 0 && (
              <ul className="text-secondary flex flex-col gap-1 text-[12px]">
                {item.facts.map((fact, index) => (
                  <li key={index}>
                    <span className="text-primary font-bold">
                      {fact.futureOrdinal}화{' '}
                      {fact.source === 'subtitle' ? '자막' : '본문'} 유래 사실
                    </span>{' '}
                    — {fact.content}
                  </li>
                ))}
              </ul>
            )}

            {item.notes && item.notes.length > 0 && (
              <ul className="text-secondary flex flex-col gap-0.5 text-[12px]">
                {item.notes.map((note, index) => (
                  <li key={index}>{note}</li>
                ))}
              </ul>
            )}

            {item.evidence.length > 0 && (
              <ul className="text-secondary flex flex-col gap-0.5 text-[12px]">
                {item.evidence.map((row, index) => (
                  <li key={index}>
                    {row.line}번째 줄 · {row.futureOrdinal}화 내용 ·{' '}
                    {row.evidenceValid ? '인용 검증 통과' : '인용 검증 실패'}
                  </li>
                ))}
              </ul>
            )}
          </div>
        </details>
      )}
    </li>
  )
}
