import type { CowatchBotAccountItem } from '@/schemas/cowatch-bot-accounts'
import { formatShortTimestamp } from '@/lib/format-timestamp'
import { BUTTON, TABLE, TableCard } from '../-cowatch-titles/ui'
import { accountLabel, usingBotText } from './display'
import { ACCOUNT_MESSAGES } from './messages'

interface AccountTableProps {
  accounts: CowatchBotAccountItem[]
  reachable: boolean
  /** 지우기 요청 중인 계정 — 그 행의 「지우기」만 잠근다. */
  isDeleting: (uid: string) => boolean
  onDelete: (account: CowatchBotAccountItem) => void
}

const COLUMNS = ACCOUNT_MESSAGES.columns

/**
 * 봇 계정 표(6A) — 받은 순서(만든 시각 최신순) 그대로 그린다. 화면은 다시 정렬하지 않는다.
 *
 * 만든 어드민은 그리지 않는다(계약 칸만, ARCH-FDH-336 §5 ①). 「지우기」는 쓰는 봇 상태·연결 실패와 관계없이
 * 모든 행에서 켠다 — 돌고 있으면 서버가 409로 거절하고 화면은 그 뒤 6C를 띄운다.
 */
export function AccountTable({
  accounts,
  reachable,
  isDeleting,
  onDelete,
}: AccountTableProps) {
  return (
    <TableCard label="봇 계정 목록" foot={ACCOUNT_MESSAGES.listFoot}>
      <table className={TABLE.table} aria-label="봇 계정 목록">
        <thead>
          <tr className={TABLE.headRow}>
            <th scope="col" className={TABLE.th}>
              {COLUMNS.nickname}
            </th>
            <th scope="col" className={TABLE.th}>
              {COLUMNS.code}
            </th>
            <th scope="col" className={TABLE.th}>
              {COLUMNS.createdAt}
            </th>
            <th scope="col" className={TABLE.th}>
              {COLUMNS.usingBot}
            </th>
            <th scope="col" className={TABLE.th}>
              <span className="sr-only">{COLUMNS.remove}</span>
            </th>
          </tr>
        </thead>
        <tbody>
          {accounts.map((account) => (
            <tr
              key={account.uid}
              className={TABLE.row}
              aria-label={accountLabel(account)}
            >
              <td className={`${TABLE.td} font-bold`}>{account.nickname}</td>
              <td className={TABLE.td}>#{account.nicknameCode}</td>
              <td className={TABLE.td}>
                {formatShortTimestamp(account.createdAt)}
              </td>
              <td className={TABLE.td}>
                {usingBotText(account.bot, reachable)}
              </td>
              <td className={`${TABLE.td} text-right`}>
                <button
                  type="button"
                  className={BUTTON.small}
                  disabled={isDeleting(account.uid)}
                  onClick={() => onDelete(account)}
                >
                  {ACCOUNT_MESSAGES.remove}
                </button>
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </TableCard>
  )
}
