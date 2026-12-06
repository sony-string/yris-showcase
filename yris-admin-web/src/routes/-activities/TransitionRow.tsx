import { blockLabel } from '@/lib/block-labels'
import { formatTimestamp } from '@/lib/format-timestamp'
import type { TransitionRow as TransitionRowData } from '@/schemas/activities'
import { BADGE } from './controls'
import {
  FIRST_STATUS,
  describeCause,
  describeTransitionActor,
} from './messages'

interface TransitionRowProps {
  row: TransitionRowData
}

/**
 * 대상 뷰 한 줄 — 뷰 좌표 넷을 ` · `로 잇는다(`3화 · ko · 증거/추론 보드 · 판 4`). 이름 조회가 아니라
 * 나열이다 — 블록만 한국어 이름으로 바꾸고 모르는 값은 슬러그 그대로다.
 */
export function describeTransitionTarget(row: TransitionRowData) {
  return `${row.boundaryN}화 · ${row.lang} · ${blockLabel(row.blockType)} · 판 ${row.version}`
}

/**
 * 전이 한 줄 — 펼침이 없다(숨긴 원시 값이 없다). 눌리는 것도 없다(FR-7).
 *
 * 원인·상태가 모르는 값이면 원값이 그대로 선다(ARCH §5). 명령을 가리키는 줄·링크는 두지 않는다
 * (PRD §2 비목표).
 */
export function TransitionRow({ row }: TransitionRowProps) {
  const from = row.fromStatus ?? FIRST_STATUS
  return (
    <tr className="border-border border-t align-top text-[12.5px]">
      <td className="text-secondary px-[14px] py-[10px] pl-[22px] whitespace-nowrap">
        #{row.transitionId}
      </td>
      <td className="text-secondary px-[14px] py-[10px] whitespace-nowrap">
        {formatTimestamp(row.occurredAt)}
      </td>
      <td className="px-[14px] py-[10px]">
        <span className="text-primary block">{describeCause(row.cause)}</span>
        <span className="text-secondary block text-[11px]">{row.cause}</span>
      </td>
      <td className="text-primary px-[14px] py-[10px]">
        {describeTransitionTarget(row)}
      </td>
      <td className="px-[14px] py-[10px]">
        <div className="flex flex-col gap-1">
          <p className="text-primary">
            <span className={BADGE}>{from}</span>
            <span className="text-secondary mx-1">{' → '}</span>
            <span className={BADGE}>{row.toStatus}</span>
          </p>
          {/* 감사 문장은 끝까지 읽혀야 하므로 말줄임하지 않는다(SPEC §8). */}
          {row.reason && (
            <p className="text-secondary whitespace-pre-wrap">{row.reason}</p>
          )}
        </div>
      </td>
      <td className="text-primary px-[14px] py-[10px] pr-[22px] whitespace-nowrap">
        {describeTransitionActor(row.actor)}
      </td>
    </tr>
  )
}
