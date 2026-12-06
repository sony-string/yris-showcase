import { useState } from 'react'
import { Badge, Button } from '@astryxdesign/core'
import { formatTimestamp } from '@/lib/format-timestamp'
import { INQUIRY_STATUS_LABELS, isClosingStatus } from '@/schemas/inquiries'
import type { InquiryDetail, InquiryStatus } from '@/schemas/inquiries'
import {
  INQUIRY_MESSAGES,
  assigneeNotice,
  assigneeOnlyNotice,
} from './messages'
import { INQUIRY_STATUS_BADGES } from './status-badge'

/**
 * 처리 패널 — 지금 무엇을 할 수 있는가.
 *
 * **전이표를 화면에 복제하지 않는다.** 무엇이 허용되는지는 서버가 잠근 행 위에서 판정하고, 화면은
 * 응답의 상태·담당자로 조작만 고른다. 두 벌이 되면 어긋난 쪽이 「눌리는데 409가 나는 버튼」을
 * 만든다.
 *
 * 종결을 담당자 본인으로 좁히는 것도 서버 규칙이다. 화면이 비활성으로 보여 주는 것은 금지의
 * 사본이 아니라 **왜 못 하는지에 대한 안내**다 — 누르고 나서 409를 보는 것보다 낫다.
 */

/** 종결 메모 상한 — 저장 열 길이와 같다. 넘치면 서버가 거절하므로 보내기 전에 막는다. */
const MAX_NOTE_LENGTH = 500

interface StatusPanelProps {
  detail: InquiryDetail
  /** 지금 이 화면을 보는 어드민. 담당자 비교의 기준이다. */
  accountId: string
  isPending: boolean
  /** 진행 표시를 누른 버튼에만 주려고 어느 전환이 도는 중인지 받는다. */
  pendingStatus: InquiryStatus | null
  onTransition: (status: InquiryStatus, note: string | null) => void
}

export function StatusPanel({
  detail,
  accountId,
  isPending,
  pendingStatus,
  onTransition,
}: StatusPanelProps) {
  const [note, setNote] = useState('')
  const status = INQUIRY_STATUS_BADGES[detail.status]
  const isMine = detail.assigneeAdminId === accountId
  const isTooLong = note.length > MAX_NOTE_LENGTH

  function handleClose(next: InquiryStatus) {
    const trimmed = note.trim()
    // 빈 메모는 「메모 없음」이지 빈 문자열이 아니다 — 서버에 그 구분을 그대로 넘긴다.
    onTransition(next, trimmed === '' ? null : trimmed)
  }

  return (
    <section
      aria-label="처리"
      className="border-border bg-surface flex flex-col gap-4 rounded-2xl border p-5"
    >
      <div className="flex items-center gap-2">
        <h2 className="text-primary text-[15px] font-bold">처리</h2>
        <Badge variant={status.variant} label={status.label} />
        <span className="text-secondary text-[11px]">{detail.status}</span>
      </div>

      <div className="flex flex-col gap-1.5">
        <Stamp label="접수" at={detail.createdAt} />
        <Stamp
          label="담당자"
          text={
            detail.assigneeAdminId === null
              ? '없음'
              : isMine
                ? `${detail.assigneeAdminId} (나)`
                : detail.assigneeAdminId
          }
        />
        <Stamp label="처리중 전환" at={detail.inProgressAt} />
        <Stamp
          label="종결"
          at={detail.closedAt}
          suffix={
            isClosingStatus(detail.status)
              ? ` · ${INQUIRY_STATUS_LABELS[detail.status]}`
              : undefined
          }
        />
      </div>

      {detail.status === 'received' && (
        <div className="flex flex-col gap-2">
          <Button
            variant="primary"
            size="sm"
            label="처리중으로 전환"
            isLoading={pendingStatus === 'in-progress'}
            isDisabled={isPending}
            onClick={() => onTransition('in-progress', null)}
          />
          <p className="text-secondary text-[12px]">
            {assigneeNotice(accountId)}
          </p>
        </div>
      )}

      {detail.status === 'in-progress' && (
        <div className="flex flex-col gap-2">
          <label
            htmlFor="closing-note"
            className="text-secondary text-[11px] font-medium"
          >
            종결 메모 (선택)
          </label>
          <textarea
            id="closing-note"
            rows={3}
            value={note}
            placeholder={INQUIRY_MESSAGES.notePlaceholder}
            disabled={!isMine || isPending}
            onChange={(event) => setNote(event.target.value)}
            className="border-border bg-body text-primary placeholder:text-secondary rounded-md border px-3 py-2 text-[13px] disabled:opacity-60"
          />
          <p
            className={`self-end text-[11px] ${isTooLong ? 'text-error' : 'text-secondary'}`}
          >
            {`${note.length} / ${MAX_NOTE_LENGTH}`}
          </p>
          <div className="flex gap-2">
            <Button
              variant="primary"
              size="sm"
              label="완료로 종결"
              isLoading={pendingStatus === 'completed'}
              isDisabled={!isMine || isPending || isTooLong}
              onClick={() => handleClose('completed')}
            />
            <Button
              variant="secondary"
              size="sm"
              label="답변 불필요"
              isLoading={pendingStatus === 'no-reply-needed'}
              isDisabled={!isMine || isPending || isTooLong}
              onClick={() => handleClose('no-reply-needed')}
            />
          </div>
          <p className="text-secondary text-[12px]">
            {isMine
              ? INQUIRY_MESSAGES.closingHint
              : assigneeOnlyNotice(detail.assigneeAdminId)}
          </p>
        </div>
      )}

      {isClosingStatus(detail.status) && (
        <div className="flex flex-col gap-2">
          {detail.closingNote !== null && (
            <p className="bg-body text-primary rounded-md p-3 text-[13px] whitespace-pre-wrap">
              {detail.closingNote}
            </p>
          )}
          <p className="text-secondary text-[12px]">
            {INQUIRY_MESSAGES.closedNotice}
          </p>
        </div>
      )}
    </section>
  )
}

function Stamp({
  label,
  at,
  text,
  suffix,
}: {
  label: string
  at?: string | null
  text?: string
  suffix?: string
}) {
  const value =
    text ?? (at == null ? '—' : `${formatTimestamp(at)}${suffix ?? ''}`)
  return (
    <div className="flex gap-3 text-[13px]">
      <span className="text-secondary w-[92px] shrink-0">{label}</span>
      <span className="text-primary">{value}</span>
    </div>
  )
}
