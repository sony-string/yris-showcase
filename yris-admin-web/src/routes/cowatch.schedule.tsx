import { useState } from 'react'
import { createFileRoute } from '@tanstack/react-router'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import {
  COWATCH_SCHEDULE_KEY,
  cowatchScheduleQueryOptions,
  deleteOperatorSlot,
} from '@/api/cowatch-schedule'
import { AreaError } from '@/components/AreaError'
import { useConfirm } from '@/components/confirm/use-confirm'
import type { CowatchScheduleSlot } from '@/schemas/cowatch-schedule'
import { CreateSlotDialog } from './-cowatch-schedule/CreateSlotDialog'
import { SlotDetailDialog } from './-cowatch-schedule/SlotDetailDialog'
import { WeekGrid } from './-cowatch-schedule/WeekGrid'
import { SLOT_TONE, slotTitle } from './-cowatch-schedule/display'
import {
  DELETE_CONFIRM_TITLE,
  SCHEDULE_MESSAGES,
  deleteConfirmBody,
  deleteFailureText,
} from './-cowatch-schedule/messages'
import { spanText, weekRangeText } from './-cowatch-schedule/time'
import { useScheduleNow } from './-cowatch-schedule/use-schedule-now'
import { BUTTON, Banner, CountChip, PageHeading } from './-cowatch-titles/ui'
import type { BannerTone } from './-cowatch-titles/ui'

/**
 * 편성표 — 이번 주(월 00:00 ~ 다음 월 00:00 KST) 같이보기 시간표를 보고, 운영 편성(`scheduledBy` null)을
 * 넣고 지운다.
 *
 * - 상태가 시각에 따라 바뀌어 대시보드 주기로 다시 받는다. 받은 순서·상태를 그대로 그린다.
 * - 빈 칸을 누르면 넣기 창, 블록을 누르면 상세 창이다. 회원 편성은 보기만 한다.
 * - 지우기는 늘 위험 확인 창 → DELETE다. 넣기·지우기가 끝나면 결과와 관계없이 편성표를 무효로 한다.
 *   낙관적 갱신은 없다.
 */
export const Route = createFileRoute('/cowatch/schedule')({
  component: SchedulePage,
})

interface Notice {
  tone: BannerTone
  text: string
}

function SchedulePage() {
  const schedule = useQuery(cowatchScheduleQueryOptions())
  const queryClient = useQueryClient()
  const confirm = useConfirm()
  const now = useScheduleNow()
  const [selectedId, setSelectedId] = useState<string | null>(null)
  const [createStart, setCreateStart] = useState<number | null>(null)
  const [notice, setNotice] = useState<Notice | null>(null)

  const week = schedule.data
  // 상세 창은 번호만 들고 다시 받은 편성표에서 찾는다 — 상태가 바뀌면 창도 따라가고, 사라지면 닫힌다.
  const selected =
    week?.slots.find((slot) => slot.slotId === selectedId) ?? null

  function invalidate() {
    void queryClient.invalidateQueries({ queryKey: COWATCH_SCHEDULE_KEY })
  }

  function refresh() {
    setNotice(null)
    void schedule.refetch()
  }

  async function remove(slot: CowatchScheduleSlot) {
    setSelectedId(null)
    setNotice(null)
    const confirmed = await confirm({
      title: DELETE_CONFIRM_TITLE,
      description: deleteConfirmBody(
        slotTitle(slot),
        spanText(Date.parse(slot.startsAt), Date.parse(slot.endsAt)),
      ),
      cancelLabel: SCHEDULE_MESSAGES.cancel,
      confirmLabel: SCHEDULE_MESSAGES.remove,
      destructive: true,
    })
    if (!confirmed) return
    try {
      await deleteOperatorSlot(slot.slotId)
      setNotice({ tone: 'ok', text: SCHEDULE_MESSAGES.removed })
    } catch (error) {
      setNotice({ tone: 'error', text: deleteFailureText(error) })
    } finally {
      invalidate()
    }
  }

  return (
    <section className="flex flex-col gap-5">
      <PageHeading
        title={SCHEDULE_MESSAGES.title}
        description={SCHEDULE_MESSAGES.description}
        aside={
          week !== undefined && (
            <CountChip>
              {weekRangeText(
                Date.parse(week.weekStart),
                Date.parse(week.weekEnd),
              )}
            </CountChip>
          )
        }
      />

      {week === undefined ? (
        schedule.isError ? (
          <div className="bg-surface rounded-[12px] px-6 py-6">
            <AreaError
              area={SCHEDULE_MESSAGES.title}
              message={SCHEDULE_MESSAGES.loadFailed}
              onRetry={() => void schedule.refetch()}
            />
          </div>
        ) : (
          <p className="text-secondary py-16 text-center text-[13px]">
            {SCHEDULE_MESSAGES.loading}
          </p>
        )
      ) : (
        <>
          {notice !== null && (
            <Banner
              tone={notice.tone}
              title={notice.text}
              role={notice.tone === 'error' ? 'alert' : 'status'}
            />
          )}
          {schedule.isError && (
            <Banner
              tone="warn"
              title={SCHEDULE_MESSAGES.refetchFailed}
              role="status"
            />
          )}
          <div className="bg-surface flex flex-wrap items-center justify-between gap-4 rounded-[14px] px-5 py-4">
            <ul className="flex flex-wrap items-center gap-4">
              <LegendItem
                tone={SLOT_TONE.member}
                label={SCHEDULE_MESSAGES.legendMember}
              />
              <LegendItem
                tone={SLOT_TONE.operator}
                label={SCHEDULE_MESSAGES.legendOperator}
              />
            </ul>
            <button type="button" className={BUTTON.outline} onClick={refresh}>
              {SCHEDULE_MESSAGES.refresh}
            </button>
          </div>
          {week.slots.length === 0 && (
            <Banner tone="info" title={SCHEDULE_MESSAGES.emptyWeek} />
          )}
          <WeekGrid
            week={week}
            now={now}
            onSelectSlot={(slot) => setSelectedId(slot.slotId)}
            onSelectCell={(cellStart) => {
              setNotice(null)
              setCreateStart(cellStart)
            }}
          />
        </>
      )}

      {selected !== null && (
        <SlotDetailDialog
          slot={selected}
          now={now}
          onClose={() => setSelectedId(null)}
          onDelete={(slot) => void remove(slot)}
        />
      )}
      {createStart !== null && week !== undefined && (
        <CreateSlotDialog
          week={week}
          now={now}
          initialStart={createStart}
          onClose={() => setCreateStart(null)}
          onCreated={() => {
            setCreateStart(null)
            setNotice({ tone: 'ok', text: SCHEDULE_MESSAGES.created })
          }}
        />
      )}
    </section>
  )
}

function LegendItem({ tone, label }: { tone: string; label: string }) {
  return (
    <li className="text-primary flex items-center gap-2 text-[12px] font-bold">
      <span
        aria-hidden
        className={`size-3 rounded-[3px] border-l-[3px] ${tone}`}
      />
      {label}
    </li>
  )
}
