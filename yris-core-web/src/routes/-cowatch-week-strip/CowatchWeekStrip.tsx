import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { weekScheduleQueryOptions } from '@/api/cowatch-schedule'
import { ScheduleArtBackdrop } from '@/components/cowatch/schedule/ScheduleArt'
import { useMinuteNow } from '@/hooks/use-minute-now'
import { useOpenScheduleModal } from '@/hooks/use-open-schedule-modal'
import {
  scheduleColorClass,
  scheduleFadeClass,
} from '@/lib/cowatch-schedule-color'
import { pickStripSlots } from '@/lib/cowatch-week-strip'
import type { ScheduleSlot } from '@/schemas/cowatch-schedule'
import { WeekStripEmpty } from './WeekStripEmpty'
import { WeekStripFeature } from './WeekStripFeature'
import { WeekStripRail } from './WeekStripRail'

/**
 * 로비 「이번 주 같이보기 편성」 띠 — 제목 줄 아래·탭 위. 이번 주 남은 편성(방송 중·입장 가능·예정)을 흰 카드로
 * 가로로 늘어놓고, 띠 바탕은 고른 편성의 작품 그림과 작품 색이다. 카드에 마우스를 올리거나 포커스하면(휴대폰은
 * 넘기다 멈춘 카드·누른 카드) 그 편성이 바탕과 소개 줄로 올라온다 — 처음에는 첫 편성(방송 중이 있으면 그것)이다.
 * 넓은 폭은 왼쪽(글자 쪽)이 작품 색 단색이고 오른쪽으로 그림이 비치며, 휴대폰은 아래(카드 쪽)가 단색이고 위로
 * 그림이 비친다 — 그림 위 머리 줄은 옅은 그림자로 읽히게 한다.
 *
 * 작품 하나만 크게 보이면 관심 없는 사람은 지나치므로, 이번 주 편성을 한눈에 보이고 카드마다 디스코드 알림을
 * 달아 디스코드로 데려온다. 목록 끝에는 「편성하기」 카드를 둔다. 남은 편성이 없으면 빈 띠(`WeekStripEmpty`)를,
 * 편성표를 받는 중이거나 받지 못했으면 아무것도 그리지 않는다(로비를 흔들지 않는다).
 */
export function CowatchWeekStrip() {
  const { data } = useQuery(weekScheduleQueryOptions())
  const now = useMinuteNow()

  if (data === undefined) return null
  const slots = pickStripSlots(data.slots, now)
  if (slots.length === 0) return <WeekStripEmpty slots={data.slots} />
  return <WeekStripBand slots={slots} now={now} />
}

interface WeekStripBandProps {
  slots: ScheduleSlot[]
  now: number
}

function WeekStripBand({ slots, now }: WeekStripBandProps) {
  const { t } = useTranslation()
  const openSchedule = useOpenScheduleModal()
  const [activeId, setActiveId] = useState<string | null>(null)
  // 고른 편성이 다시 받은 편성표에서 빠졌으면(끝남·취소) 첫 편성으로 돌아간다.
  const active = slots.find((slot) => slot.slotId === activeId) ?? slots[0]
  const { cowatchTitleId, bannerAssetUrl, coverAssetUrl } = active.anime

  return (
    <section
      aria-labelledby="cowatch-week-strip-title"
      className={`${scheduleColorClass(cowatchTitleId)} text-on-schedule relative isolate flex flex-col gap-3 overflow-hidden rounded-md py-3.5 md:gap-4 md:py-6`}
    >
      <ScheduleArtBackdrop
        key={active.slotId}
        url={bannerAssetUrl ?? coverAssetUrl}
        veilClassName={`bg-linear-to-t from-45% via-75% md:bg-linear-to-r md:from-30% md:via-60% ${scheduleFadeClass(cowatchTitleId)}`}
        isEager
      />
      <div className="flex items-start justify-between gap-4 px-3.5 md:px-7">
        <div className="flex min-w-0 flex-col gap-1">
          <h2
            id="cowatch-week-strip-title"
            className="text-[13px] leading-[18px] font-bold [text-shadow:0_1px_4px_rgb(0_0_0/0.45)] md:text-[15px] md:[text-shadow:none]"
          >
            {t('cowatch.lobby.weekStrip.title')}
          </h2>
          <p className="hidden text-[13px] font-medium md:block">
            {t('cowatch.lobby.weekStrip.hint')}
          </p>
        </div>
        <button
          type="button"
          className="shrink-0 cursor-pointer text-[12px] font-bold [text-shadow:0_1px_4px_rgb(0_0_0/0.45)] md:text-[13px] md:[text-shadow:none]"
          onClick={openSchedule}
        >
          {t('cowatch.lobby.weekStrip.seeAll')}
          <span aria-hidden> ›</span>
        </button>
      </div>
      <WeekStripFeature slot={active} now={now} />
      <WeekStripRail
        slots={slots}
        activeId={active.slotId}
        now={now}
        onActiveChange={setActiveId}
      />
    </section>
  )
}
