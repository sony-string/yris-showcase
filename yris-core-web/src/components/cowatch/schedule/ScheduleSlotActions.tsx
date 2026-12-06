import { useEffect, useId, useLayoutEffect, useRef, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import {
  useCancelScheduleSlot,
  type CancelRejection,
} from '@/hooks/use-cancel-schedule-slot'
import { useDiscordAlarmUrl } from '@/hooks/use-discord-alarm-url'
import { useOpenScheduledRoom } from '@/hooks/use-open-schedule-modal'
import { track } from '@/lib/analytics'
import { myScheduleSlotState } from '@/lib/cowatch-schedule-mine'
import type { ScheduleSlot } from '@/schemas/cowatch-schedule'
import { ModalBanner } from '../ModalBanner'
import { SECONDARY_SURFACE } from '../modal-styles'

/** 버튼 줄 — 편성하기 폼과 같은 크기다. */
const BUTTON = 'h-11 rounded-md px-4 text-lg font-medium disabled:opacity-40'

const REJECTION_KEYS: Record<CancelRejection, string> = {
  closed: 'cowatch.schedule.cancel.tooLate',
  unknown: 'cowatch.error.retryLater',
}

interface ScheduleSlotActionsProps {
  slot: ScheduleSlot
  now: number
  onCancelled: () => void
  onGone: () => void
}

/**
 * 내 편성 화면의 할 일 — 시작 1시간 전(봇이 방을 열기 전)까지는 「편성 취소」, 누르면 같은 자리에서 한 번 더
 * 묻는다(「돌아가기」·「편성 취소」). 방이 열렸거나 1시간 안이면 버튼 없이 안내만 두고, 이어진 방이 있으면
 * 「방으로 가기」(편성표의 LIVE·입장 가능 블록과 같은 길)를 둔다. 끝난 편성은 아무것도 두지 않는다.
 *
 * 「방이 열렸다」는 거절이 오면 편성표를 다시 받고 안내 줄만 남긴다. 일시 실패는 안내 줄을 띄우고 확인을
 * 그대로 두어 다시 누를 수 있다. 확인을 열고 닫을 때 사라지는 버튼 대신 질문·「편성 취소」로 포커스를 옮긴다.
 *
 * 예정 편성이면 버튼 줄 앞에 「디스코드로 알림 받기」 링크를 둔다(SPEC-FDH-404 — 편성표 블록의 종과 같은 링크다.
 * 내 편성 블록은 버튼이라 종을 품지 못해 여기 둔다). 취소를 묻는 동안에는 그 줄이 확인으로 바뀌어 빠진다.
 */
export function ScheduleSlotActions({
  slot,
  now,
  onCancelled,
  onGone,
}: ScheduleSlotActionsProps) {
  const { t } = useTranslation()
  const questionId = useId()
  const openRoom = useOpenScheduledRoom()
  const [isConfirming, setIsConfirming] = useState(false)
  const { rejection, isPending, cancel } = useCancelScheduleSlot({
    onCancelled,
    onGone,
  })
  const alarmUrl = useDiscordAlarmUrl(slot)
  const bannerRef = useRef<HTMLDivElement>(null)
  const questionRef = useRef<HTMLParagraphElement>(null)
  const cancelRef = useRef<HTMLButtonElement>(null)
  const wasConfirming = useRef(false)
  const state =
    rejection === 'closed' ? 'closed' : myScheduleSlotState(slot, now)
  const roomId =
    slot.status === 'LIVE' || slot.status === 'OPEN' ? slot.roomId : null
  const alarmLink =
    alarmUrl === null ? null : (
      <Button
        href={alarmUrl.href}
        target={alarmUrl.target}
        rel={alarmUrl.rel}
        variant="secondary"
        label={t('cowatch.schedule.discordAlarm')}
        className={`${BUTTON} ${SECONDARY_SURFACE}`}
        onClick={() => track('discord_click', { click_from: 'schedule' })}
      />
    )

  useEffect(() => {
    if (isConfirming) questionRef.current?.focus()
    else if (wasConfirming.current) cancelRef.current?.focus()
    wasConfirming.current = isConfirming
  }, [isConfirming])

  // 요청 중 버튼이 비활성이 되며 포커스를 잃는다 — 거절로 끝나면 알림 줄로 옮긴다.
  useLayoutEffect(() => {
    if (rejection !== null) bannerRef.current?.focus()
  }, [rejection])

  function renderBody() {
    if (state === 'ended') return null
    if (state === 'closed') {
      return (
        <>
          {rejection === null && (
            <p className="text-secondary text-sm font-medium">
              {t('cowatch.schedule.cancel.closed')}
            </p>
          )}
          {(roomId !== null || alarmLink !== null) && (
            <div className="flex justify-end gap-2">
              {alarmLink}
              {roomId !== null && (
                <Button
                  type="button"
                  variant="primary"
                  label={t('cowatch.schedule.cancel.goToRoom')}
                  className={BUTTON}
                  onClick={() => openRoom(roomId)}
                />
              )}
            </div>
          )}
        </>
      )
    }
    if (!isConfirming) {
      return (
        <div className="flex justify-end gap-2">
          {alarmLink}
          <Button
            ref={cancelRef}
            type="button"
            variant="secondary"
            label={t('cowatch.schedule.cancel.button')}
            className={`${BUTTON} ${SECONDARY_SURFACE} text-error`}
            onClick={() => setIsConfirming(true)}
          />
        </div>
      )
    }
    return (
      <div
        role="group"
        aria-labelledby={questionId}
        className="bg-body flex flex-col gap-4 rounded-md p-4"
      >
        <p
          ref={questionRef}
          id={questionId}
          tabIndex={-1}
          className="text-primary text-base font-medium outline-none"
        >
          {t('cowatch.schedule.cancel.confirm')}
        </p>
        <div className="flex justify-end gap-2">
          <Button
            type="button"
            variant="secondary"
            label={t('cowatch.schedule.cancel.keep')}
            className={`${BUTTON} ${SECONDARY_SURFACE}`}
            isDisabled={isPending}
            onClick={() => setIsConfirming(false)}
          />
          <Button
            type="button"
            variant="destructive"
            label={t('cowatch.schedule.cancel.button')}
            className={BUTTON}
            isLoading={isPending}
            onClick={() => cancel(slot.slotId)}
          />
        </div>
      </div>
    )
  }

  return (
    <div className="flex flex-col gap-4">
      {rejection !== null && (
        <ModalBanner
          message={t(REJECTION_KEYS[rejection])}
          bannerRef={bannerRef}
        />
      )}
      {renderBody()}
    </div>
  )
}
