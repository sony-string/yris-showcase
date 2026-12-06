import type { TierComment } from '@/schemas/tier-list'
import { TABLE } from '../-cowatch-titles/ui'
import { relativeTime } from '../-cowatch-titles/display'
import { TIER_MESSAGES } from './messages'
import { AuthorName, BoardLink, DANGER_SMALL } from './ui'

/**
 * 티어표 댓글 표(시안 AdminComments) — 받은 순서(최신순) 그대로 그린다. 삭제된 댓글은 내용 자리에
 * 「삭제된 댓글입니다」, 관리 자리에 「삭제됨」만 둔다 — 누가 지웠는지는 그리지 않는다.
 */
export function CommentTable({
  comments,
  busyIds,
  onDelete,
}: {
  comments: TierComment[]
  busyIds: ReadonlySet<number>
  onDelete: (comment: TierComment) => void
}) {
  return (
    <table className={TABLE.table} aria-label="티어표 댓글">
      <thead>
        <tr className={TABLE.headRow}>
          <th scope="col" className={TABLE.th}>
            내용
          </th>
          <th scope="col" className={`${TABLE.th} w-[150px]`}>
            작성자
          </th>
          <th scope="col" className={`${TABLE.th} w-[200px]`}>
            티어표
          </th>
          <th scope="col" className={`${TABLE.th} w-16`}>
            신고
          </th>
          <th scope="col" className={`${TABLE.th} w-20`}>
            작성
          </th>
          <th scope="col" className={`${TABLE.th} w-20 text-right`}>
            관리
          </th>
        </tr>
      </thead>
      <tbody>
        {comments.map((comment) => (
          <tr
            key={comment.id}
            aria-label={
              comment.deleted
                ? TIER_MESSAGES.deletedComment
                : (comment.body ?? undefined)
            }
            className={TABLE.row}
          >
            <td
              className={`${TABLE.td} ${comment.deleted ? 'text-secondary' : ''}`}
            >
              {comment.parentId !== null && (
                <span className="text-secondary mr-1.5 text-[10px] font-bold">
                  {TIER_MESSAGES.reply}
                </span>
              )}
              {comment.deleted ? TIER_MESSAGES.deletedComment : comment.body}
            </td>
            <td className={TABLE.td}>
              <AuthorName name={comment.authorName} member={comment.member} />
            </td>
            <td className={TABLE.td}>
              <BoardLink
                boardId={comment.boardId}
                boardTitle={comment.boardTitle}
              />
            </td>
            <td
              className={`${TABLE.td} ${comment.reportCount > 0 ? 'text-red-vivid font-bold' : 'text-secondary'}`}
            >
              {comment.reportCount > 0 ? `${comment.reportCount}건` : '—'}
            </td>
            <td className={`${TABLE.td} text-secondary whitespace-nowrap`}>
              {relativeTime(comment.createdAt)}
            </td>
            <td className={`${TABLE.td} text-right`}>
              {comment.deleted ? (
                <span className="text-secondary">{TIER_MESSAGES.deleted}</span>
              ) : (
                <button
                  type="button"
                  className={DANGER_SMALL}
                  disabled={busyIds.has(comment.id)}
                  onClick={() => onDelete(comment)}
                >
                  삭제
                </button>
              )}
            </td>
          </tr>
        ))}
      </tbody>
    </table>
  )
}
