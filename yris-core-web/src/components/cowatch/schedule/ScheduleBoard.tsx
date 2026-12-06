import { useEffect, useRef } from 'react'
import type { UseQueryResult } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { useMediaQuery } from '@astryxdesign/core/hooks'
import { InlineFailure } from '@/components/InlineFailure'
import { useLanguage } from '@/hooks/use-language'
import { useOpenScheduledRoom } from '@/hooks/use-open-schedule-modal'
import { formatScheduleWeekRange } from '@/lib/cowatch-schedule-labels'
import type { WeekSchedule } from '@/schemas/cowatch-schedule'
import { ScheduleDayView } from './ScheduleDayView'
import { ScheduleBoardHead } from './ScheduleModalHead'
import {
  SCHEDULE_DAY_SCROLL_HEIGHT,
  SCHEDULE_WEEK_SCROLL_HEIGHT,
} from './ScheduleTimetable'
import { ScheduleWeekGrid } from './ScheduleWeekGrid'

/** 주간 표를 그릴 폭(md) — 로비 조건 줄과 같은 경계다. 좁으면 하루씩 본다. */
export const SCHEDULE_WIDE_QUERY = '(min-width: 48rem)'

/** 편성표로 돌아올 때 띄우는 알림 줄 — 편성함·취소함·이미 없어진 편성. */
export type ScheduleBoardNotice = 'created' | 'cancelled' | 'gone'

const NOTICE_KEYS: Record<ScheduleBoardNotice, string> = {
  created: 'cowatch.schedule.created',
  cancelled: 'cowatch.schedule.cancel.done',
  gone: 'cowatch.schedule.cancel.gone',
}

interface ScheduleBoardProps {
  /** 모달 이름이 되는 제목의 ID. */
  titleId: string
  query: UseQueryResult<WeekSchedule, unknown>
  now: number
  /** 폼·내 편성에서 돌아왔으면 고른 칸(또는 그 편성의 시작) — 그 시각을 보이고 칸에 포커스를 돌려준다. */
  focusStart: number | null
  /** 내 편성에서 그냥 돌아왔으면 그 편성 — 블록에 포커스를 돌려준다. */
  focusSlotId: string | null
  /** 방금 편성·취소했다 — 알림 줄을 띄우고 포커스를 옮긴다. */
  notice: ScheduleBoardNotice | null
  onPickCell: (cellStart: number) => void
  /** 내 편성 블록을 눌렀다. */
  onOpenSlot: (slotId: string) => void
  onClose: () => void
}

/**
 * 편성표 화면 — 머리(빨간 부제 「10/26 월 – 11/1 일」·「이번 주 편성표」·+·X)와 알림 줄, 아래에 시간표.
 * 폭이 넓으면 주간 표, 좁으면 요일 탭 + 하루 표 하나만 그린다(두 벌을 함께 그리면 칸 버튼 336개가 겹친다).
 *
 * + 는 빈 칸을 누르라는 안내만 띄운다(비회원이면 로그인 창). 기다리는 동안 시간표 높이의 자리, 실패하면
 * 이 자리의 오류와 「다시 시도」, 편성이 없으면 표 위에 한 줄 안내를 둔다.
 */
export function ScheduleBoard({
  titleId,
  query,
  now,
  focusStart,
  focusSlotId,
  notice,
  onPickCell,
  onOpenSlot,
  onClose,
}: ScheduleBoardProps) {
  const { t } = useTranslation()
  const language = useLanguage()
  const isWide = useMediaQuery(SCHEDULE_WIDE_QUERY)
  const openRoom = useOpenScheduledRoom()
  const boardRef = useRef<HTMLDivElement>(null)
  const noticeRef = useRef<HTMLParagraphElement>(null)
  const schedule = query.data
  const isFailed = query.isError && !query.isFetching
  const weekRange =
    schedule === undefined
      ? null
      : formatScheduleWeekRange(schedule, language, t)

  // 폼·내 편성에서 돌아오면 사라졌던 포커스를 알림 줄이나 고른 칸·그 편성 블록으로 돌려준다. 세 값은 화면을
  // 오갈 때만 바뀌고 그때 이 화면을 새로 그리므로 처음 그릴 때 한 번이다.
  useEffect(() => {
    if (notice !== null) {
      noticeRef.current?.focus()
      return
    }
    const target =
      focusSlotId !== null
        ? `[data-slot-id="${focusSlotId}"]`
        : focusStart !== null
          ? `[data-cell-start="${focusStart}"]`
          : null
    if (target === null) return
    boardRef.current?.querySelector<HTMLElement>(target)?.focus()
  }, [notice, focusStart, focusSlotId])

  function renderBody() {
    if (isFailed) {
      return (
        <InlineFailure
          message={t('cowatch.schedule.loadError')}
          retryLabel={t('common.retry')}
          onRetry={() => {
            // 누른 버튼은 자리표시로 바뀌며 사라진다 — 포커스를 화면에 둔다.
            void query.refetch()
            boardRef.current?.focus()
          }}
        />
      )
    }
    if (schedule === undefined) {
      return (
        <div
          role="status"
          aria-label={t('cowatch.schedule.loading')}
          className={`bg-border rounded-lg ${isWide ? SCHEDULE_WEEK_SCROLL_HEIGHT : SCHEDULE_DAY_SCROLL_HEIGHT}`}
        />
      )
    }
    const gridProps = {
      schedule,
      now,
      focusAt: focusStart ?? now,
      onPickCell,
      onOpenRoom: openRoom,
      onOpenSlot,
    }
    return (
      <>
        {schedule.slots.length === 0 && (
          <p className="text-secondary text-base font-medium">
            {t('cowatch.schedule.empty')}
          </p>
        )}
        {isWide ? (
          <ScheduleWeekGrid {...gridProps} />
        ) : (
          <ScheduleDayView {...gridProps} />
        )}
      </>
    )
  }

  return (
    <div
      ref={boardRef}
      tabIndex={-1}
      className="flex flex-col gap-5 outline-none"
    >
      <ScheduleBoardHead
        titleId={titleId}
        kicker={weekRange}
        onClose={onClose}
      />
      {notice !== null && (
        <p
          ref={noticeRef}
          role="status"
          tabIndex={-1}
          className="bg-body text-primary rounded-md px-3.5 py-3 text-[13px] font-medium outline-none"
        >
          {t(NOTICE_KEYS[notice])}
        </p>
      )}
      {renderBody()}
    </div>
  )
}
