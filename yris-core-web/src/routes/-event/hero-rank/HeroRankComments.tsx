import { useState } from 'react'
import { useInfiniteQuery } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { eventCommentsQueryOptions } from '@/api/event-comments'
import {
  isEventCommentGone,
  useCommentAuthScope,
  useEventCommentMutations,
  useIsCommentSessionResolved,
} from '@/hooks/use-event-comments'
import { CommentForm } from './CommentForm'
import { COMMENT_RESULT_GAME, CommentItem } from './CommentItem'
import { gradeOf, rankOf, toSharedScore } from './hero-rank-data'
import { BUTTON_SECONDARY, CARD } from './hr-theme'

/** 한마디를 쓸 사람의 결과 — 시험을 끝낸 사람만 쓴다(쓴 사람 등급이 댓글에 함께 남는다). */
export interface CommentWriter {
  total: number
  /** 회원증에 적은 이름 — 비회원 이름 칸을 미리 채운다. */
  licenseName: string
}

interface HeroRankCommentsProps {
  /** 결과 화면이면 내 결과, 표지면 `null` — 표지에서는 목록만 보이고 쓰기 칸 대신 안내 한 줄이다. */
  writer: CommentWriter | null
}

/**
 * 참여자 한마디 — 표지와 결과 화면 아래 구역. 제목·쓰기 칸·최신순 목록·더 보기다. 읽기·신고는 누구나 표지에서도
 * 하고, 쓰기는 시험을 끝낸 결과 화면에서만 한다(회원·비회원 모두, 비회원은 이름을 적는다). 내 결과(등급)가 댓글에
 * 함께 남고, 목록에는 쓴 사람마다 등급 꼬리표가 붙는다.
 *
 * 스코프가 바뀌면(로그인·로그아웃) 쓰기 칸을 새로 그려 비회원 이름 칸이 들고 나게 한다.
 */
export function HeroRankComments({ writer }: HeroRankCommentsProps) {
  const { t } = useTranslation()
  const authScope = useCommentAuthScope()
  const isSessionResolved = useIsCommentSessionResolved()
  const { remove, report } = useEventCommentMutations('hero-rank')
  const [notice, setNotice] = useState<string | null>(null)
  const [now] = useState(() => Date.now())
  const query = useInfiniteQuery({
    ...eventCommentsQueryOptions('hero-rank', authScope),
    enabled: isSessionResolved,
  })
  const comments = query.data?.pages.flatMap((page) => page.items) ?? []
  const resultLabel = (total: number) => {
    const grade = gradeOf(total)
    const rank = rankOf(total)
    return grade === 'fail' || rank === null
      ? t('event.heroRank.grade.fail')
      : t('event.heroRank.grade.rank', { grade, rank })
  }

  const handleDelete = (commentId: number) =>
    remove.mutate(
      { eventKey: 'hero-rank', commentId },
      {
        onSuccess: () => setNotice(t('event.heroRank.comments.deleted')),
        onError: (error) =>
          setNotice(
            isEventCommentGone(error)
              ? t('event.heroRank.comments.gone')
              : t('event.heroRank.comments.actionFailed'),
          ),
      },
    )
  const handleReport = (commentId: number) =>
    report.mutate(
      { eventKey: 'hero-rank', commentId },
      {
        onSuccess: () => setNotice(t('event.heroRank.comments.reported')),
        onError: (error) =>
          setNotice(
            isEventCommentGone(error)
              ? t('event.heroRank.comments.gone')
              : t('event.heroRank.comments.actionFailed'),
          ),
      },
    )

  return (
    <section
      aria-labelledby="hero-rank-comments"
      className={`${CARD} flex flex-col gap-4 px-5 py-5`}
    >
      <div className="flex flex-col gap-1">
        <h2 id="hero-rank-comments" className="text-lg font-black">
          {t('event.heroRank.comments.title')}
        </h2>
        <p className="text-sm font-bold break-keep text-(--hr-ink-soft)">
          {writer === null
            ? t('event.heroRank.comments.leadIntro')
            : t('event.heroRank.comments.lead')}
        </p>
      </div>
      {writer === null ? (
        <p className="rounded-xl border-2 border-dashed border-(--hr-ink) bg-(--hr-paper) px-3 py-2 text-sm font-bold break-keep">
          {t('event.heroRank.comments.writeAfterExam')}
        </p>
      ) : (
        <CommentForm
          key={authScope}
          isMember={authScope === 'member'}
          licenseName={writer.licenseName}
          result={{
            game: COMMENT_RESULT_GAME,
            code: String(toSharedScore(writer.total)),
          }}
          resultLabel={resultLabel(writer.total)}
        />
      )}
      <p role="status" className="min-h-4 text-xs font-black text-(--hr-red)">
        {notice}
      </p>
      {query.isError ? (
        <p className="text-sm font-bold text-(--hr-ink-soft)">
          {t('event.heroRank.comments.loadFailed')}
        </p>
      ) : comments.length === 0 && !query.isPending ? (
        <p className="text-sm font-bold text-(--hr-ink-soft)">
          {t('event.heroRank.comments.empty')}
        </p>
      ) : (
        <ul className="flex flex-col">
          {comments.map((comment) => (
            <CommentItem
              key={comment.id}
              comment={comment}
              now={now}
              isBusy={remove.isPending || report.isPending}
              onDelete={() => handleDelete(comment.id)}
              onReport={() => handleReport(comment.id)}
            />
          ))}
        </ul>
      )}
      {query.hasNextPage && (
        <button
          type="button"
          onClick={() => void query.fetchNextPage()}
          disabled={query.isFetchingNextPage}
          className={`${BUTTON_SECONDARY} h-11 text-base`}
        >
          {t('event.heroRank.comments.more')}
        </button>
      )}
    </section>
  )
}
