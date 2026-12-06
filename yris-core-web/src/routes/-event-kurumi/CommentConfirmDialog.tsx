import { useId } from 'react'
import { useTranslation } from 'react-i18next'
import { Dialog } from '@astryxdesign/core/Dialog'
import type { EventComment } from '@/schemas/event-kurumi'
import { KurumiButton } from './KurumiButton'
import { BODY_FONT, HEAVY_FONT, KURUMI_THEME } from './kurumi-theme'
import {
  isKurumiCommentGone,
  useDeleteKurumiComment,
  useReportKurumiComment,
} from './use-kurumi-comments'
import type { NotifyKurumi } from './use-kurumi-snackbar'

export type CommentAction = 'report' | 'delete'

interface CommentConfirmDialogProps {
  action: CommentAction | null
  comment: EventComment | null
  onClose: () => void
  onNotify: NotifyKurumi
}

/**
 * 신고·삭제 확인 창(시안 A/Dialog) — 확인을 누르면 요청을 보내고, 끝나면(성공·실패 모두) 닫은 뒤 알림 막대로
 * 결과를 알린다. 신고로 가려졌거나 이미 없는 댓글은 목록을 다시 읽어 화면에서 걷는다(`use-kurumi-comments`).
 *
 * Astryx `AlertDialog`는 제목·버튼 모양이 내부에 묶여 있어, 같은 바탕인 `Dialog`(포커스 가둠·Escape·포털)에
 * `alertdialog` 역할과 이름·설명 연결을 그대로 주고 안쪽만 이 페이지 모양으로 그린다. 바깥을 눌러도 닫히지
 * 않는다(`purpose="form"`). 포털이라 페이지 변수를 물려받지 못해 테마를 직접 단다.
 */
export function CommentConfirmDialog({
  action,
  comment,
  onClose,
  onNotify,
}: CommentConfirmDialogProps) {
  const { t } = useTranslation()
  const titleId = useId()
  const descriptionId = useId()
  const report = useReportKurumiComment()
  const remove = useDeleteKurumiComment()
  const isReport = action === 'report'
  const isPending = report.isPending || remove.isPending

  function handleConfirm() {
    if (comment === null || isPending) return
    if (isReport) {
      report.mutate(comment.id, {
        onSuccess: (result) =>
          onNotify({
            text: t(
              result.hidden
                ? 'event.kurumi.comments.reportedHidden'
                : 'event.kurumi.comments.reported',
            ),
            tone: 'success',
          }),
        onError: (error) =>
          onNotify({
            text: t(
              isKurumiCommentGone(error)
                ? 'event.kurumi.comments.gone'
                : 'event.kurumi.comments.reportFailed',
            ),
          }),
        onSettled: onClose,
      })
      return
    }
    remove.mutate(comment.id, {
      onSuccess: () =>
        onNotify({ text: t('event.kurumi.comments.deleted'), tone: 'success' }),
      onError: (error) =>
        onNotify({
          text: t(
            isKurumiCommentGone(error)
              ? 'event.kurumi.comments.gone'
              : 'event.kurumi.comments.deleteFailed',
          ),
        }),
      onSettled: onClose,
    })
  }

  return (
    <Dialog
      isOpen={action !== null && comment !== null}
      onOpenChange={(isOpen) => {
        if (!isOpen && !isPending) onClose()
      }}
      purpose="form"
      role="alertdialog"
      aria-labelledby={titleId}
      aria-describedby={descriptionId}
      width={342}
      padding={0}
      style={KURUMI_THEME}
      className="rounded-[20px] border-[2.5px] border-(--ku-ink) bg-(--ku-surface) text-(--ku-ink) shadow-(--ku-shadow-6) backdrop:bg-[#2b2230]/45 backdrop:[backdrop-filter:none]"
    >
      <div className={`flex flex-col gap-4 p-6 ${BODY_FONT}`}>
        <h2
          id={titleId}
          className={`m-0 text-xl leading-[1.3] break-keep ${HEAVY_FONT}`}
        >
          {t(
            isReport
              ? 'event.kurumi.comments.reportConfirmTitle'
              : 'event.kurumi.comments.deleteConfirmTitle',
          )}
        </h2>
        <p
          id={descriptionId}
          className="m-0 text-sm leading-normal font-medium break-keep text-(--ku-ink-soft)"
        >
          {t(
            isReport
              ? 'event.kurumi.comments.reportConfirmBody'
              : 'event.kurumi.comments.deleteConfirmBody',
          )}
        </p>
        <div className="flex flex-wrap items-center justify-end gap-2">
          <KurumiButton
            label={t('event.kurumi.comments.cancel')}
            isDisabled={isPending}
            onClick={onClose}
          />
          <KurumiButton
            label={t(
              isReport
                ? 'event.kurumi.comments.reportConfirmAction'
                : 'event.kurumi.comments.deleteConfirmAction',
            )}
            variant={isReport ? 'primary' : 'danger'}
            isLoading={isPending}
            onClick={handleConfirm}
          />
        </div>
      </div>
    </Dialog>
  )
}
