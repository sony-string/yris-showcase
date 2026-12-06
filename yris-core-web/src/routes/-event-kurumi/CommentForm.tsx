import { useState, type FormEvent } from 'react'
import { useTranslation } from 'react-i18next'
import { isApiError } from '@/lib/api-client'
import {
  COMMENT_CONTENT_MAX_LENGTH,
  GUEST_NAME_MAX_LENGTH,
  GUEST_NAME_MIN_LENGTH,
  isValidCommentContent,
  isValidGuestName,
  type EventCommentResultInput,
} from '@/schemas/event-kurumi'
import { useCommentResultText } from './comment-result'
import { CommentResultTag } from './CommentResultTag'
import { KurumiButton } from './KurumiButton'
import { KurumiField } from './KurumiField'
import { BODY_FONT, CAPTION } from './kurumi-theme'
import { usePostKurumiComment } from './use-kurumi-comments'

interface CommentFormProps {
  isMember: boolean
  /** 이 화면의 내 게임 결과 — 훈수에 함께 남는다. 친구 결과 화면처럼 내 결과가 없으면 null. */
  result: EventCommentResultInput | null
}

/** 훈수 칸 높이 — 시안 TextArea 88(세 줄). */
const CONTENT_ROWS = 3

/**
 * 훈수 쓰기 — 회원은 지금 닉네임으로, 비회원은 직접 적은 이름(2~12자)으로 남는다. 앞뒤 공백을 걷은
 * 값으로 검사하고 보낸다. 같은 사람 30초 1개(429)는 그 안내를, 그 밖의 실패는 다시 시도 안내를 띄운다.
 *
 * 내 게임 결과가 있으면 늘 함께 남기고(끌 수 없다), 쓰기 칸 맨 위에 그 결과를 목록과 같은 모양으로 미리 보인다.
 */
export function CommentForm({ isMember, result }: CommentFormProps) {
  const { t } = useTranslation()
  const [content, setContent] = useState('')
  const [guestName, setGuestName] = useState('')
  const mutation = usePostKurumiComment()
  const resultText = useCommentResultText(result)
  const isGuestNameValid = isMember || isValidGuestName(guestName)
  const isSubmittable =
    isValidCommentContent(content) && isGuestNameValid && !mutation.isPending
  const isRateLimited =
    isApiError(mutation.error) && mutation.error.status === 429
  const showsGuestNameError = guestName.trim() !== '' && !isGuestNameValid

  function handleContentChange(value: string) {
    setContent(value)
    if (mutation.isError) mutation.reset()
  }

  function handleGuestNameChange(value: string) {
    setGuestName(value)
    if (mutation.isError) mutation.reset()
  }

  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!isSubmittable) return
    mutation.mutate(
      {
        content: content.trim(),
        guestName: isMember ? null : guestName.trim(),
        result,
      },
      { onSuccess: () => setContent('') },
    )
  }

  return (
    <form className="flex flex-col gap-3" onSubmit={handleSubmit}>
      {resultText !== null && (
        <div className="flex flex-col gap-1.5">
          <p className={`m-0 ${CAPTION}`}>
            {t('event.kurumi.comments.result.notice')}
          </p>
          <CommentResultTag text={resultText} />
        </div>
      )}
      {!isMember && (
        <KurumiField
          label={t('event.kurumi.comments.guestNameLabel')}
          description={t('event.kurumi.comments.guestNameHint')}
          placeholder={t('event.kurumi.comments.guestNamePlaceholder', {
            min: GUEST_NAME_MIN_LENGTH,
            max: GUEST_NAME_MAX_LENGTH,
          })}
          value={guestName}
          onChange={handleGuestNameChange}
          error={
            showsGuestNameError
              ? t('event.kurumi.comments.guestNameError', {
                  min: GUEST_NAME_MIN_LENGTH,
                  max: GUEST_NAME_MAX_LENGTH,
                })
              : undefined
          }
        />
      )}
      <KurumiField
        label={t('event.kurumi.comments.contentLabel')}
        placeholder={t('event.kurumi.comments.contentPlaceholder')}
        value={content}
        onChange={handleContentChange}
        multiline={{
          rows: CONTENT_ROWS,
          maxLength: COMMENT_CONTENT_MAX_LENGTH,
        }}
      />
      <div className="flex flex-wrap items-center justify-end gap-3">
        {mutation.isError && (
          <p
            role="alert"
            className={`m-0 mr-auto text-[13px] leading-[1.4] font-bold text-(--ku-danger) ${BODY_FONT}`}
          >
            {t(
              isRateLimited
                ? 'event.kurumi.comments.rateLimited'
                : 'event.kurumi.comments.submitFailed',
            )}
          </p>
        )}
        <KurumiButton
          type="submit"
          variant="primary"
          label={t('event.kurumi.comments.submit')}
          isDisabled={!isSubmittable}
          isLoading={mutation.isPending}
        />
      </div>
    </form>
  )
}
