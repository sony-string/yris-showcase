import { useTranslation } from 'react-i18next'
import type { TierPanelTab } from './use-tier-chat'

interface TierPanelTabsProps {
  tab: TierPanelTab
  unread: number
  unrankedCount: string
  onChange: (tab: TierPanelTab) => void
}

/** 미선정 칸 맨 위 탭 — 아래 연대 탭과 헷갈리지 않게 밑줄 대신 회색 틀이다. */
export function TierPanelTabs({
  tab,
  unread,
  unrankedCount,
  onChange,
}: TierPanelTabsProps) {
  const { t } = useTranslation()
  const tabClass = (isSelected: boolean) =>
    `text-primary flex h-9 flex-1 items-center justify-center gap-1.5 rounded-sm text-base font-bold ${isSelected ? 'bg-surface' : ''}`

  return (
    <div
      role="tablist"
      aria-label={t('tierList.panel.label')}
      className="bg-muted flex shrink-0 gap-1 rounded-md p-1"
    >
      <button
        type="button"
        role="tab"
        aria-selected={tab === 'tray'}
        onClick={() => onChange('tray')}
        className={tabClass(tab === 'tray')}
      >
        {t('tierList.board.unranked')}{' '}
        <span className="text-secondary font-medium">{unrankedCount}</span>
      </button>
      <button
        type="button"
        role="tab"
        aria-selected={tab === 'chat'}
        onClick={() => onChange('chat')}
        className={tabClass(tab === 'chat')}
      >
        {t('tierList.chat.tab')}
        {unread > 0 && (
          <span
            aria-label={t('tierList.chat.unread', { count: unread })}
            className="bg-brand-coral text-surface flex h-5 min-w-5 items-center justify-center rounded-full px-1.5 text-sm"
          >
            {unread > 99 ? '99+' : unread}
          </span>
        )}
      </button>
    </div>
  )
}
