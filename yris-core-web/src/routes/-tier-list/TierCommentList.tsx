import { useState } from 'react'
import { useMutation } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import { fetchNewTierComments } from '@/api/tier-list'
import { InlineFailure } from '@/components/InlineFailure'
import type { TierComment, TierReply } from '@/schemas/tier-list'
import { DeleteCommentDialog, ReportCommentDialog } from './CommentDialogs'
import { CommentComposer } from './CommentComposer'
import {
  appendReplies,
  countUnseen,
  newestTopId,
  prependComments,
  removeComment,
} from './tier-comments'
import { TierCommentItem } from './TierCommentItem'
import { ArrowUpIcon } from './TierListIcons'
import type { TierCommentFeed } from './use-tier-comment-feed'
import { useTierComments } from './use-tier-comments'

interface TierCommentListProps {
  boardId: string
  feed: TierCommentFeed
  /** 휴대폰 시트 — 목록이 안에서 스크롤되고 쓰기 칸이 아래에 붙는다(시안 CommentsMobile). */
  isPhone: boolean
}

type DialogTarget = { kind: 'delete' | 'report'; comment: TierReply } | null

/** 댓글 목록·쓰기·새 댓글·삭제·신고(SPEC-FDH-392-social-web §2). */
export function TierCommentList({
  boardId,
  feed,
  isPhone,
}: TierCommentListProps) {
  const { t } = useTranslation()
  const { query, patch, shiftCount, reload } = useTierComments(boardId)
  const [replyTo, setReplyTo] = useState<{ id: number; name: string } | null>(
    null,
  )
  const [target, setTarget] = useState<DialogTarget>(null)
  const [postedReplyIds, setPostedReplyIds] = useState<ReadonlySet<number>>(
    () => new Set(),
  )
  const newCount = countUnseen(feed.unseen, query.data)
  const loadNew = useMutation({
    mutationFn: async () => {
      const after = newestTopId(query.data)
      return after === null ? null : fetchNewTierComments(boardId, after)
    },
    onSuccess: (result) => {
      feed.clearUnseen()
      if (result === null || result.hasMore) reload()
      else patch((data) => prependComments(data, result.comments))
    },
  })

  function handlePosted(comment: TierComment | TierReply) {
    const { parentId } = comment
    if (parentId === null) {
      patch((data) =>
        prependComments(data, [{ replyCount: 0, replies: [], ...comment }]),
      )
    } else {
      setPostedReplyIds((previous) => new Set(previous).add(comment.id))
      patch((data) => appendReplies(data, parentId, [comment]))
      setReplyTo(null)
    }
  }

  function handleDeleted(comment: TierReply) {
    patch((data) => removeComment(data, comment))
    shiftCount(-1)
    setTarget(null)
  }

  const actions = {
    onReply: (comment: TierComment) =>
      setReplyTo({
        id: comment.id,
        name: comment.author?.name ?? t('tierList.comment.unknownName'),
      }),
    onDelete: (comment: TierReply) => setTarget({ kind: 'delete', comment }),
    onReport: (comment: TierReply) => setTarget({ kind: 'report', comment }),
    onRepliesLoaded: (parentId: number, replies: TierReply[]) =>
      patch((data) => appendReplies(data, parentId, replies)),
  }

  function renderList() {
    if (query.isPending) {
      return (
        <p className="text-secondary py-4 text-center text-base">
          {t('tierList.comment.loading')}
        </p>
      )
    }
    if (query.isError) {
      return (
        <InlineFailure
          message={t('tierList.comment.loadFailed')}
          retryLabel={t('tierList.retry')}
          onRetry={() => void query.refetch()}
        />
      )
    }
    const comments = query.data.pages.flatMap((page) => page.comments)
    if (comments.length === 0) {
      return (
        <p className="text-secondary py-4 text-center text-base">
          {t('tierList.comment.empty')}
        </p>
      )
    }
    return (
      <>
        {comments.map((comment) => (
          <TierCommentItem
            key={comment.id}
            comment={comment}
            now={query.dataUpdatedAt}
            postedReplyIds={postedReplyIds}
            isReplyTarget={isPhone && replyTo?.id === comment.id}
            replyComposer={
              !isPhone &&
              replyTo?.id === comment.id && (
                <CommentComposer
                  boardId={boardId}
                  replyTo={replyTo}
                  onReplyCancel={() => setReplyTo(null)}
                  onPosted={handlePosted}
                  isCompact={false}
                />
              )
            }
            {...actions}
          />
        ))}
        {query.hasNextPage && (
          <Button
            width="100%"
            label={t('tierList.comment.more')}
            isLoading={query.isFetchingNextPage}
            onClick={() => void query.fetchNextPage()}
          />
        )}
      </>
    )
  }

  // 맨 위(휴대폰은 시트 아래) 쓰기 칸은 최상위 댓글 전용 — 답글 쓰기 칸은 PC는 그 댓글 아래, 휴대폰은 이 칸 자리에 따로 연다.
  const composer = (
    <CommentComposer
      boardId={boardId}
      onPosted={handlePosted}
      isCompact={isPhone}
    />
  )
  const newButton = newCount > 0 && (
    <button
      type="button"
      onClick={() => loadNew.mutate()}
      disabled={loadNew.isPending}
      className="border-brand-coral text-brand-coral bg-surface flex h-10 shrink-0 items-center gap-1.5 self-center rounded-full border px-4 text-sm font-bold"
    >
      <ArrowUpIcon className="size-4" />
      {t('tierList.comment.loadNew', { count: newCount })}
    </button>
  )
  const dialog =
    target === null ? null : target.kind === 'delete' ? (
      <DeleteCommentDialog
        comment={target.comment}
        onClose={() => setTarget(null)}
        onDeleted={handleDeleted}
      />
    ) : (
      <ReportCommentDialog
        comment={target.comment}
        isSheet={isPhone}
        onClose={() => setTarget(null)}
      />
    )

  if (isPhone) {
    return (
      <>
        <div className="flex min-h-0 flex-1 flex-col gap-3 overflow-y-auto overscroll-contain px-4 pt-1 pb-3">
          {newButton}
          {renderList()}
        </div>
        <div className="border-border bg-surface border-t px-3 pt-2.5 pb-[calc(1.5rem+env(safe-area-inset-bottom))]">
          {replyTo !== null && (
            <CommentComposer
              key={replyTo.id}
              boardId={boardId}
              replyTo={replyTo}
              onReplyCancel={() => setReplyTo(null)}
              onPosted={handlePosted}
              isCompact
            />
          )}
          {/* 답글을 쓰는 동안 최상위 쓰기 칸은 숨기기만 한다 — 지우면 쓰던 본문이 사라진다. */}
          <div hidden={replyTo !== null}>{composer}</div>
        </div>
        {dialog}
      </>
    )
  }
  return (
    <>
      {composer}
      {newButton}
      {renderList()}
      {dialog}
    </>
  )
}
