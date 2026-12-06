import { useTranslation } from 'react-i18next'
import { Icon } from '@astryxdesign/core/Icon'
import { IconButton } from '@astryxdesign/core/IconButton'
import { Tab, TabList } from '@astryxdesign/core/TabList'
import { ToggleButton } from '@astryxdesign/core/ToggleButton'
import {
  TRAY_ERAS,
  type TrayEra,
  type TrayPager as TrayPagerValue,
  type TrayYear,
} from './tier-tray-groups'

interface TrayEraTabsProps {
  era: TrayEra
  isPhone: boolean
  onChange: (era: TrayEra) => void
}

/** 연대 탭 — 다섯 칸을 똑같이 나눈다. 휴대폰은 누르기 쉽게 44px이다. */
export function TrayEraTabs({ era, isPhone, onChange }: TrayEraTabsProps) {
  const { t } = useTranslation()
  const tabClass = `px-0 text-base font-medium text-secondary aria-[current=page]:font-bold aria-[current=page]:text-primary ${isPhone ? 'h-11' : 'h-9'}`

  return (
    <TabList
      aria-label={t('tierList.board.eraLabel')}
      value={era}
      layout="fill"
      hasDivider
      className={isPhone ? 'px-2' : undefined}
      onChange={(value) => onChange(value as TrayEra)}
    >
      {TRAY_ERAS.map((value) => (
        <Tab
          key={value}
          value={value}
          label={t(`tierList.board.era.${value}`)}
          className={tabClass}
        />
      ))}
    </TabList>
  )
}

interface TrayYearChipsProps {
  /** null이면 「전체」다. */
  year: number | null
  years: readonly TrayYear[]
  isPhone: boolean
  onChange: (year: number | null) => void
}

/** 연도 칩 — PC는 28px로 줄바꿈하고, 휴대폰은 36px로 카드 자리를 줄이지 않게 가로로 민다. */
export function TrayYearChips({
  year,
  years,
  isPhone,
  onChange,
}: TrayYearChipsProps) {
  const { t } = useTranslation()
  const chips = [
    { value: null, label: t('tierList.board.yearAll') },
    ...years.map(({ year: value }) => ({ value, label: String(value) })),
  ]

  return (
    <div
      role="group"
      aria-label={t('tierList.board.yearLabel')}
      className={`flex gap-1.5 ${isPhone ? '[scrollbar-width:none] overflow-x-auto overscroll-x-contain px-4' : 'flex-wrap'}`}
    >
      {chips.map(({ value, label }) => (
        <ToggleButton
          key={label}
          label={label}
          size={isPhone ? 'lg' : 'sm'}
          isPressed={value === year}
          className="shrink-0"
          onPressedChange={() => onChange(value)}
        />
      ))}
    </div>
  )
}

interface TrayPagerProps {
  pager: TrayPagerValue
  onChange: (page: number) => void
}

/** 쪽 넘김 — PC 전용으로 목록 아래 한 줄이다. 휴대폰은 쪽을 나누지 않는다. */
export function TrayPager({ pager, onChange }: TrayPagerProps) {
  const { t } = useTranslation()
  const buttons = { size: 'lg', className: 'w-11' } as const

  return (
    <div className="border-border flex items-center justify-between border-t pt-2">
      <IconButton
        {...buttons}
        label={t('tierList.board.pagePrev')}
        icon={<Icon icon="chevronLeft" />}
        isDisabled={!pager.hasPrev}
        onClick={() => onChange(pager.index - 1)}
      />
      <span className="text-primary text-sm tabular-nums">
        {t('tierList.board.pageRange', {
          start: pager.start,
          end: pager.end,
          total: pager.total,
        })}
      </span>
      <IconButton
        {...buttons}
        label={t('tierList.board.pageNext')}
        icon={<Icon icon="chevronRight" />}
        isDisabled={!pager.hasNext}
        onClick={() => onChange(pager.index + 1)}
      />
    </div>
  )
}
