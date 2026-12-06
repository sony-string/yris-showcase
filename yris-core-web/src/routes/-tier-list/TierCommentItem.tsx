import type { ReactNode } from 'react'
import { useMutation } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { fetchTierReplies } from '@/api/tier-list'
import { formatLastTurnTime } from '@/components/chat/chat-time'
import { useLanguage } from '@/hooks/use-language'
import type { TierComment, TierReply } from '@/schemas/tier-list'
import { hiddenReplyCount, repliesCursor } from './tier-comments'
import { MemberBadgeIcon, ReplyIcon } from './TierListIcons'

export interface TierCommentActions {
  onReply: (comment: TierComment) => void
  onDelete: (comment: TierReply) => void
  onReport: (comment: TierReply) => void
  onRepliesLoaded: (parentId: number, replies: TierReply[]) => void
}

interface CommentBodyProps {
  comment: TierReply
  /** 시각을 잰 기준 — 목록을 받은 시각이다(렌더 중에 시계를 읽지 않는다). */
  now: number
  isReply: boolean
  onReply?: () => void
  onDelete: () => void
  onReport: () => void
}

const ACTION = 'text-secondary hover:text-primary h-8 rounded-md px-2 text-sm'

function CommentBody({
  comment,
  now,
  isReply,
  onReply,
  onDelete,
  onReport,
}: CommentBodyProps) {
  const { t } = useTranslation()
  const language = useLanguage()
  const name = comment.author?.name ?? t('tierList.comment.unknownName')
  const isMember = comment.author?.member === true
  // 비회원 댓글은 비밀번호로 누구나 지울 수 있고, 회원 댓글은 쓴 사람만 지운다.
  const canDelete = !isMember || comment.mine
  const time =
    formatLastTurnTime(comment.createdAt, now, language) ??
    t('tierList.time.justNow')

  return (
    <div className="flex flex-col gap-1">
      <div className="flex flex-wrap items-center gap-1.5 text-sm">
        {isReply && <ReplyIcon className="text-secondary size-3.5" />}
        <b
          data-clarity-mask="true"
          className="text-primary text-base font-bold"
        >
          {name}
        </b>
        {isMember && (
          <MemberBadgeIcon
            aria-label={t('tierList.comment.member')}
            className="size-3.5"
          />
        )}
        <span className="text-secondary">{time}</span>
      </div>
      <p
        data-clarity-mask="true"
        className={`text-primary leading-relaxed wrap-anywhere whitespace-pre-wrap ${isReply ? 'pl-5 text-base' : 'text-base'}`}
      >
        {comment.body}
      </p>
      <div className={`flex gap-1 ${isReply ? 'pl-3' : '-ml-2'}`}>
        {onReply && (
          <button
            type="button"
            className={`${ACTION} text-primary font-medium`}
            onClick={onReply}
          >
            {t('tierList.comment.reply')}
          </button>
        )}
        {canDelete && (
          <button
            type="button"
            className={ACTION}
            aria-label={t('tierList.comment.deleteOf', { name })}
            onClick={onDelete}
          >
            {t('tierList.comment.delete')}
          </button>
        )}
        {!comment.mine && (
          <button
            type="button"
            className={ACTION}
            aria-label={t('tierList.comment.reportOf', { name })}
            onClick={onReport}
          >
            {t('tierList.comment.report')}
          </button>
        )}
      </div>
    </div>
  )
}

interface TierCommentItemProps extends TierCommentActions {
  comment: TierComment
  now: number
  /** 이 화면에서 단 답글 id — 「답글 더 보기」 기준에서 뺀다. */
  postedReplyIds: ReadonlySet<number>
  /** 이 댓글에 연 답글 쓰기 칸(PC) — 댓글 바로 아래, 답글 목록 위에 둔다. */
  replyComposer?: ReactNode
  /** 휴대폰 시트에서 지금 답글을 다는 댓글 — 쓰기 칸이 시트 아래에 떨어져 있어 강조한다. */
  isReplyTarget?: boolean
}

/** 최상위 댓글 하나와 그 답글(오래된순 · 들여쓰기) — 답글에는 「답글 달기」가 없다(R-6 대댓글 1단계). */
export function TierCommentItem({
  comment,
  now,
  postedReplyIds,
  replyComposer,
  isReplyTarget = false,
  onReply,
  onDelete,
  onReport,
  onRepliesLoaded,
}: TierCommentItemProps) {
  const { t } = useTranslation()
  const hidden = hiddenReplyCount(comment)
  const more = useMutation({
    mutationFn: () =>
      fetchTierReplies(comment.id, repliesCursor(comment, postedReplyIds)),
    onSuccess: (result) => onRepliesLoaded(comment.id, result.replies),
  })
  const hasReplies = comment.replies.length > 0 || hidden > 0

  return (
    <article
      aria-current={isReplyTarget || undefined}
      className={`border-border flex flex-col gap-2.5 border-t pt-3.5 ${isReplyTarget ? 'bg-muted -mx-4 px-4 pb-3' : ''}`}
    >
      {comment.deleted ? (
        <p className="text-secondary text-base">
          {t('tierList.comment.deleted')}
        </p>
      ) : (
        <CommentBody
          comment={comment}
          now={now}
          isReply={false}
          onReply={() => onReply(comment)}
          onDelete={() => onDelete(comment)}
          onReport={() => onReport(comment)}
        />
      )}
      {(hasReplies || replyComposer) && (
        <div className="border-border ml-2 flex flex-col gap-3 border-l-2 pl-4">
          {replyComposer}
          {comment.replies.map((reply) => (
            <CommentBody
              key={reply.id}
              comment={reply}
              now={now}
              isReply
              onDelete={() => onDelete(reply)}
              onReport={() => onReport(reply)}
            />
          ))}
          {hidden > 0 && (
            <button
              type="button"
              className="text-primary h-8 self-start rounded-md px-2 text-sm font-bold"
              disabled={more.isPending}
              onClick={() => more.mutate()}
            >
              {more.isError
                ? t('tierList.comment.repliesFailed')
                : t('tierList.comment.moreReplies', { count: hidden })}
            </button>
          )}
        </div>
      )}
    </article>
  )
}
