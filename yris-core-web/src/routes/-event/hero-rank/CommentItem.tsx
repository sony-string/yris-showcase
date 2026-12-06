import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { formatLastTurnTime } from '@/components/chat/chat-time'
import { useLanguage } from '@/hooks/use-language'
import type { EventComment } from '@/schemas/event-kurumi'
import { GradeLabel } from './GradeLabel'
import { fromSharedScore, gradeOf, rankOf } from './hero-rank-data'
import { FOCUS_RING } from './hr-theme'

interface CommentItemProps {
  comment: EventComment
  now: number
  isBusy: boolean
  onDelete: () => void
  onReport: () => void
}

/** 이 이벤트가 댓글에 남기는 결과의 게임 이름 — 결과 코드는 총점×10(공유 주소 `?s=` 값과 같다). */
export const COMMENT_RESULT_GAME = 'exam'

/** 댓글의 결과 코드를 총점으로 — 이 이벤트 결과가 아니거나 범위 밖이면 null(결과 꼬리표 없이 보인다). */
function totalOf(comment: EventComment): number | null {
  const result = comment.result
  if (result === null || result.game !== COMMENT_RESULT_GAME) return null
  const shared = Number(result.code)
  if (!Number.isInteger(shared) || shared < 0 || shared > 1000) return null
  return fromSharedScore(shared)
}

const ACTION = `text-xs font-black text-(--hr-ink-soft) underline-offset-2 hover:underline ${FOCUS_RING}`

/**
 * 댓글 한 줄 — 쓴 사람의 등급 꼬리표(S급은 빨강, 그 밖의 합격은 노랑, 불합격은 회색)·이름·지난 시간, 본문, 그리고
 * 내 댓글이면 「지우기」, 남의 댓글이면 「신고」. 둘 다 한 번 더 묻고 나서 보낸다(같은 줄 안에서 묻는다).
 */
export function CommentItem({
  comment,
  now,
  isBusy,
  onDelete,
  onReport,
}: CommentItemProps) {
  const { t } = useTranslation()
  const language = useLanguage()
  const [isConfirming, setIsConfirming] = useState(false)
  const total = totalOf(comment)
  const grade = total === null ? null : gradeOf(total)
  const author =
    comment.authorType === 'MEMBER' && comment.authorCode !== null
      ? `${comment.authorName}#${comment.authorCode}`
      : comment.authorName

  return (
    <li className="flex flex-col gap-1.5 border-t-2 border-dashed border-(--hr-ink)/15 py-3 first:border-t-0">
      <div className="flex flex-wrap items-center gap-x-2 gap-y-1">
        {grade !== null && total !== null && (
          <span
            className={`rounded-full border-2 border-(--hr-ink) px-2 text-[11px] font-black ${
              grade === 'S'
                ? 'bg-(--hr-red) text-white'
                : grade === 'fail'
                  ? 'bg-[#d9d9de] text-(--hr-ink)'
                  : 'bg-(--hr-yellow) text-(--hr-ink)'
            }`}
          >
            <GradeLabel grade={grade} rank={rankOf(total)} />
          </span>
        )}
        <span className="text-sm font-black break-all">{author}</span>
        <time
          dateTime={comment.createdAt}
          className="text-xs font-bold text-(--hr-ink-soft)"
        >
          {formatLastTurnTime(comment.createdAt, now, language)}
        </time>
      </div>
      <p className="text-sm leading-relaxed font-bold break-words whitespace-pre-line">
        {comment.content}
      </p>
      <div className="flex items-center justify-end gap-3">
        {isConfirming ? (
          <>
            <span className="text-xs font-bold text-(--hr-ink-soft)">
              {comment.mine
                ? t('event.heroRank.comments.deleteConfirm')
                : t('event.heroRank.comments.reportConfirm')}
            </span>
            <button
              type="button"
              disabled={isBusy}
              onClick={() => {
                setIsConfirming(false)
                if (comment.mine) onDelete()
                else onReport()
              }}
              className={`${ACTION} text-(--hr-red)`}
            >
              {comment.mine
                ? t('event.heroRank.comments.delete')
                : t('event.heroRank.comments.report')}
            </button>
            <button
              type="button"
              onClick={() => setIsConfirming(false)}
              className={ACTION}
            >
              {t('event.heroRank.comments.cancel')}
            </button>
          </>
        ) : (
          <button
            type="button"
            onClick={() => setIsConfirming(true)}
            className={ACTION}
          >
            {comment.mine
              ? t('event.heroRank.comments.delete')
              : t('event.heroRank.comments.report')}
          </button>
        )}
      </div>
    </li>
  )
}
