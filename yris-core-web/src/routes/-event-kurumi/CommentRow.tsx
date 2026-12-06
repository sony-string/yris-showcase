import { useTranslation } from 'react-i18next'
import { formatLastTurnTime } from '@/components/chat/chat-time'
import { useLanguage } from '@/hooks/use-language'
import type { EventComment } from '@/schemas/event-kurumi'
import { useCommentResultText } from './comment-result'
import { CommentResultTag } from './CommentResultTag'
import { KurumiButton } from './KurumiButton'
import { BODY_FONT } from './kurumi-theme'

interface CommentRowProps {
  comment: EventComment
  /** 상대 시각의 기준 — 목록을 받은 시각이다(렌더 중에 시계를 읽지 않는다). */
  now: number
  onReport: () => void
  onDelete: () => void
}

/** 댓글 쓴 사람의 표시 이름 — 회원은 `닉네임#코드`, 비회원은 이름만. 버튼의 접근 가능 이름에 쓴다. */
export function commentAuthorLabel(comment: EventComment): string {
  return comment.authorType === 'MEMBER' && comment.authorCode !== null
    ? `${comment.authorName}#${comment.authorCode}`
    : comment.authorName
}

/**
 * 행 사이 점선 — 위쪽에만 2px 굵기 [2,4] 점선(먹 옅은 색). 첫 행에는 없다. CSS 점선 테두리는 점 간격을 정할 수
 * 없어 배경 그림으로 그린다.
 */
const DOTTED_TOP =
  'not-first:bg-[linear-gradient(to_right,var(--ku-ink-soft)_2px,transparent_2px)] not-first:bg-size-[6px_2px] not-first:bg-top not-first:bg-repeat-x'

/**
 * 댓글 한 줄(시안 A/CommentRow) — 쓴 사람(회원 `닉네임 #코드` · 비회원 `이름 · 비회원`)과 시각, 쓴 사람의 게임
 * 결과(있을 때만), 본문, 신고·삭제.
 *
 * 본문은 글자 그대로다 — React가 이스케이프하므로 HTML처럼 생긴 글도 태그가 아니라 글자로 보인다.
 * 줄바꿈은 `whitespace-pre-wrap`으로 살린다. 삭제는 회원 본인 댓글(`mine`)에만 있다.
 */
export function CommentRow({
  comment,
  now,
  onReport,
  onDelete,
}: CommentRowProps) {
  const { t } = useTranslation()
  const language = useLanguage()
  const author = commentAuthorLabel(comment)
  const resultText = useCommentResultText(comment.result)
  const relativeTime = formatLastTurnTime(comment.createdAt, now, language)
  const createdAt = Date.parse(comment.createdAt)
  const absoluteTime = Number.isNaN(createdAt)
    ? undefined
    : new Intl.DateTimeFormat(language, {
        dateStyle: 'medium',
        timeStyle: 'short',
      }).format(createdAt)

  return (
    <li
      className={`flex flex-col gap-1.5 py-3.5 text-(--ku-ink) ${BODY_FONT} ${DOTTED_TOP}`}
    >
      <div className="flex items-baseline justify-between gap-3">
        <p
          data-clarity-mask="true"
          className="m-0 flex min-w-0 items-baseline gap-1.5"
        >
          <span className="truncate text-sm font-extrabold">
            {comment.authorName}
          </span>
          {comment.authorType === 'MEMBER' && comment.authorCode !== null && (
            <span className="text-xs font-bold text-(--ku-ink-soft) tabular-nums">
              #{comment.authorCode}
            </span>
          )}
          {comment.authorType === 'GUEST' && (
            <span className="shrink-0 text-xs font-bold text-(--ku-success)">
              · {t('event.kurumi.comments.guest')}
            </span>
          )}
        </p>
        <time
          dateTime={comment.createdAt}
          title={absoluteTime}
          className="shrink-0 text-xs font-medium text-(--ku-ink-soft)"
        >
          {relativeTime ?? t('event.kurumi.comments.justNow')}
        </time>
      </div>
      {resultText !== null && <CommentResultTag text={resultText} />}
      <p
        data-clarity-mask="true"
        className="m-0 text-sm leading-normal font-medium wrap-anywhere whitespace-pre-wrap"
      >
        {comment.content}
      </p>
      <div className="-ml-2.5 flex gap-1">
        <KurumiButton
          variant="ghost"
          label={t('event.kurumi.comments.reportFor', { author })}
          onClick={onReport}
        >
          {t('event.kurumi.comments.report')}
        </KurumiButton>
        {comment.mine && (
          <KurumiButton
            variant="ghost"
            label={t('event.kurumi.comments.deleteFor', { author })}
            onClick={onDelete}
          >
            {t('event.kurumi.comments.delete')}
          </KurumiButton>
        )}
      </div>
    </li>
  )
}
