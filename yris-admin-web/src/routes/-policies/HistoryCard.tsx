import type { PolicyHistoryEntry } from '@/schemas/policies'
import { formatPolicyShort } from './format'
import {
  POLICY_HISTORY_ACTION_LABELS,
  POLICY_MESSAGES,
  historyCountText,
} from './messages'

/**
 * 버전별 기록 — 받은 순서(시간순)대로 시각·사람·동작 한 줄씩(SPEC-FDH-289-admin-fe §2 버전별 기록).
 *
 * 「시행」만 초록이다. 기록이 없으면 SQL로 넣은 버전이라고 밝힌다(PRD US-1.2).
 */
export function HistoryCard({ history }: { history: PolicyHistoryEntry[] }) {
  return (
    <section
      aria-label={POLICY_MESSAGES.historyTitle}
      className="bg-surface flex flex-col gap-2 rounded-[14px] px-5 py-5"
    >
      <div className="flex items-center justify-between gap-3">
        <h2 className="text-primary text-[13px] font-bold">
          {POLICY_MESSAGES.historyTitle}
        </h2>
        <p className="text-secondary/70 text-[10px]">
          {historyCountText(history.length)}
        </p>
      </div>
      {history.length === 0 ? (
        <div className="bg-muted/60 flex flex-col items-center gap-1 rounded-[10px] px-4 py-6 text-center">
          <p className="text-primary text-[12px] font-bold">
            {POLICY_MESSAGES.historyEmpty}
          </p>
          <p className="text-secondary/70 text-[11px]">
            {POLICY_MESSAGES.historyEmptySql}
          </p>
        </div>
      ) : (
        <ol className="divide-border flex flex-col divide-y">
          {history.map((entry, index) => (
            // 같은 시각·사람·동작이 겹칠 수 있어 받은 순서가 키에 들어간다 — 기록은 늘기만 한다.
            <li
              key={`${index}-${entry.at}`}
              className="flex items-center gap-4 py-2.5"
            >
              <span className="text-primary w-[92px] shrink-0 text-[11px] font-bold">
                {formatPolicyShort(entry.at)}
              </span>
              <span className="bg-muted text-secondary rounded-full px-2 py-[2px] text-[10px]">
                {entry.actorName}
              </span>
              <span
                className={`text-[11px] ${
                  entry.action === 'PUBLISH'
                    ? 'text-green-vivid font-bold'
                    : 'text-secondary'
                }`}
              >
                {POLICY_HISTORY_ACTION_LABELS[entry.action]}
              </span>
            </li>
          ))}
        </ol>
      )}
    </section>
  )
}
