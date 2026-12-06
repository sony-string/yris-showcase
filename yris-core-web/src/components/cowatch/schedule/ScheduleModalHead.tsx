import { useState, type ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import { Icon } from '@astryxdesign/core/Icon'
import { IconButton } from '@astryxdesign/core/IconButton'
import { ensureScheduleMember } from '@/hooks/use-open-schedule-modal'
import { SquarePlusIcon } from './SquarePlusIcon'

interface ScheduleModalHeadProps {
  /** 모달 이름이 되는 제목의 ID — 부제는 이름에 넣지 않는다. */
  titleId: string
  title: string
  /** 제목 위 빨간 부제 — 아직 모르면 null(편성표를 받기 전). */
  kicker: string | null
  onClose: () => void
  /** 닫기 왼쪽 아이콘 버튼 — 편성표의 「편성하기」(+). */
  action?: ReactNode
  /** 있으면 맨 위 줄에 「‹ 편성표」와 닫기를 두고 제목 줄에는 버튼을 두지 않는다 — 편성하기 폼. */
  onBack?: () => void
}

/**
 * 편성표 모달 머리 — 빨간 부제(13) 아래 큰 제목(28). 편성표는 제목 줄 오른쪽에 + 와 닫기(X)를, 편성하기
 * 폼은 맨 위 줄에 「‹ 편성표」와 닫기를 둔다(Figma 337v2 N1·N4).
 */
export function ScheduleModalHead({
  titleId,
  title,
  kicker,
  onClose,
  action,
  onBack,
}: ScheduleModalHeadProps) {
  const { t } = useTranslation()

  const close = (
    <IconButton
      label={t('common.close')}
      variant="ghost"
      size="sm"
      icon={<Icon icon="close" size="md" />}
      onClick={onClose}
    />
  )
  const heading = (
    <div className="flex min-w-0 flex-1 flex-col gap-0.5">
      {kicker !== null && (
        <p className="text-brand-coral text-[13px] leading-[18px] font-bold">
          {kicker}
        </p>
      )}
      <h2
        id={titleId}
        className="font-heading text-primary text-[28px] leading-[38px] font-bold wrap-anywhere"
      >
        {title}
      </h2>
    </div>
  )

  if (onBack !== undefined) {
    return (
      <header className="flex flex-col gap-5">
        <div className="flex items-center justify-between gap-3">
          <Button
            variant="ghost"
            size="sm"
            icon={<Icon icon="chevronLeft" size="sm" />}
            label={t('cowatch.schedule.form.back')}
            className="-ml-2 text-base font-bold"
            onClick={onBack}
          />
          {close}
        </div>
        {heading}
      </header>
    )
  }
  return (
    <header className="flex items-start gap-4">
      {heading}
      <div className="flex shrink-0 items-center gap-3">
        {action}
        {close}
      </div>
    </header>
  )
}

interface ScheduleBoardHeadProps {
  titleId: string
  /** 이번 주 범위 「10/26 월 – 11/1 일」 — 편성표를 받기 전이면 null. */
  kicker: string | null
  onClose: () => void
}

/**
 * 편성표 화면 머리 — 「이번 주 편성표」와 + (이름 「편성하기」)·닫기. + 는 빈 칸을 누르라는 안내만 띄우고,
 * 비회원이면 로그인 창을 연다.
 */
export function ScheduleBoardHead({
  titleId,
  kicker,
  onClose,
}: ScheduleBoardHeadProps) {
  const { t } = useTranslation()
  const [isHintShown, setIsHintShown] = useState(false)

  async function handleAddClick() {
    if (await ensureScheduleMember()) setIsHintShown(true)
  }

  // 안내 줄은 비어 있으면 높이가 없어야 해서 머리와 한 덩어리로 둔다(칸 사이 20이 붙지 않게).
  return (
    <div className="flex flex-col">
      <ScheduleModalHead
        titleId={titleId}
        title={t('cowatch.schedule.title')}
        kicker={kicker}
        onClose={onClose}
        action={
          <IconButton
            label={t('cowatch.schedule.add')}
            variant="ghost"
            size="sm"
            icon={<Icon icon={SquarePlusIcon} size="md" />}
            onClick={() => void handleAddClick()}
          />
        }
      />
      <p role="status" className="text-secondary text-sm font-medium">
        {isHintShown && (
          <span className="block pt-3">{t('cowatch.schedule.addHint')}</span>
        )}
      </p>
    </div>
  )
}
