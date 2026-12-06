import { useEffect, useLayoutEffect, useRef } from 'react'
import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import {
  useCreateScheduleSlot,
  type ScheduleRejection,
} from '@/hooks/use-create-schedule-slot'
import { useScheduleSlotForm } from '@/hooks/use-schedule-slot-form'
import { formatScheduleClock } from '@/lib/cowatch-schedule-time'
import type { ScheduleSlot } from '@/schemas/cowatch-schedule'
import { AnimePicker } from '../AnimePicker'
import { EpisodeRangeFields } from '../EpisodeRangeFields'
import { ModalBanner } from '../ModalBanner'
import { OttCards } from '../OttCards'
import { SECONDARY_SURFACE } from '../modal-styles'
import { ScheduleFormHead } from './ScheduleFormHead'

/** 버튼 줄 — 방 만들기 모달과 같은 크기다. */
const FOOTER_BUTTON =
  'h-11 rounded-md px-4 text-lg font-medium disabled:opacity-40'

const REJECTION_KEYS: Record<ScheduleRejection, string> = {
  slotOverlap: 'cowatch.schedule.reject.slotOverlap',
  slotLimit: 'cowatch.schedule.reject.slotLimit',
  slotStartInvalid: 'cowatch.schedule.reject.slotStartInvalid',
  animeNotSupported: 'cowatch.schedule.reject.animeNotSupported',
  episodeRangeInvalid: 'cowatch.schedule.reject.episodeRangeInvalid',
  forbidden: 'cowatch.schedule.reject.forbidden',
  unknown: 'cowatch.error.retryLater',
}

interface ScheduleSlotFormProps {
  /** 모달 이름이 되는 제목의 ID. */
  titleId: string
  /** 고른 칸의 시작 시각(밀리초) — 폼에서는 바꾸지 않는다. */
  startsAt: number
  slots: readonly ScheduleSlot[]
  onBack: () => void
  onCreated: () => void
  onClose: () => void
}

/**
 * 편성하기 폼 — 고른 칸에 작품·볼 OTT·회차 범위를 넣는다(OTT 칸은 방 만들기와 같다, SD-23). 시작 시각은 칸으로 정해지고, 맨 위 부제에 범위로 계산한
 * 끝 시각을, 그 아래에 고른 작품 색의 미리보기를 보인다. 3시간을 넘거나 다음 편성과 겹치면 보내기 전에
 * 막는다.
 *
 * 거절은 맨 위 알림 줄로 보이고 포커스를 옮긴다(방 만들기와 같다).
 */
export function ScheduleSlotForm({
  titleId,
  startsAt,
  slots,
  onBack,
  onCreated,
  onClose,
}: ScheduleSlotFormProps) {
  const { t } = useTranslation()
  const form = useScheduleSlotForm(startsAt, slots)
  const { rejection, isPending, submit } = useCreateScheduleSlot(onCreated)
  const bannerRef = useRef<HTMLDivElement>(null)
  const animeRef = useRef<HTMLButtonElement | null>(null)

  const precheck = form.isOverLimit
    ? t('cowatch.schedule.form.overLimit')
    : form.nextSlot !== undefined
      ? t('cowatch.schedule.form.overlapsNext', {
          time: formatScheduleClock(form.nextSlot.startsAt),
        })
      : null
  const canSubmit = form.isComplete && !isPending

  // 폼이 열리면 누른 칸이 사라져 포커스를 잃는다 — 다음에 고를 작품 칸으로 옮긴다.
  useEffect(() => {
    animeRef.current?.focus()
  }, [])

  // 요청 중 「편성하기」가 비활성이 되며 포커스를 잃는다 — 거절로 끝나면 알림 줄로 옮긴다.
  useLayoutEffect(() => {
    if (rejection !== null) bannerRef.current?.focus()
  }, [rejection])

  function handleSubmit() {
    const input = form.toInput()
    if (input !== null) submit(input)
  }

  return (
    <div className="flex flex-col gap-5">
      <ScheduleFormHead
        titleId={titleId}
        startsAt={startsAt}
        endsAt={form.endsAt}
        hasUnknownRuntime={form.hasUnknownRuntime}
        anime={form.anime}
        episodeRange={form.episodeRange}
        onBack={onBack}
        onClose={onClose}
      />
      {rejection !== null && (
        <ModalBanner
          message={t(REJECTION_KEYS[rejection])}
          bannerRef={bannerRef}
        />
      )}
      <form
        noValidate
        className="flex flex-col gap-5"
        onSubmit={(event) => {
          event.preventDefault()
          handleSubmit()
        }}
      >
        <AnimePicker
          onTriggerMount={(element) => {
            animeRef.current = element
          }}
          value={form.anime}
          onChange={form.pickAnime}
          guideAnimeId={
            form.anime === null ? null : (form.detail.data?.animeId ?? null)
          }
          isDisabled={isPending}
        />
        <OttCards
          available={
            form.anime === null || form.detail.data === undefined
              ? null
              : form.available
          }
          value={form.provider}
          onChange={form.setProvider}
          isDisabled={
            isPending ||
            form.anime === null ||
            form.detail.data === undefined ||
            form.detail.isFetching ||
            form.detail.isError
          }
        />
        <div className="flex flex-col gap-2">
          <EpisodeRangeFields
            detail={form.anime === null ? null : form.detail}
            provider={form.provider}
            startSeason={form.startSeason}
            startId={form.startId}
            endSeason={form.endSeason}
            endId={form.endId}
            onStartSeasonChange={form.setStartSeason}
            onStartChange={form.setStart}
            onEndSeasonChange={form.setEndSeason}
            onEndChange={form.setEnd}
            isReversed={form.isReversed}
            isDisabled={isPending}
          />
          {precheck !== null && (
            <p className="text-error text-sm font-bold">{precheck}</p>
          )}
        </div>
        <div className="flex justify-end gap-2">
          <Button
            type="button"
            variant="secondary"
            label={t('cowatch.schedule.form.cancel')}
            className={`${FOOTER_BUTTON} ${SECONDARY_SURFACE}`}
            onClick={onBack}
          />
          <Button
            type="submit"
            variant="primary"
            label={t('cowatch.schedule.form.submit')}
            className={FOOTER_BUTTON}
            isDisabled={!canSubmit}
            isLoading={isPending}
          />
        </div>
      </form>
    </div>
  )
}
