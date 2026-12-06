import { Link } from '@tanstack/react-router'
import { formatDate } from '@/lib/format-timestamp'
import type { MemberRow } from '@/schemas/members'
import {
  MEMBER_MESSAGES,
  MEMBER_TABLE_COLUMNS,
  codeText,
  openLabel,
} from './messages'
import { BUTTON } from './ui'

/**
 * 회원 목록 표 — 닉네임 · 식별 코드 · 가입일 · 「열기」(SD-2).
 *
 * 행은 서버가 준 순서 그대로 그린다(가입일 최신순). 닉네임은 링크가 아니다 — 상세로 가는 길은
 * 「열기」 하나다. 상세 GET 한 번이 열람 기록 한 행이라(SD-5) 실수로 눌리는 넓은 자리를 두지 않는다.
 */
export function MemberTable({ rows }: { rows: MemberRow[] }) {
  const [nicknameHead, codeHead, joinedHead, actionHead] = MEMBER_TABLE_COLUMNS
  return (
    <table
      aria-label={MEMBER_MESSAGES.tableLabel}
      className="w-full table-fixed text-left"
    >
      <thead className="border-border bg-muted/40 text-secondary border-b text-[10px] font-bold">
        <tr>
          <th scope="col" className="w-[37%] px-5 py-2.5">
            {nicknameHead}
          </th>
          <th scope="col" className="w-[18%] px-3 py-2.5">
            {codeHead}
          </th>
          <th scope="col" className="px-3 py-2.5">
            {joinedHead}
          </th>
          <th scope="col" className="w-[90px] px-5 py-2.5">
            {/* 시안은 이 칸 머리를 비워 둔다 — 글자는 읽어 주는 이름으로만 남긴다. */}
            <span className="sr-only">{actionHead}</span>
          </th>
        </tr>
      </thead>
      <tbody className="text-primary text-[11px]">
        {rows.map((row) => (
          <tr key={row.uid} className="border-border border-t first:border-t-0">
            <td className="truncate px-5 py-[9px] text-[12px] font-bold">
              {row.nickname}
            </td>
            <td className="px-3 py-[9px]">{codeText(row.nicknameCode)}</td>
            <td className="px-3 py-[9px]">{formatDate(row.joinedAt)}</td>
            <td className="px-5 py-[6px] text-right">
              <Link
                to="/members/$uid"
                params={{ uid: row.uid }}
                aria-label={openLabel(row.nickname, row.nicknameCode)}
                className={BUTTON.small}
              >
                {MEMBER_MESSAGES.open}
              </Link>
            </td>
          </tr>
        ))}
      </tbody>
    </table>
  )
}
