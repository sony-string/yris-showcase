import { useEffect, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { Button } from '@astryxdesign/core/Button'
import { Dialog, DialogHeader } from '@astryxdesign/core/Dialog'
import { TextArea } from '@astryxdesign/core/TextArea'
import {
  DIALOG_SCROLL_BODY_CLASS,
  DIALOG_SCROLL_FRAME_CLASS,
} from '@/components/dialog-scroll-body'
import { describeBlockType } from '@/components/review/block-types'
import type {
  EntityNames,
  Fact,
  FactCorrectionRequest,
  FactSubject,
} from '@/schemas/fact-list'
import { FactItemFieldset } from './FactItemFieldset'
import { FactReplaceNotice } from './FactReplaceNotice'
import type { FactCommandFailure } from './messages'
import type { FieldRuleIndex } from './field-rows'
import { useFactEditForm } from './use-fact-edit-form'

interface FactEditDialogProps {
  subject: FactSubject
  fact: Fact
  entityNames: EntityNames
  index: FieldRuleIndex
  accountId: string | null
  isSubmitting: boolean
  /** 보낸 뒤 실패면 그 실패(창 안에 알린다), 성공이면 null. */
  onSubmit: (
    request: FactCorrectionRequest,
  ) => Promise<FactCommandFailure | null>
  onClose: () => void
}

/** 회차 사실·대상 전체 삭제가 이 사실에 대기 중인가 — 고쳐 저장하면 그 삭제가 거두어진다. */
function hasPendingRemoval(fact: Fact) {
  return fact.pendingCommands.some(
    (command) => command.action === 'remove' && command.scope !== 'item',
  )
}

/**
 * 사실 고치기 창 — 고칠 수 있는 칸 전부를 항목별로 한 창에. 바꾼 항목만 한 요청으로 보낸다.
 * 바깥 누름으로 닫히지 않고 Esc는 취소다. 닫을 때 버림 확인은 두지 않는다.
 */
export function FactEditDialog({
  subject,
  fact,
  entityNames,
  index,
  accountId,
  isSubmitting,
  onSubmit,
  onClose,
}: FactEditDialogProps) {
  const form = useFactEditForm({
    block: subject.block,
    fact,
    index,
    entityNames,
  })
  const bodyRef = useRef<HTMLDivElement>(null)
  const [attempt, setAttempt] = useState(0)
  const [failure, setFailure] = useState<string | null>(null)
  const errorCount = Object.keys(form.errors).length

  useEffect(() => {
    if (attempt === 0) return
    // 검사에 걸린 첫 칸으로 초점을 옮긴다 — 긴 폼에서 어디가 틀렸는지 찾지 않게.
    bodyRef.current
      ?.querySelector<HTMLElement>('[aria-invalid="true"]')
      ?.focus()
  }, [attempt])

  async function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const request = form.buildRequest()
    if (request === null) {
      setAttempt((previous) => previous + 1)
      return
    }
    setFailure(null)
    const result = await onSubmit(request)
    if (result) setFailure(result.message)
  }

  const root = form.items.find((item) => item.parent === null)
  const title = `사실 고치기 · ${describeBlockType(subject.block)} · ${subject.labelEn} · ${fact.episode}화`

  return (
    <Dialog
      isOpen
      width={720}
      purpose="form"
      onOpenChange={(isOpen) => {
        if (!isOpen) onClose()
      }}
    >
      <DialogHeader title={title} />
      <form
        onSubmit={(event) => {
          void handleSubmit(event)
        }}
        className={DIALOG_SCROLL_FRAME_CLASS}
      >
        <div ref={bodyRef} className={DIALOG_SCROLL_BODY_CLASS}>
          {hasPendingRemoval(fact) && (
            <p className="bg-brand-coral-tint text-brand-coral rounded-[8px] px-3 py-2 text-[12.5px] font-bold">
              이 사실에 삭제가 대기 중입니다 — 고쳐 저장하면 삭제가 거두어집니다
            </p>
          )}
          {errorCount > 0 && (
            <p role="alert" className="text-error text-[12.5px] font-bold">
              확인할 칸이 {errorCount}곳 있습니다
            </p>
          )}
          {failure && (
            <p role="alert" className="text-error text-[12.5px] font-bold">
              {failure}
            </p>
          )}
          {root && (
            <FactItemFieldset
              item={root}
              form={form}
              fact={fact}
              entityNames={entityNames}
              accountId={accountId}
            />
          )}
          <TextArea
            label="사유 (선택)"
            value={form.reason}
            rows={2}
            status={
              form.reasonError
                ? { type: 'error', message: form.reasonError }
                : undefined
            }
            onChange={form.changeReason}
          />
        </div>
        <div className="flex flex-wrap items-center justify-end gap-3">
          <FactReplaceNotice commands={form.replaced} accountId={accountId} />
          {form.dirty.length === 0 && (
            <span className="text-secondary text-[12.5px]">
              바뀐 값이 없습니다
            </span>
          )}
          <Button variant="secondary" label="닫기" onClick={onClose} />
          <Button
            type="submit"
            variant="primary"
            label={`저장 (항목 ${form.dirty.length}개)`}
            isDisabled={form.dirty.length === 0}
            isLoading={isSubmitting}
          />
        </div>
      </form>
    </Dialog>
  )
}
