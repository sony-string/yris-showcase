import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import { SquarePlusIcon } from '@/components/cowatch/schedule/SquarePlusIcon'
import {
  ensureScheduleMember,
  useOpenScheduleModal,
} from '@/hooks/use-open-schedule-modal'

/**
 * 카드 줄 끝 「편성하기」 카드 — 보고 싶은 작품이 없으면 직접 편성하게 한다. 점선 테두리의 반투명 면이다. 휴대폰은
 * 카드가 좁아 설명 줄을 빼고(편성 카드보다 키가 커져 줄 전체가 늘어나지 않게) 물음과 버튼만 둔다.
 * 누르면 회원은 편성표 모달이 열리고(빈 칸을 누르면 편성 폼), 비회원은 편성표 맥락 로그인 창이 먼저 뜬 뒤
 * 로그인하면 편성표로 돌아온다.
 */
export function WeekStripScheduleCard() {
  const { t } = useTranslation()
  const openSchedule = useOpenScheduleModal()

  async function handleScheduleClick() {
    if (await ensureScheduleMember()) openSchedule()
  }

  return (
    <li className="border-on-schedule/80 bg-on-schedule/15 flex w-[148px] shrink-0 snap-start flex-col justify-center gap-2 rounded-md border-2 border-dashed p-3 md:w-[196px] md:gap-2.5 md:p-4">
      <span
        aria-hidden
        className="bg-schedule-pill text-on-schedule-pill flex size-9 items-center justify-center rounded-full md:size-10"
      >
        <SquarePlusIcon className="size-5" />
      </span>
      <p className="text-[13px] leading-snug font-bold md:text-[15px]">
        {t('cowatch.lobby.weekStrip.moreTitle')}
      </p>
      <p className="hidden text-[12px] leading-normal font-medium md:block">
        {t('cowatch.lobby.weekStrip.moreBody')}
      </p>
      <Button
        label={t('cowatch.lobby.weekStrip.schedule')}
        variant="secondary"
        className="bg-schedule-pill text-on-schedule-pill h-11 w-full rounded-sm border-0 text-[13px] font-bold"
        onClick={() => void handleScheduleClick()}
      />
    </li>
  )
}
