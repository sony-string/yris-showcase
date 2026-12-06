import { useId, useState } from 'react'
import { formatTimestamp } from '@/lib/format-timestamp'
import type { CommandRow as CommandRowData } from '@/schemas/activities'
import { BADGE, OUTLINE_BUTTON } from './controls'
import {
  ACTIVITY_MESSAGES,
  describeActivityState,
  describeCommandType,
} from './messages'
import { describeValueChange } from './value-summary'

/** 열 수 — 펼침 행이 이 수만큼 합쳐 선다. */
export const COMMAND_COLUMN_COUNT = 7

interface CommandRowProps {
  row: CommandRowData
}

/** 펼침이 그대로 보이는 원시 값 네 칸 — 저장된 형태 그대로다(PRD FR-3 · SD-3 보완). */
function rawEntries(row: CommandRowData) {
  return [
    { key: 'target_key', value: row.targetKey },
    { key: 'prior', value: row.prior },
    { key: 'correction', value: row.correction },
    { key: 'instruction', value: row.instruction },
  ]
}

/**
 * 명령 한 줄 + 인라인 아코디언(ARCH §6 LD-6). 펼침은 각 행의 상태라 여러 행을 동시에 펼 수 있다.
 *
 * 눌리는 것은 「원시 값」 버튼뿐이다(FR-7). 유형·상태가 모르는 값이면 원값이 그대로 선다(ARCH §5).
 */
export function CommandRow({ row }: CommandRowProps) {
  const [isOpen, setIsOpen] = useState(false)
  const rawId = useId()

  const typeName = describeCommandType(row.commandType)
  const state = describeActivityState(row.activityState, row.fulfilledAt)
  const change = describeValueChange(row.prior, row.correction)
  // 라벨은 이미 유형을 말한다(「표기 교정 · Marines」) — 대상만 앞에 붙인다.
  const rawLabel = `${row.targetLabel} ${ACTIVITY_MESSAGES.rawValues}`

  return (
    <>
      <tr className="border-border border-t align-top text-[12.5px]">
        <td className="text-secondary px-[14px] py-[10px] pl-[22px] whitespace-nowrap">
          {formatTimestamp(row.createdAt)}
        </td>
        <td className="text-primary px-[14px] py-[10px]">{row.actorName}</td>
        <td className="px-[14px] py-[10px]">
          <span className="text-primary block">{typeName}</span>
          <span className="text-secondary block text-[11px]">
            {row.commandType}
          </span>
        </td>
        <td className="text-primary px-[14px] py-[10px]">{row.targetLabel}</td>
        <td className="px-[14px] py-[10px]">
          <div className="flex flex-col gap-1">
            {change && <p className="text-primary">{change}</p>}
            {/* 감사 문장은 끝까지 읽혀야 하므로 말줄임하지 않는다(SPEC §8). */}
            {row.reason && (
              <p className="text-secondary whitespace-pre-wrap">{row.reason}</p>
            )}
            {row.instruction && (
              <p className="text-secondary whitespace-pre-wrap">
                지침 · {row.instruction}
              </p>
            )}
            {row.activityState === 'canceled' && (
              <p className="text-secondary">
                {ACTIVITY_MESSAGES.cancelPrefix} · {row.canceledBy ?? '—'} ·{' '}
                {row.canceledAt ? formatTimestamp(row.canceledAt) : '—'}
                {row.cancelReason && ` · ${row.cancelReason}`}
              </p>
            )}
          </div>
        </td>
        <td className="px-[14px] py-[10px]">
          <span className={BADGE}>{state.badge}</span>
          {state.note && (
            <span className="text-secondary mt-1 block text-[11px]">
              {state.note}
            </span>
          )}
        </td>
        <td className="px-[14px] py-[10px] pr-[22px] text-right">
          <button
            type="button"
            className={OUTLINE_BUTTON}
            aria-expanded={isOpen}
            aria-controls={rawId}
            aria-label={rawLabel}
            onClick={() => setIsOpen((open) => !open)}
          >
            {ACTIVITY_MESSAGES.rawValues}
          </button>
        </td>
      </tr>
      {isOpen && (
        <tr className="border-border border-t">
          <td colSpan={COMMAND_COLUMN_COUNT} className="px-[22px] py-4">
            <dl
              id={rawId}
              role="group"
              aria-label={rawLabel}
              className="grid grid-cols-1 gap-3 lg:grid-cols-2"
            >
              {rawEntries(row).map((entry) => (
                <div key={entry.key} className="flex flex-col gap-1">
                  <dt className="text-secondary text-[11px]">{entry.key}</dt>
                  <dd>
                    <pre className="bg-muted text-primary overflow-x-auto rounded-[8px] px-3 py-2 text-[11.5px] whitespace-pre-wrap">
                      {JSON.stringify(entry.value, null, 2)}
                    </pre>
                  </dd>
                </div>
              ))}
            </dl>
          </td>
        </tr>
      )}
    </>
  )
}
