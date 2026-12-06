import { useLayoutEffect, useRef, useState, type ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { useLanguage } from '@/hooks/use-language'
import { SCHEDULE_PX_PER_MINUTE } from '@/lib/cowatch-schedule-grid'
import { formatScheduleDay } from '@/lib/cowatch-schedule-time'

/**
 * 편성표 시간표의 공용 조각 — 둥근 틀과 바닥 안내 줄, 스크롤 상자, 시각 눈금, 요일 머리. PC 주간 표와 좁은
 * 폭 하루 표가 같이 쓴다(Figma 337v2 N1·N3).
 */

/**
 * 시간표 스크롤 상자 높이 — 화면 높이에서 모달 머리·안내 줄·바닥 줄을 뺀 만큼. 주간 표는 스크롤 안에 붙은
 * 요일 머리(36)까지 넣어 몸통 520, 하루 표는 요일 탭·머리가 밖에 있어 몸통 500이 최대다.
 */
export const SCHEDULE_WEEK_SCROLL_HEIGHT = 'h-[min(556px,calc(100dvh-19rem))]'
export const SCHEDULE_DAY_SCROLL_HEIGHT = 'h-[min(500px,calc(100dvh-21rem))]'

interface ScheduleTimetableFrameProps {
  /** 휴대폰 하루 표 — 바닥 안내를 앞 문장만 둔다. */
  isShortHint: boolean
  children: ReactNode
}

/** 시간표 틀 — 둥근 16·1px 테두리, 맨 아래에 「빈 칸을 누르면 편성할 수 있어요 …」 안내 줄. */
export function ScheduleTimetableFrame({
  isShortHint,
  children,
}: ScheduleTimetableFrameProps) {
  const { t } = useTranslation()

  return (
    <div className="border-border bg-surface overflow-hidden rounded-lg border">
      {children}
      <p className="border-border text-secondary border-t px-3.5 py-3 text-sm leading-4 font-medium">
        {t(
          isShortHint
            ? 'cowatch.schedule.gridHintShort'
            : 'cowatch.schedule.gridHint',
        )}
      </p>
    </div>
  )
}

interface ScheduleScrollAreaProps {
  /** 높이 클래스 — 위 두 상수 중 하나. */
  heightClass: string
  /** 처음 열 때 화면 가운데 둘 시각 — 그 요일 00:00부터의 분. */
  focusMinute: number
  children: ReactNode
}

/**
 * 시간표 스크롤 상자 — 처음 그릴 때 한 번만 `focusMinute`이 가운데쯤 오게 내린다. 밤에는 끝에 닿아
 * 18시쯤이 맨 위가 된다. 그 뒤로는 사용자가 내린 자리를 지킨다(요일 탭을 바꿔도 그대로).
 */
export function ScheduleScrollArea({
  heightClass,
  focusMinute,
  children,
}: ScheduleScrollAreaProps) {
  const ref = useRef<HTMLDivElement>(null)
  const [initialMinute] = useState(focusMinute)

  useLayoutEffect(() => {
    const element = ref.current
    if (element === null) return
    element.scrollTop = Math.max(
      0,
      initialMinute * SCHEDULE_PX_PER_MINUTE - element.clientHeight / 2,
    )
  }, [initialMinute])

  return (
    <div
      ref={ref}
      className={`${heightClass} overflow-y-auto overscroll-contain`}
    >
      {children}
    </div>
  )
}

/**
 * 시각 눈금 — 1시간마다 숫자만(「0」…「23」), 정시 선 4px 아래. 칸 버튼 이름에 시각이 있어 읽히지 않게
 * 둔다.
 */
export function ScheduleTimeAxis() {
  return (
    <div aria-hidden className="flex flex-col">
      {Array.from({ length: 24 }, (_, hour) => (
        <span
          key={hour}
          className="text-secondary h-15 pt-1 pl-2 text-[11px] leading-none font-medium"
        >
          {hour}
        </span>
      ))}
    </div>
  )
}

interface ScheduleDayHeaderProps {
  dayStart: number
  isToday: boolean
}

/** 요일 머리 「수 10/29」(높이 36) — 오늘은 코랄 굵은 글씨다. */
export function ScheduleDayHeader({
  dayStart,
  isToday,
}: ScheduleDayHeaderProps) {
  const language = useLanguage()

  return (
    <span
      aria-current={isToday ? 'date' : undefined}
      className={`flex h-9 items-center justify-center text-sm leading-4 ${
        isToday ? 'text-brand-coral font-bold' : 'text-secondary font-medium'
      }`}
    >
      {formatScheduleDay(dayStart, language)}
    </span>
  )
}
