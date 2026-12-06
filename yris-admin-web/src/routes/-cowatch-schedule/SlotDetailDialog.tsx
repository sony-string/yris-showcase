import { useId } from 'react'
import type { ReactNode } from 'react'
import { Dialog } from '@astryxdesign/core'
import { providerLabel } from '@/lib/cowatch-links'
import type { CowatchScheduleSlot } from '@/schemas/cowatch-schedule'
import { BUTTON, Pill } from '../-cowatch-titles/ui'
import {
  rangeCodeText,
  scheduledByText,
  slotTitle,
  statusPill,
} from './display'
import { SCHEDULE_MESSAGES, notDeletableNote } from './messages'
import { canDeleteSlot } from './rules'
import { kstClock, kstDay, spanText } from './time'

interface SlotDetailDialogProps {
  slot: CowatchScheduleSlot
  now: number
  onClose: () => void
  /** 「지우기」 — 부른 쪽이 창을 닫고 위험 확인 창을 띄운다. */
  onDelete: (slot: CowatchScheduleSlot) => void
}

const ROWS = SCHEDULE_MESSAGES.detailRows

/** 「지우기」 — 테두리 큰 버튼(`BUTTON.outline`)과 같은 꼴에 빨간 글·테두리. 글자색 두 클래스를 겹치지 않으려 따로 둔다. */
const DANGER_BUTTON =
  'border-red-vivid bg-surface text-red-vivid inline-flex items-center justify-center gap-1 rounded-[10px] border px-[18px] py-[10px] text-[12px] leading-none font-bold whitespace-nowrap'

/**
 * 편성 상세 창 — 블록에서 잘린 글 전부와 편성 OTT(모르는 값은 원문, SPEC-FDH-409-admin §3.11)를 보인다.
 *
 * 「지우기」는 운영 편성이고 서버가 `deletable`을 줬고 아직 방 여는 시각(`opensAt`) 전일 때만 보인다
 * (`canDeleteSlot`). 회원 편성은 보기만 하고, 운영 편성인데 지울 수 없으면 방 여는 시각을 함께 알린다.
 */
export function SlotDetailDialog({
  slot,
  now,
  onClose,
  onDelete,
}: SlotDetailDialogProps) {
  const headingId = useId()
  const title = slotTitle(slot)
  const pill = statusPill(slot.status)
  const isOperator = slot.scheduledBy === null
  const deletable = canDeleteSlot(slot, now)
  const opensAt = Date.parse(slot.opensAt)

  return (
    <Dialog
      isOpen
      width={480}
      padding={6}
      aria-labelledby={headingId}
      onOpenChange={(isOpen) => {
        if (!isOpen) onClose()
      }}
    >
      <div className="flex flex-col gap-[14px]">
        {slot.anime.coverAssetUrl !== null && (
          <img
            src={slot.anime.coverAssetUrl}
            alt=""
            className="bg-muted aspect-video w-full rounded-[10px] object-cover"
          />
        )}
        <h2 id={headingId} className="text-primary text-[16px] font-bold">
          {title}
        </h2>
        <dl className="grid grid-cols-[88px_1fr] gap-x-3 gap-y-2 text-[12px]">
          <Row label={ROWS.episodes}>{rangeCodeText(slot.episodeRange)}</Row>
          <Row label={ROWS.ott}>{providerLabel(slot.provider)}</Row>
          <Row label={ROWS.time}>
            {spanText(Date.parse(slot.startsAt), Date.parse(slot.endsAt))}
          </Row>
          <Row label={ROWS.opensAt}>
            {`${kstDay(opensAt)} ${kstClock(opensAt)}`}
          </Row>
          <Row label={ROWS.by}>{scheduledByText(slot.scheduledBy)}</Row>
          <Row label={ROWS.status}>
            <Pill tone={pill.tone}>{pill.label}</Pill>
          </Row>
          {slot.roomId !== null && <Row label={ROWS.room}>{slot.roomId}</Row>}
        </dl>
        {!deletable && (
          <p className="text-secondary/70 text-[11px]">
            {isOperator
              ? notDeletableNote(opensAt)
              : SCHEDULE_MESSAGES.memberNote}
          </p>
        )}
        <div className="flex flex-wrap items-center justify-end gap-2">
          {deletable && (
            <button
              type="button"
              className={DANGER_BUTTON}
              onClick={() => onDelete(slot)}
            >
              {SCHEDULE_MESSAGES.remove}
            </button>
          )}
          <button type="button" className={BUTTON.dark} onClick={onClose}>
            {SCHEDULE_MESSAGES.close}
          </button>
        </div>
      </div>
    </Dialog>
  )
}

function Row({ label, children }: { label: string; children: ReactNode }) {
  return (
    <>
      <dt className="text-secondary">{label}</dt>
      <dd className="text-primary min-w-0 break-all">{children}</dd>
    </>
  )
}
