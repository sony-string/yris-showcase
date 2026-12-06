import { useTranslation } from 'react-i18next'
import { useLanguage } from '@/hooks/use-language'
import { useViewerUid } from '@/hooks/use-viewer-uid'
import { isMyScheduleSlot } from '@/lib/cowatch-schedule-mine'
import {
  SCHEDULE_CELLS_PER_DAY,
  SCHEDULE_PX_PER_MINUTE,
  isCellSelectable,
  isCellShadedBlocked,
  segmentsOfDay,
} from '@/lib/cowatch-schedule-grid'
import {
  SCHEDULE_CELL_MS,
  SCHEDULE_DAY_MS,
  formatScheduleClockAt,
  formatScheduleDay,
  kstMinuteOfDay,
} from '@/lib/cowatch-schedule-time'
import type { WeekSchedule } from '@/schemas/cowatch-schedule'
import { ScheduleSlotBlock } from './ScheduleSlotBlock'

/** 30분 칸 — 높이 30(1시간 60). 선은 정시 자리(:30 칸 아래)에만 옅은 1px이다. */
const CELL = 'block h-7.5 w-full border-border'

export interface ScheduleDayColumnProps {
  /** 그 요일 00:00 KST(밀리초). */
  dayStart: number
  schedule: WeekSchedule
  now: number
  onPickCell: (cellStart: number) => void
  onOpenRoom: (roomId: string) => void
  /** 내 편성 블록을 눌렀다 — 내 편성 화면으로 넘어간다. */
  onOpenSlot: (slotId: string) => void
}

/**
 * 요일 칸 하나 — 30분 칸 48개 위에 편성 블록을 얹는다. 누를 수 있는 빈 칸(5분 넘게 남음·이번 주 안·편성
 * 밖)만 흰 버튼이다. 시각 때문에 막힌 칸과 끝난 편성 밑은 옅은 회색 막은 칸이고(흐린 블록 아래가 회색),
 * 살아 있는 편성에 걸린 칸은 누를 수 없을 뿐 흰 채로 둔다.
 * 버튼 이름에 요일·날짜·시각을 모두 담아 표 머리를 보지 않아도 어느 칸인지 읽힌다. 오늘 칸에는 지금
 * 시각 줄(코랄 2px, 왼쪽 끝 점)을 긋는다.
 */
export function ScheduleDayColumn({
  dayStart,
  schedule,
  now,
  onPickCell,
  onOpenRoom,
  onOpenSlot,
}: ScheduleDayColumnProps) {
  const { t } = useTranslation()
  const language = useLanguage()
  const viewerUid = useViewerUid()
  const day = formatScheduleDay(dayStart, language)
  const segments = segmentsOfDay(schedule.slots, dayStart)
  const isToday = now >= dayStart && now < dayStart + SCHEDULE_DAY_MS
  const cells = Array.from(
    { length: SCHEDULE_CELLS_PER_DAY },
    (_, index) => dayStart + index * SCHEDULE_CELL_MS,
  )

  return (
    <div className="border-border relative border-l">
      {cells.map((cellStart, index) => {
        // 맨 아래 24시 선은 바닥 안내 줄의 윗선과 겹치므로 긋지 않는다.
        const line =
          index % 2 === 1 && index < SCHEDULE_CELLS_PER_DAY - 1
            ? 'border-b'
            : ''
        if (!isCellSelectable(cellStart, now, schedule)) {
          const shade = isCellShadedBlocked(cellStart, now, schedule)
            ? 'bg-schedule-blocked'
            : 'bg-surface'
          return <div key={cellStart} className={`${CELL} ${line} ${shade}`} />
        }
        return (
          <button
            key={cellStart}
            type="button"
            data-cell-start={cellStart}
            aria-label={t('cowatch.schedule.cell', {
              day,
              time: formatScheduleClockAt(cellStart),
            })}
            className={`${CELL} ${line} bg-surface hover:bg-overlay-hover focus-visible:outline-accent cursor-pointer focus-visible:outline-2 focus-visible:-outline-offset-2`}
            onClick={() => onPickCell(cellStart)}
          />
        )
      })}
      {isToday && (
        <div
          aria-hidden
          className="bg-brand-coral pointer-events-none absolute inset-x-0 z-[1] h-0.5"
          style={{ top: kstMinuteOfDay(now) * SCHEDULE_PX_PER_MINUTE }}
        >
          <span className="bg-brand-coral absolute top-1/2 -left-1 size-2 -translate-y-1/2 rounded-full" />
        </div>
      )}
      {segments.map((segment) => (
        <ScheduleSlotBlock
          key={segment.slot.slotId}
          segment={segment}
          onOpenRoom={onOpenRoom}
          onOpenMine={
            isMyScheduleSlot(segment.slot, viewerUid) ? onOpenSlot : null
          }
        />
      ))}
    </div>
  )
}
