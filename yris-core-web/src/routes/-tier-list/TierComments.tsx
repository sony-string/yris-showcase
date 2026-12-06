import { useId, useRef } from 'react'
import { useQueryClient } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { Dialog } from '@astryxdesign/core/Dialog'
import { Icon } from '@astryxdesign/core/Icon'
import { IconButton } from '@astryxdesign/core/IconButton'
import { tierCommentsKey } from '@/api/tier-list'
import { countUnseen, type TierCommentsData } from './tier-comments'
import { useIsSignedIn } from './tier-identity'
import { TierCommentList } from './TierCommentList'
import { CommentIcon } from './TierListIcons'
import { useSwipeDownToClose } from './use-swipe-down-to-close'
import type { TierCommentFeed } from './use-tier-comment-feed'

interface TierCommentsProps {
  boardId: string
  commentCount: number
  feed: TierCommentFeed
}

function CommentsHeading({
  id,
  count,
  isPhone,
}: {
  id: string
  count: number
  isPhone: boolean
}) {
  const { t } = useTranslation()
  return (
    <h2
      id={id}
      className={`text-primary font-bold ${isPhone ? 'text-lg' : 'text-xl'}`}
    >
      {t('tierList.comment.heading')}{' '}
      <span className="text-secondary font-medium">{count}</span>
    </h2>
  )
}

/** PC 댓글 영역 — 미선정 칸 아래(시안 Main). */
export function TierCommentsSection({
  boardId,
  commentCount,
  feed,
}: TierCommentsProps) {
  const headingId = useId()
  return (
    <section
      aria-labelledby={headingId}
      className="bg-surface flex flex-col gap-4 rounded-lg px-6 py-5"
    >
      <CommentsHeading id={headingId} count={commentCount} isPhone={false} />
      <TierCommentList boardId={boardId} feed={feed} isPhone={false} />
    </section>
  )
}

interface TierCommentsButtonProps {
  boardId: string
  commentCount: number
  feed: TierCommentFeed
  onOpen: () => void
}

/** 휴대폰 「댓글 N」 버튼 — 목록에 없는 새 최상위 댓글이 오면 점을 단다(시안 BoardMobile). */
export function TierCommentsButton({
  boardId,
  commentCount,
  feed,
  onOpen,
}: TierCommentsButtonProps) {
  const { t } = useTranslation()
  const queryClient = useQueryClient()
  const authScope = useIsSignedIn() ? 'member' : 'anon'
  const data = queryClient.getQueryData<TierCommentsData>(
    tierCommentsKey(boardId, authScope),
  )
  const hasNew = countUnseen(feed.unseen, data) > 0

  return (
    <button
      type="button"
      onClick={onOpen}
      className="border-border-strong bg-surface text-primary flex h-9 items-center gap-1.5 rounded-full border px-3 text-sm font-medium"
    >
      <CommentIcon className="size-4" />
      {t('tierList.comment.button', { count: commentCount })}
      {hasNew && (
        <>
          <span aria-hidden className="bg-brand-coral size-1.5 rounded-full" />
          <span className="sr-only">{t('tierList.comment.hasNew')}</span>
        </>
      )}
    </button>
  )
}

interface TierCommentsSheetProps extends TierCommentsProps {
  onClose: () => void
}

/** 휴대폰 댓글 시트 — 화면 전체를 덮고, 윗단(손잡이·제목 줄)을 아래로 끌어 닫는다. */
export function TierCommentsSheet({
  boardId,
  commentCount,
  feed,
  onClose,
}: TierCommentsSheetProps) {
  const { t } = useTranslation()
  const headingId = useId()
  const sheetRef = useRef<HTMLDialogElement>(null)
  const swipeHandlers = useSwipeDownToClose(sheetRef, onClose)
  return (
    <Dialog
      ref={sheetRef}
      isOpen
      variant="fullscreen"
      aria-labelledby={headingId}
      className="overscroll-none"
      onOpenChange={(isOpen) => {
        if (!isOpen) onClose()
      }}
    >
      {/* -m-4는 Astryx Dialog 안쪽 기본 여백(16px) 상쇄 — 쓰기 칸 테두리가 시트 끝까지 닿는다. */}
      <div className="-m-4 flex h-dvh flex-col">
        <div
          {...swipeHandlers}
          className="flex touch-none flex-col gap-1 pt-2 pr-2 pl-4 select-none"
        >
          <span
            aria-hidden
            className="bg-border-strong h-1 w-10 self-center rounded-full"
          />
          <div className="flex items-center justify-between">
            <CommentsHeading id={headingId} count={commentCount} isPhone />
            <IconButton
              label={t('tierList.comment.close')}
              variant="ghost"
              icon={<Icon icon="close" />}
              onClick={onClose}
            />
          </div>
        </div>
        <TierCommentList boardId={boardId} feed={feed} isPhone />
      </div>
    </Dialog>
  )
}
