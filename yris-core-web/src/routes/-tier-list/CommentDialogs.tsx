import { useId, useState, type FormEvent, type ReactNode } from 'react'
import { useMutation } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import { Dialog } from '@astryxdesign/core/Dialog'
import { RadioList, RadioListItem } from '@astryxdesign/core/RadioList'
import { TextArea } from '@astryxdesign/core/TextArea'
import { TextInput } from '@astryxdesign/core/TextInput'
import {
  deleteTierComment,
  reportTierChat,
  reportTierComment,
} from '@/api/tier-list'
import { isApiError } from '@/lib/api-client'
import {
  TIER_REPORT_REASONS,
  type TierReply,
  type TierReportReason,
} from '@/schemas/tier-list'
import { isGuestPasswordLength } from './tier-identity'
import type { TierChatMessage } from './use-tier-chat'

const REPORT_TEXT_MAX_LENGTH = 200

const REASON_KEYS: Record<TierReportReason, string> = {
  ABUSE: 'tierList.report.abuse',
  SPOILER: 'tierList.report.spoiler',
  ADVERTISING: 'tierList.report.advertising',
  FLOOD: 'tierList.report.flood',
  OTHER: 'tierList.report.other',
}

interface TierDialogFrameProps {
  /** 아래에서 올라오는 시트(시안 ReportCommentMobile) — 아니면 가운데 창(DeleteCommentMobile). */
  isSheet: boolean
  titleId: string
  onClose: () => void
  children: ReactNode
}

export function TierDialogFrame({
  isSheet,
  titleId,
  onClose,
  children,
}: TierDialogFrameProps) {
  return (
    <Dialog
      isOpen
      purpose="form"
      aria-labelledby={titleId}
      width={isSheet ? '100%' : 'min(400px, calc(100vw - 3rem))'}
      maxHeight="calc(100dvh - 3rem)"
      position={isSheet ? { bottom: 0, left: 0, right: 0 } : undefined}
      // Astryx 창은 최대 폭이 90vw다 — 시트는 화면 끝까지 닿는다.
      className={`overscroll-none ${isSheet ? 'max-w-none rounded-b-none' : ''}`}
      onOpenChange={(isOpen) => {
        if (!isOpen) onClose()
      }}
    >
      {/* -m-4는 Astryx Dialog 안쪽 기본 여백(16px) 상쇄 — 여백은 시안 값으로 여기서 준다. */}
      <div
        className={`-m-4 flex flex-col gap-3.5 px-5 pt-5.5 ${isSheet ? 'pb-[calc(1.5rem+env(safe-area-inset-bottom))]' : 'pb-5'}`}
      >
        {children}
      </div>
    </Dialog>
  )
}

/** 지우거나 신고할 댓글 인용 — 「이름 · 본문」. */
function CommentQuote({ comment }: { comment: TierReply }) {
  const { t } = useTranslation()
  return (
    <p
      data-clarity-mask="true"
      className="bg-body text-primary rounded-md px-3 py-2.5 text-base leading-relaxed wrap-anywhere"
    >
      <b className="font-bold">
        {comment.author?.name ?? t('tierList.comment.unknownName')}
      </b>
      {' · '}
      {comment.body}
    </p>
  )
}

interface DeleteCommentDialogProps {
  comment: TierReply
  onClose: () => void
  onDeleted: (comment: TierReply) => void
}

/** 댓글 삭제 — 비회원 댓글은 비밀번호를 받고, 회원 댓글(내 것)은 확인만 한다. 이미 지워졌으면 지운 것으로 본다. */
export function DeleteCommentDialog({
  comment,
  onClose,
  onDeleted,
}: DeleteCommentDialogProps) {
  const { t } = useTranslation()
  const titleId = useId()
  const needsPassword = comment.author?.member !== true
  const [password, setPassword] = useState('')
  const [isOutOfRange, setIsOutOfRange] = useState(false)
  const mutation = useMutation({
    mutationFn: () =>
      deleteTierComment(comment.id, needsPassword ? password : undefined),
    onSuccess: () => onDeleted(comment),
    onError: (error) => {
      if (isApiError(error) && error.status === 404) onDeleted(comment)
    },
  })
  const isWrongPassword =
    isOutOfRange ||
    (isApiError(mutation.error) && mutation.error.type === 'wrong-password')

  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (mutation.isPending) return
    // 서버는 길이부터 본다(4~32자가 아니면 400) — 그런 비밀번호는 맞을 수 없으니 보내지 않고 틀렸다고 알린다.
    const isInRange = !needsPassword || isGuestPasswordLength(password)
    setIsOutOfRange(!isInRange)
    if (!isInRange) {
      mutation.reset()
      return
    }
    mutation.mutate()
  }

  return (
    <TierDialogFrame isSheet={false} titleId={titleId} onClose={onClose}>
      <form onSubmit={handleSubmit} className="flex flex-col gap-3.5">
        <h2 id={titleId} className="text-primary text-lg font-bold">
          {t('tierList.delete.title')}
        </h2>
        <CommentQuote comment={comment} />
        {needsPassword && (
          <TextInput
            type="password"
            label={t('tierList.comment.password')}
            value={password}
            onChange={(next) => setPassword(next)}
            hasAutoFocus
            status={isWrongPassword ? { type: 'error' } : undefined}
          />
        )}
        {(isOutOfRange || mutation.isError) && (
          <p role="alert" className="text-error text-sm">
            {t(
              isWrongPassword
                ? 'tierList.delete.wrongPassword'
                : 'tierList.delete.failed',
            )}
          </p>
        )}
        <div className="flex gap-2">
          <Button width="100%" label={t('common.cancel')} onClick={onClose} />
          <Button
            type="submit"
            width="100%"
            variant="destructive"
            label={t('tierList.delete.confirm')}
            isLoading={mutation.isPending}
          />
        </div>
      </form>
    </TierDialogFrame>
  )
}

