import { formatTimestamp } from '@/lib/format-timestamp'
import type { MemberDetail } from '@/schemas/members'
import { HISTORY_COLUMNS, MEMBER_MESSAGES, codeText } from './messages'
import { CARD } from './ui'

/**
 * 닉네임 변경 기록 — 어드민이 바꾼 기록만, 받은 순서(최근 순) 그대로(US-2.4).
 *
 * 맨 위 기록의 바꾼 뒤 값이 지금 값과 다르면 그 뒤에 누군가(대개 회원 본인) 다시 바꾼 것이다.
 * 회원 본인 변경은 기록에 없으니 그 사실만 머리에 알린다(ARCH §7).
 */
export function NicknameHistory({ detail }: { detail: MemberDetail }) {
  const changes = detail.nicknameChanges
  const latest = changes[0]
  const isRechanged =
    latest !== undefined &&
    (latest.afterNickname !== detail.nickname ||
      latest.afterNicknameCode !== detail.nicknameCode)
  const [timeHead, actorHead, beforeHead, afterHead, reasonHead] =
    HISTORY_COLUMNS

  return (
    <section
      aria-label={MEMBER_MESSAGES.historyTitle}
      className={`${CARD} gap-3 px-6 py-5`}
    >
      <div className="flex flex-wrap items-baseline justify-between gap-3">
        <h2 className="text-primary text-[15px] font-bold">
          {MEMBER_MESSAGES.historyTitle}
        </h2>
        <p className="text-secondary/70 text-[10px]">
          {MEMBER_MESSAGES.historyNote}
        </p>
      </div>

      {isRechanged && (
        <p role="status" className="text-brand-coral text-[12px] font-bold">
          {MEMBER_MESSAGES.historyRechanged}
        </p>
      )}

      {changes.length === 0 ? (
        <p className="border-border text-secondary/70 border-t pt-4 pb-1 text-center text-[11px]">
          {MEMBER_MESSAGES.historyEmpty}
        </p>
      ) : (
        <table
          aria-label={MEMBER_MESSAGES.historyTitle}
          className="w-full table-fixed text-left"
        >
          <thead className="text-secondary text-[10px] font-bold">
            <tr>
              <th scope="col" className="w-[19%] py-2 pr-3">
                {timeHead}
              </th>
              <th scope="col" className="w-[14%] py-2 pr-3">
                {actorHead}
              </th>
              <th scope="col" className="w-[26%] py-2 pr-3">
                {beforeHead}
              </th>
              <th scope="col" className="w-[22%] py-2 pr-3">
                {afterHead}
              </th>
              <th scope="col" className="py-2">
                {reasonHead}
              </th>
            </tr>
          </thead>
          <tbody className="text-primary text-[11px]">
            {changes.map((change, index) => (
              <tr
                // 기록은 고치지 않는 행이라 순서가 곧 정체다. 같은 시각 두 행도 자리로 갈린다.
                key={`${change.changedAt}-${index}`}
                className="border-border border-t align-top"
              >
                <td className="py-3 pr-3">
                  {formatTimestamp(change.changedAt)}
                </td>
                <td className="py-3 pr-3 break-all">{change.actorName}</td>
                <td className="text-secondary py-3 pr-3 break-all">
                  {change.beforeNickname}{' '}
                  <span className="text-secondary/70">
                    {codeText(change.beforeNicknameCode)}
                  </span>
                </td>
                <td className="py-3 pr-3 break-all">
                  <span className="font-bold">{change.afterNickname}</span>{' '}
                  <span className="text-secondary">
                    {codeText(change.afterNicknameCode)}
                  </span>
                </td>
                <td className="py-3 break-all whitespace-pre-wrap">
                  {change.reason}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </section>
  )
}
