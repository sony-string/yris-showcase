import { TIER_REPORT_REASONS } from '@/schemas/tier-list'
import type { TierChatReportGroup, TierReportGroup } from '@/schemas/tier-list'
import { BUTTON } from '../-cowatch-titles/ui'
import { relativeTime } from '../-cowatch-titles/display'
import {
  CHAT_RESOLUTION_LABELS,
  REASON_LABELS,
  TIER_MESSAGES,
} from './messages'
import { AuthorName, BoardLink } from './ui'

/** 「댓글 삭제」 — 빨간 바탕 작은 주 단추. */
const DANGER =
  'bg-red-vivid text-on-accent inline-flex items-center justify-center rounded-[10px] px-[14px] py-[9px] text-[12px] leading-none font-bold whitespace-nowrap disabled:cursor-not-allowed disabled:opacity-50'

/**
 * 신고 카드 하나 = 댓글 하나(시안 AdminReports). 처리 끝 카드(`onResolve` 없음)에는 단추가 없다.
 */
export function ReportCard({
  group,
  isBusy,
  onResolve,
}: {
  group: TierReportGroup
  isBusy: boolean
  onResolve?: (action: 'DISMISS' | 'DELETE_COMMENT') => void
}) {
  const body =
    group.deleted || group.body === null
      ? TIER_MESSAGES.deletedComment
      : group.body

  return (
    <article
      aria-label={`${group.authorName ?? TIER_MESSAGES.unnamed}의 댓글 신고`}
      className="bg-surface flex items-start gap-5 rounded-[12px] px-[18px] py-4"
    >
      <div className="flex min-w-0 flex-1 flex-col gap-2">
        <p className="text-secondary flex flex-wrap items-center gap-2 text-[11px]">
          <AuthorName name={group.authorName} member={group.member} />
          <span aria-hidden>·</span>
          <BoardLink boardId={group.boardId} boardTitle={group.boardTitle} />
          <span aria-hidden>·</span>
          <span>{`최근 신고 ${relativeTime(group.lastReportedAt)}`}</span>
        </p>
        <p
          className={`text-[13px] leading-relaxed ${group.deleted ? 'text-secondary' : 'text-primary'}`}
        >
          {body}
        </p>
        <ReportReasons group={group} />
      </div>
      {onResolve !== undefined && (
        <div className="flex shrink-0 gap-1.5">
          <button
            type="button"
            className={BUTTON.outlineMd}
            disabled={isBusy}
            onClick={() => onResolve('DISMISS')}
          >
            문제 없음
          </button>
          <button
            type="button"
            className={DANGER}
            disabled={isBusy}
            onClick={() => onResolve('DELETE_COMMENT')}
          >
            댓글 삭제
          </button>
        </div>
      )}
    </article>
  )
}

/**
 * 신고 카드 하나 = 채팅 메시지 하나. 원본이 없어 복사본만 보이고, 보낸 사람은 이름뿐이다. 처리 끝 카드(`onResolve`
 * 없음)에는 단추 대신 처리 결과가 있다.
 */
export function ChatReportCard({
  group,
  isBusy,
  onResolve,
}: {
  group: TierChatReportGroup
  isBusy: boolean
  onResolve?: (action: 'DISMISS' | 'CONFIRM') => void
}) {
  const authorName = group.authorName ?? TIER_MESSAGES.unnamed

  return (
    <article
      aria-label={`${authorName}의 채팅 신고`}
      className="bg-surface flex items-start gap-5 rounded-[12px] px-[18px] py-4"
    >
      <div className="flex min-w-0 flex-1 flex-col gap-2">
        <p className="text-secondary flex flex-wrap items-center gap-2 text-[11px]">
          <span className="text-primary font-bold">{authorName}</span>
          <span aria-hidden>·</span>
          <BoardLink boardId={group.boardId} boardTitle={group.boardTitle} />
          <span aria-hidden>·</span>
          <span>{`${relativeTime(group.sentAt)} 보냄`}</span>
          <span aria-hidden>·</span>
          <span>{`최근 신고 ${relativeTime(group.lastReportedAt)}`}</span>
        </p>
        <p className="text-primary text-[13px] leading-relaxed wrap-anywhere">
          {group.body}
        </p>
        <ReportReasons group={group} />
      </div>
      {onResolve !== undefined && (
        <div className="flex shrink-0 gap-1.5">
          <button
            type="button"
            className={BUTTON.outlineMd}
            disabled={isBusy}
            onClick={() => onResolve('DISMISS')}
          >
            {CHAT_RESOLUTION_LABELS.DISMISSED}
          </button>
          <button
            type="button"
            className={DANGER}
            disabled={isBusy}
            onClick={() => onResolve('CONFIRM')}
          >
            {CHAT_RESOLUTION_LABELS.CONFIRMED}
          </button>
        </div>
      )}
      {group.resolution !== null && (
        <span className="bg-muted text-primary shrink-0 rounded-full px-2.5 py-[3px] text-[11px] font-bold">
          {CHAT_RESOLUTION_LABELS[group.resolution]}
        </span>
      )}
    </article>
  )
}

/** 신고 건수와 사유 칩(사유 표 순서, 0건 사유 뺌) · 기타 사유 글 — 댓글·채팅 카드가 같이 쓴다. */
function ReportReasons({
  group,
}: {
  group: Pick<TierReportGroup, 'reportCount' | 'reasonCounts' | 'otherReasons'>
}) {
  const reasons = TIER_REPORT_REASONS.flatMap((reason) => {
    const count = group.reasonCounts[reason] ?? 0
    return count > 0 ? [`${REASON_LABELS[reason]} ${count}`] : []
  })

  return (
    <>
      <ul aria-label="신고 사유" className="flex flex-wrap gap-1.5">
        <li className="bg-red-subtle text-red-vivid rounded-full px-2.5 py-[3px] text-[11px] font-bold">
          {`신고 ${group.reportCount}건`}
        </li>
        {reasons.map((reason) => (
          <li
            key={reason}
            className="bg-muted text-primary rounded-full px-2.5 py-[3px] text-[11px]"
          >
            {reason}
          </li>
        ))}
      </ul>
      {group.otherReasons.length > 0 && (
        <p className="text-secondary text-[12px]">
          {`기타 사유: ${group.otherReasons.join(' · ')}`}
        </p>
      )}
    </>
  )
}