interface ReportDialogProps {
  title: string
  quote: ReactNode
  report: (reason: TierReportReason, text: string | null) => Promise<void>
  isSheet: boolean
  onClose: () => void
}

/** 신고 — 사유 다섯과 직접 입력. 결과와 관계없이 같은 확인 문구다(ARCH §5 「신고」). */
function ReportDialog({
  title,
  quote,
  report,
  isSheet,
  onClose,
}: ReportDialogProps) {
  const { t } = useTranslation()
  const titleId = useId()
  const [reason, setReason] = useState<TierReportReason>('ABUSE')
  const [text, setText] = useState('')
  const [isChecked, setIsChecked] = useState(false)
  const trimmed = text.trim()
  const mutation = useMutation({
    mutationFn: () => report(reason, trimmed === '' ? null : trimmed),
  })
  const isMissingText = reason === 'OTHER' && trimmed === ''

  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setIsChecked(true)
    if (
      isMissingText ||
      [...trimmed].length > REPORT_TEXT_MAX_LENGTH ||
      mutation.isPending
    )
      return
    mutation.mutate()
  }

  if (mutation.isSuccess) {
    return (
      <TierDialogFrame isSheet={isSheet} titleId={titleId} onClose={onClose}>
        <h2 id={titleId} className="text-primary text-lg font-bold">
          {title}
        </h2>
        <p role="status" className="text-primary text-base">
          {t('tierList.report.done')}
        </p>
        <Button
          variant="primary"
          label={t('tierList.report.close')}
          onClick={onClose}
        />
      </TierDialogFrame>
    )
  }
  return (
    <TierDialogFrame isSheet={isSheet} titleId={titleId} onClose={onClose}>
      <form
        onSubmit={handleSubmit}
        className="flex flex-col gap-3.5"
        noValidate
      >
        <h2 id={titleId} className="text-primary text-lg font-bold">
          {title}
        </h2>
        {quote}
        <RadioList
          label={t('tierList.report.reason')}
          value={reason}
          onChange={(next) =>
            setReason(
              TIER_REPORT_REASONS.find((candidate) => candidate === next) ??
                'ABUSE',
            )
          }
        >
          {TIER_REPORT_REASONS.map((value) => (
            <RadioListItem
              key={value}
              value={value}
              label={t(REASON_KEYS[value])}
            />
          ))}
        </RadioList>
        <TextArea
          label={t('tierList.report.text')}
          rows={2}
          maxLength={REPORT_TEXT_MAX_LENGTH}
          value={text}
          onChange={(next) => setText(next)}
          status={
            isChecked && isMissingText
              ? { type: 'error', message: t('tierList.report.textRequired') }
              : undefined
          }
        />
        {mutation.isError && (
          <p role="alert" className="text-error text-sm">
            {t('tierList.report.failed')}
          </p>
        )}
        <div className="flex gap-2">
          <Button
            width="100%"
            size="lg"
            label={t('common.cancel')}
            onClick={onClose}
          />
          <Button
            type="submit"
            width="100%"
            size="lg"
            variant="primary"
            label={t('tierList.report.submit')}
            isLoading={mutation.isPending}
          />
        </div>
      </form>
    </TierDialogFrame>
  )
}

interface ReportCommentDialogProps {
  comment: TierReply
  isSheet: boolean
  onClose: () => void
}

export function ReportCommentDialog({
  comment,
  isSheet,
  onClose,
}: ReportCommentDialogProps) {
  const { t } = useTranslation()
  return (
    <ReportDialog
      title={t('tierList.report.title')}
      quote={<CommentQuote comment={comment} />}
      report={(reason, text) => reportTierComment(comment.id, reason, text)}
      isSheet={isSheet}
      onClose={onClose}
    />
  )
}

interface ReportChatDialogProps {
  boardId: string
  message: TierChatMessage
  isSheet: boolean
  onClose: () => void
}

export function ReportChatDialog({
  boardId,
  message,
  isSheet,
  onClose,
}: ReportChatDialogProps) {
  const { t } = useTranslation()
  return (
    <ReportDialog
      title={t('tierList.chat.reportTitle')}
      quote={
        <p
          data-clarity-mask="true"
          className="bg-muted text-primary rounded-md px-3 py-2 text-base wrap-anywhere"
        >
          <b className="mr-1.5 font-bold">
            {message.by ?? t('tierList.board.someone')}
          </b>
          {message.text}
        </p>
      }
      report={(reason, text) =>
        reportTierChat(boardId, message.id, reason, text)
      }
      isSheet={isSheet}
      onClose={onClose}
    />
  )
}
