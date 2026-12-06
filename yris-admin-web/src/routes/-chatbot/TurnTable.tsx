import { Fragment, useState } from 'react'
import { Link } from '@tanstack/react-router'
import type { ChatbotTurnRow } from '@/schemas/chatbot'
import {
  animeName,
  episodeCutText,
  formatCount,
  formatKstShort,
  ownerKindLabel,
  ownerShort,
} from './format'
import { isToggleClick } from './row-toggle'
import { TurnDetail } from './TurnDetail'
import { ExpandButton, MONO, ResultChip, TEXT_LINK } from './ui'

const HEADS = ['시각', '작품', '질문', '결과', '사용자', '토큰'] as const

/** 열 폭 — Figma `FDH356/Turn Row` 실측(120·160·400·116·112·72·116)의 비율. */
export const TURN_COLUMN_WIDTHS = [
  'w-[11%]',
  'w-[14.6%]',
  '',
  'w-[10.6%]',
  'w-[10.2%]',
  'w-[6.6%]',
  'w-[10.6%]',
]

/**
 * 턴 목록 표(`FDH356/Turn Row` 5168:103078). 행 아무 곳이나 누르면 바로 아래에 자세히 보기를
 * 펼치고 접는다 — 여러 행을 함께 펼칠 수 있다. 펼친 행 집합은 이 표의 지역 상태라, 부르는 쪽이
 * 필터·탭이 바뀔 때 `key`로 새로 세워 모두 접는다(SPEC §5).
 */
export function TurnTable({ rows }: { rows: ChatbotTurnRow[] }) {
  const [openIds, setOpenIds] = useState<ReadonlySet<number>>(new Set())

  function toggle(turnId: number) {
    setOpenIds((current) => {
      const next = new Set(current)
      if (next.has(turnId)) next.delete(turnId)
      else next.add(turnId)
      return next
    })
  }

  return (
    <table aria-label="턴 목록" className="w-full table-fixed text-left">
      <thead className="border-border text-secondary border-b text-[12px]">
        <tr>
          {HEADS.map((head, index) => (
            <th
              key={head}
              scope="col"
              className={`px-3 py-3 font-normal first:pl-4 ${TURN_COLUMN_WIDTHS[index]}`}
            >
              {head}
            </th>
          ))}
          <th scope="col" className={`px-3 py-3 ${TURN_COLUMN_WIDTHS[6]}`}>
            <span className="sr-only">동작</span>
          </th>
        </tr>
      </thead>
      <tbody className="text-primary text-[13px]">
        {rows.map((row) => {
          const isOpen = openIds.has(row.turnId)
          return (
            <Fragment key={row.turnId}>
              <tr
                aria-label={`#${row.turnId}`}
                onClick={(event) => {
                  if (isToggleClick(event)) toggle(row.turnId)
                }}
                className={`border-border cursor-pointer border-t align-top first:border-t-0 ${
                  isOpen ? 'bg-brand-coral-tint' : 'hover:bg-muted/40'
                }`}
              >
                <td className={`${MONO} py-3.5 pr-3 pl-4`}>
                  {formatKstShort(row.createdAt)}
                </td>
                <td className="px-3 py-3.5">
                  <p className="truncate font-medium">
                    {animeName(row.animeId, row.animeTitle)}
                  </p>
                  <p className="text-secondary text-[12px]">
                    {episodeCutText(row.episodeCut)}
                  </p>
                </td>
                <td className="px-3 py-3.5">
                  <p className="line-clamp-2 font-medium">{row.question}</p>
                </td>
                <td className="px-3 py-3.5">
                  <ResultChip result={row.result} />
                </td>
                <td className="px-3 py-3.5" title={row.owner.id}>
                  <p className={MONO}>{ownerShort(row.owner)}</p>
                  <p className="text-secondary text-[12px]">
                    {ownerKindLabel(row.owner)}
                  </p>
                </td>
                <td className={`${MONO} px-3 py-3.5`}>
                  {formatCount(row.totalTokens)}
                </td>
                <td className="px-3 py-3">
                  <span className="flex items-center justify-end gap-2">
                    <Link
                      to="/chatbot/conversations/$conversationId"
                      params={{ conversationId: row.conversationId }}
                      search={{ turn: row.turnId }}
                      className={TEXT_LINK}
                    >
                      대화 보기
                    </Link>
                    <ExpandButton
                      isOpen={isOpen}
                      label={`#${row.turnId} 자세히 보기`}
                      onToggle={() => toggle(row.turnId)}
                    />
                  </span>
                </td>
              </tr>
              {isOpen && (
                <tr className="bg-brand-coral-tint">
                  <td colSpan={7} className="px-3 pt-1 pb-3">
                    <div className="bg-surface rounded-[10px] p-4">
                      <TurnDetail turnId={row.turnId} />
                    </div>
                  </td>
                </tr>
              )}
            </Fragment>
          )
        })}
      </tbody>
    </table>
  )
}
