import { Link, useNavigate } from '@tanstack/react-router'
import type { ChatbotConversationRow } from '@/schemas/chatbot'
import { animeName, formatKstShort, ownerKindLabel, ownerShort } from './format'
import { isToggleClick } from './row-toggle'
import { MONO, TEXT_LINK } from './ui'

/** 열 머리와 폭 — Figma `FDH356/Conversation Row` 실측(116·160·210·386·40·112·72)의 비율. */
const COLUMNS = [
  { head: '마지막 턴', width: 'w-[10.6%]' },
  { head: '작품', width: 'w-[14.6%]' },
  { head: '대화 제목', width: 'w-[19.2%]' },
  { head: '마지막 질문', width: '' },
  { head: '턴', width: 'w-[5%]' },
  { head: '사용자', width: 'w-[10.2%]' },
] as const

/**
 * 대화 목록 표(`FDH356/Conversation Row` 5168:103079). 행은 펼치지 않는다 — 누르면 그 대화
 * 화면으로 간다. 행 안의 「대화 보기」 링크가 같은 곳으로 가는 키보드 경로다.
 */
export function ConversationTable({
  rows,
}: {
  rows: ChatbotConversationRow[]
}) {
  const navigate = useNavigate()

  return (
    <table aria-label="대화 목록" className="w-full table-fixed text-left">
      <thead className="border-border text-secondary border-b text-[12px]">
        <tr>
          {COLUMNS.map(({ head, width }) => (
            <th
              key={head}
              scope="col"
              className={`px-3 py-3 font-normal first:pl-4 ${width}`}
            >
              {head}
            </th>
          ))}
          <th scope="col" className="w-[8%] px-3 py-3">
            <span className="sr-only">동작</span>
          </th>
        </tr>
      </thead>
      <tbody className="text-primary text-[13px]">
        {rows.map((row) => (
          <tr
            key={row.conversationId}
            onClick={(event) => {
              if (!isToggleClick(event)) return
              void navigate({
                to: '/chatbot/conversations/$conversationId',
                params: { conversationId: row.conversationId },
              })
            }}
            className="border-border hover:bg-muted/40 cursor-pointer border-t align-top first:border-t-0"
          >
            <td className={`${MONO} py-3.5 pr-3 pl-4`}>
              {formatKstShort(row.lastTurnAt)}
            </td>
            <td className="truncate px-3 py-3.5 font-medium">
              {animeName(row.animeId, row.animeTitle)}
            </td>
            <td className="truncate px-3 py-3.5" title={row.title}>
              {row.title}
            </td>
            <td className="px-3 py-3.5">
              <p className="line-clamp-2 font-medium">{row.lastQuestion}</p>
            </td>
            <td className={`${MONO} px-3 py-3.5`}>{row.turnCount}</td>
            <td className="px-3 py-3.5" title={row.owner.id}>
              <p className={MONO}>{ownerShort(row.owner)}</p>
              <p className="text-secondary text-[12px]">
                {ownerKindLabel(row.owner)}
              </p>
            </td>
            <td className="px-3 py-3 text-right">
              <Link
                to="/chatbot/conversations/$conversationId"
                params={{ conversationId: row.conversationId }}
                className={TEXT_LINK}
              >
                대화 보기
              </Link>
            </td>
          </tr>
        ))}
      </tbody>
    </table>
  )
}
