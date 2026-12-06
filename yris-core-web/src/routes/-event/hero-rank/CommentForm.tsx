import { useState } from 'react'
import type { FormEvent } from 'react'
import { useTranslation } from 'react-i18next'
import type { EventCommentResult } from '@/api/event-comments'
import { useEventCommentMutations } from '@/hooks/use-event-comments'
import { isApiError } from '@/lib/api-client'
import {
  COMMENT_CONTENT_MAX_LENGTH,
  GUEST_NAME_MAX_LENGTH,
  isValidCommentContent,
  isValidGuestName,
} from '@/schemas/event-kurumi'
import { BUTTON_PRIMARY, FOCUS_RING } from './hr-theme'

interface CommentFormProps {
  isMember: boolean
  /** 회원증에 적은 이름 — 비회원 이름 칸을 처음에 이걸로 채운다(직접 고치면 그 값을 쓴다). */
  licenseName: string
  /** 내 결과 — 댓글에 함께 남는다. */
  result: EventCommentResult
  /** 결과 꼬리표에 보일 글 — 「B급 27위」. */
  resultLabel: string
}

const FIELD = `w-full rounded-xl border-[3px] border-(--hr-ink) bg-(--hr-card) px-3 py-2 text-base font-bold placeholder:text-(--hr-ink-soft)/70 ${FOCUS_RING}`

/**
 * 한마디 쓰기 — 회원은 지금 닉네임으로, 비회원은 이름(2~12자)을 적어 남긴다. 비회원 이름 칸은 회원증에 적은 이름으로
 * 미리 채워진다. 내 결과(등급)가 늘 함께 남는다. 같은 사람 30초 1개(429)는 그 안내를, 그 밖의 실패는 다시 시도
 * 안내를 띄운다.
 */
export function CommentForm({
  isMember,
  licenseName,
  result,
  resultLabel,
}: CommentFormProps) {
  const { t } = useTranslation()
  const { post } = useEventCommentMutations('hero-rank')
  const [content, setContent] = useState('')
  // 직접 고치기 전까지는 회원증 이름을 따라간다.
  const [editedName, setEditedName] = useState<string | null>(null)
  const guestName = editedName ?? licenseName
  const isNameValid = isMember || isValidGuestName(guestName)
  const isSubmittable =
    isValidCommentContent(content) && isNameValid && !post.isPending
  const isRateLimited = isApiError(post.error) && post.error.status === 429

  const handleSubmit = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    if (!isSubmittable) return
    post.mutate(
      {
        eventKey: 'hero-rank',
        content: content.trim(),
        guestName: isMember ? null : guestName.trim(),
        result,
      },
      { onSuccess: () => setContent('') },
    )
  }

  return (
    <form onSubmit={handleSubmit} className="flex flex-col gap-2.5">
      <p className="text-xs font-bold text-(--hr-ink-soft)">
        {t('event.heroRank.comments.withResult', { result: resultLabel })}
      </p>
      {!isMember && (
        <label className="flex flex-col gap-1">
          <span className="text-xs font-black">
            {t('event.heroRank.comments.nameLabel')}
          </span>
          <input
            value={guestName}
            onChange={(event) => {
              setEditedName(event.target.value)
              if (post.isError) post.reset()
            }}
            maxLength={GUEST_NAME_MAX_LENGTH}
            placeholder={t('event.heroRank.comments.namePlaceholder')}
            className={FIELD}
          />
        </label>
      )}
      <label className="flex flex-col gap-1">
        <span className="text-xs font-black">
          {t('event.heroRank.comments.contentLabel')}
        </span>
        <textarea
          value={content}
          onChange={(event) => {
            setContent(event.target.value)
            if (post.isError) post.reset()
          }}
          rows={3}
          maxLength={COMMENT_CONTENT_MAX_LENGTH}
          placeholder={t('event.heroRank.comments.contentPlaceholder')}
          className={`${FIELD} resize-none`}
        />
      </label>
      {post.isError && (
        <p role="alert" className="text-xs font-black text-(--hr-red)">
          {isRateLimited
            ? t('event.heroRank.comments.rateLimited')
            : t('event.heroRank.comments.submitFailed')}
        </p>
      )}
      <button
        type="submit"
        disabled={!isSubmittable}
        className={`${BUTTON_PRIMARY} h-12 text-base disabled:opacity-50`}
      >
        {t('event.heroRank.comments.submit')}
      </button>
    </form>
  )
}
