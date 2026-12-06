import type { KeyboardEvent } from 'react'
import { ACTIVITY_MESSAGES } from './messages'

export type ActivitySubTab = 'commands' | 'transitions' | 'reveals'

export const ACTIVITY_SUB_TABS: { value: ActivitySubTab; label: string }[] = [
  { value: 'commands', label: ACTIVITY_MESSAGES.commandsTab },
  { value: 'transitions', label: ACTIVITY_MESSAGES.transitionsTab },
  { value: 'reveals', label: ACTIVITY_MESSAGES.revealsTab },
]

export function activityTabId(tab: ActivitySubTab) {
  return `activity-tab-${tab}`
}

export function activityPanelId(tab: ActivitySubTab) {
  return `activity-panel-${tab}`
}

interface ActivitySubTabsProps {
  selected: ActivitySubTab
  onSelect: (tab: ActivitySubTab) => void
  /** 탭 이름 옆 건수. 아직 조회되지 않은 축은 `null`이라 숫자 자리를 비워 둔다. */
  counts: Record<ActivitySubTab, number | null>
}

/**
 * 서브 탭 셸 — 세 목록은 한 번에 하나만 보인다(SD-1). 선택은 화면 상태이고 주소를 바꾸지 않는다(SD-6).
 *
 * 상태 전이 슬라이스(FDH-211)가 그대로 재사용한다 — 건수와 선택만 props로 받고 목록을 모른다.
 */
export function ActivitySubTabs({
  selected,
  onSelect,
  counts,
}: ActivitySubTabsProps) {
  function handleKeyDown(event: KeyboardEvent<HTMLButtonElement>) {
    if (event.key !== 'ArrowLeft' && event.key !== 'ArrowRight') return
    const index = ACTIVITY_SUB_TABS.findIndex((tab) => tab.value === selected)
    const step = event.key === 'ArrowRight' ? 1 : -1
    const next =
      ACTIVITY_SUB_TABS[
        (index + step + ACTIVITY_SUB_TABS.length) % ACTIVITY_SUB_TABS.length
      ]
    event.preventDefault()
    onSelect(next.value)
    document.getElementById(activityTabId(next.value))?.focus()
  }

  return (
    <div
      role="tablist"
      aria-label={ACTIVITY_MESSAGES.subTabList}
      className="border-border flex gap-1 border-b"
    >
      {ACTIVITY_SUB_TABS.map((tab) => {
        const isSelected = tab.value === selected
        const count = counts[tab.value]
        return (
          <button
            key={tab.value}
            id={activityTabId(tab.value)}
            type="button"
            role="tab"
            aria-selected={isSelected}
            aria-controls={activityPanelId(tab.value)}
            tabIndex={isSelected ? 0 : -1}
            className={`-mb-px flex items-center gap-2 border-b-2 px-[14px] py-[10px] text-[13px] ${
              isSelected
                ? 'border-accent text-primary font-bold'
                : 'text-secondary border-transparent'
            }`}
            onClick={() => onSelect(tab.value)}
            onKeyDown={handleKeyDown}
          >
            {tab.label}
            {count !== null && ' '}
            {count !== null && (
              <span className="bg-muted text-secondary rounded-full px-[8px] py-[1px] text-[11px]">
                {count}
              </span>
            )}
          </button>
        )
      })}
    </div>
  )
}
