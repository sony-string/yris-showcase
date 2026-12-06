import { useState } from 'react'
import { useInfiniteQuery } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { Spinner } from '@astryxdesign/core/Spinner'
import { eventKurumiCommentsQueryOptions } from '@/api/event-kurumi'
import type { EventComment } from '@/schemas/event-kurumi'
import type { AuthScope } from '@/api/anime'
import {
  CommentConfirmDialog,
  type CommentAction,
} from './CommentConfirmDialog'
import { CommentRow } from './CommentRow'
import { KurumiButton } from './KurumiButton'
import { BODY_FONT, HEAVY_FONT } from './kurumi-theme'
import { useIsKurumiSessionResolved } from './use-kurumi-comments'
import type { NotifyKurumi } from './use-kurumi-snackbar'

interface CommentListProps {
  authScope: AuthScope
  onNotify: NotifyKurumi
}

/**
 * 훈수 목록 — 최신순 20개씩, 다음 쪽이 있으면 「더 보기」. 신고·삭제는 확인 창을 거친다. 부팅 세션이 확정될
 * 때까지는 부르지 않고 도는 표시만 보인다(`useIsKurumiSessionResolved`).
 */
export function CommentList({ authScope, onNotify }: CommentListProps) {
  const { t } = useTranslation()
  const isSessionResolved = useIsKurumiSessionResolved()
  const query = useInfiniteQuery({
    ...eventKurumiCommentsQueryOptions(authScope),
    enabled: isSessionResolved,
  })
  const [pending, setPending] = useState<{
    action: CommentAction
    comment: EventComment
  } | null>(null)

  if (query.isPending) {
    return (
      <div className="flex justify-center py-8">
        <Spinner aria-label={t('common.loading')} />
      </div>
    )
  }
  if (query.isError) {
    // 시안 A/InlineFailure — 위험색 테두리 상자에 문구와 「다시 시도」. 실패가 그려지는 순간 읽힌다.
    return (
      <div
        role="alert"
        className={`flex flex-col items-start gap-3.5 rounded-2xl border-2 border-(--ku-danger) bg-(--ku-surface) p-4 ${BODY_FONT}`}
      >
        <p className="m-0 text-[15px] leading-[1.4] font-bold text-(--ku-ink)">
          {t('event.kurumi.comments.loadFailed')}
        </p>
        <KurumiButton
          label={t('event.kurumi.comments.retry')}
          onClick={() => void query.refetch()}
        />
      </div>
    )
  }

  const comments = query.data.pages.flatMap((page) => page.items)
  if (comments.length === 0) {
    // 시안 A/EmptyState — 점선 상자.
    return (
      <div className="flex flex-col items-center gap-1 rounded-[20px] border-2 border-dashed border-(--ku-ink-soft) px-4 py-8 text-center">
        <p className={`m-0 text-base text-(--ku-ink) ${HEAVY_FONT}`}>
          {t('event.kurumi.comments.emptyTitle')}
        </p>
        <p
          className={`m-0 text-[13px] font-medium text-(--ku-ink-soft) ${BODY_FONT}`}
        >
          {t('event.kurumi.comments.emptyDescription')}
        </p>
      </div>
    )
  }

  return (
    <div className="flex flex-col gap-3">
      <ul
        aria-label={t('event.kurumi.comments.listLabel')}
        className="m-0 flex list-none flex-col p-0"
      >
        {comments.map((comment) => (
          <CommentRow
            key={comment.id}
            comment={comment}
            now={query.dataUpdatedAt}
            onReport={() => setPending({ action: 'report', comment })}
            onDelete={() => setPending({ action: 'delete', comment })}
          />
        ))}
      </ul>
      {query.hasNextPage && (
        <KurumiButton
          label={t('event.kurumi.comments.more')}
          isLoading={query.isFetchingNextPage}
          onClick={() => void query.fetchNextPage()}
          className="w-full"
        />
      )}
      <CommentConfirmDialog
        action={pending?.action ?? null}
        comment={pending?.comment ?? null}
        onClose={() => setPending(null)}
        onNotify={onNotify}
      />
    </div>
  )
}
