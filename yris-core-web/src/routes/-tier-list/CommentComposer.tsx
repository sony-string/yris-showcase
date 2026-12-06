import { useState, type FormEvent } from 'react'
import { useMutation } from '@tanstack/react-query'
import { josa } from 'es-hangul'
import { Trans, useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import { TextArea } from '@astryxdesign/core/TextArea'
import { TextInput } from '@astryxdesign/core/TextInput'
import { postTierComment, type TierCommentInput } from '@/api/tier-list'
import { isApiError } from '@/lib/api-client'
import type { TierComment, TierReply } from '@/schemas/tier-list'
import {
  GUEST_NAME_MAX_LENGTH,
  isGuestPasswordLength,
  readGuestName,
  rememberGuestName,
  useIsSignedIn,
  useTierDisplayName,
} from './tier-identity'

const BODY_MAX_LENGTH = 500
function length(value: string): number {
  return [...value.trim()].length
}

function postErrorKey(error: unknown): string {
  if (isApiError(error) && error.status === 429)
    return 'tierList.comment.rateLimited'
  if (isApiError(error) && error.type === 'invalid-parent')
    return 'tierList.comment.invalidParent'
  return 'tierList.comment.postFailed'
}

interface CommentComposerProps {
  boardId: string
  /** 답글 쓰기 칸 — 그 댓글 바로 아래에 열린다. 없으면 최상위 댓글 쓰기 칸이다. */
  replyTo?: { id: number; name: string }
  onReplyCancel?: () => void
  onPosted: (comment: TierComment | TierReply) => void
  /** 휴대폰 시트의 아래 붙은 칸(시안 CommentsMobile). */
  isCompact: boolean
}

/**
 * 댓글 쓰기 — 로그인했으면 닉네임으로, 아니면 이름(저장한 비회원 이름으로 채움)·비밀번호로 남긴다. 실패하면 입력을
 * 지우지 않는다(SPEC-FDH-392-social-web §2 「쓰기」).
 */
export function CommentComposer({
  boardId,
  replyTo,
  onReplyCancel,
  onPosted,
  isCompact,
}: CommentComposerProps) {
  const { t } = useTranslation()
  const isSignedIn = useIsSignedIn()
  const { nickname, isResolved } = useTierDisplayName()
  const [guestName, setGuestName] = useState(() => readGuestName() ?? '')
  const [password, setPassword] = useState('')
  const [body, setBody] = useState('')
  const [isChecked, setIsChecked] = useState(false)
  const mutation = useMutation({
    mutationFn: (input: TierCommentInput) => postTierComment(boardId, input),
    onSuccess: (comment, input) => {
      setBody('')
      setIsChecked(false)
      if (input.guest) rememberGuestName(input.guest.name)
      onPosted(comment)
    },
  })

  const nameProblem = isSignedIn
    ? null
    : length(guestName) === 0
      ? 'tierList.comment.nameEmpty'
      : length(guestName) > GUEST_NAME_MAX_LENGTH
        ? 'tierList.comment.nameTooLong'
        : null
  const passwordProblem =
    isSignedIn || isGuestPasswordLength(password)
      ? null
      : 'tierList.comment.passwordLength'
  const bodyProblem =
    length(body) === 0
      ? 'tierList.comment.bodyEmpty'
      : length(body) > BODY_MAX_LENGTH
        ? 'tierList.comment.bodyTooLong'
        : null
  const status = (problem: string | null) =>
    isChecked && problem !== null
      ? { type: 'error' as const, message: t(problem) }
      : undefined

  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setIsChecked(true)
    if (nameProblem || passwordProblem || bodyProblem || mutation.isPending)
      return
    mutation.mutate({
      parentId: replyTo?.id ?? null,
      body: body.trim(),
      guest: isSignedIn ? undefined : { name: guestName.trim(), password },
    })
  }

  // 세션이 확정되기 전에는 비회원 칸이 잠깐 보였다가 바뀐다 — 확정될 때까지 그리지 않는다.
  if (!isResolved) return null
  const memberName = nickname ?? ''
  return (
    <form onSubmit={handleSubmit} className="flex flex-col gap-2" noValidate>
      {replyTo !== undefined && (
        <div className="bg-body flex items-center justify-between rounded-md py-1 pr-1 pl-3 text-sm">
          <span className="min-w-0 truncate">
            <Trans
              i18nKey="tierList.comment.replyingTo"
              values={{ name: replyTo.name }}
              components={{ b: <b className="font-bold" /> }}
            />
          </span>
          <Button
            size="sm"
            variant="ghost"
            label={t('common.cancel')}
            onClick={onReplyCancel}
          />
        </div>
      )}
      {!isSignedIn && (
        <div className="flex flex-wrap gap-2">
          <div className="min-w-0 flex-1 basis-32 sm:max-w-56">
            <TextInput
              label={t('tierList.comment.name')}
              value={guestName}
              onChange={(next) => setGuestName(next)}
              status={status(nameProblem)}
            />
          </div>
          <div className="min-w-0 flex-1 basis-32 sm:max-w-56">
            <TextInput
              type="password"
              label={t('tierList.comment.password')}
              value={password}
              onChange={(next) => setPassword(next)}
              status={status(passwordProblem)}
            />
          </div>
        </div>
      )}
      <div
        className={isCompact ? 'flex items-end gap-2' : 'flex flex-col gap-2'}
      >
        <div className="min-w-0 flex-1">
          <TextArea
            label={
              isSignedIn
                ? t('tierList.comment.asMember', {
                    name: memberName,
                    ro:
                      memberName === '' ? '' : josa.pick(memberName, '으로/로'),
                  })
                : t('tierList.comment.body')
            }
            rows={isCompact ? 2 : 3}
            value={body}
            onChange={(next) => setBody(next)}
            // 답글 쓰기 칸은 「답글 달기」를 누른 순간 열린다 — 바로 쓸 수 있게 초점을 옮긴다.
            hasAutoFocus={replyTo !== undefined}
            placeholder={t(
              replyTo === undefined
                ? 'tierList.comment.placeholder'
                : 'tierList.comment.replyPlaceholder',
            )}
            status={status(bodyProblem)}
          />
        </div>
        <div
          className={isCompact ? '' : 'flex items-center justify-between gap-3'}
        >
          {!isCompact && (
            <span className="text-secondary text-sm">
              {isSignedIn ? '' : t('tierList.comment.guestHint')}
            </span>
          )}
          <Button
            type="submit"
            variant="primary"
            size={isCompact ? 'lg' : 'md'}
            label={t('tierList.comment.submit')}
            isLoading={mutation.isPending}
          />
        </div>
      </div>
      {mutation.isError && (
        <p role="alert" className="text-error text-sm">
          {t(postErrorKey(mutation.error))}
        </p>
      )}
    </form>
  )
}
