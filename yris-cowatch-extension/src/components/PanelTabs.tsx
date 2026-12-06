import type { ReactNode } from 'react'
import { useTranslation } from 'react-i18next'

export type PanelTab = 'chat' | 'chatbot'

/**
 * 방 화면(P01) 머리줄 바로 아래의 「채팅」 · 「챗봇」 탭 줄(SPEC-ext-chatbot-tab §2 「탭 줄」 · §3.4).
 *
 * 「챗봇」은 쓸 수 없는 방에서도 숨기지 않는다 — 흐리게 두고 눌러도 아무 일도 하지 않으며, 이유를
 * 툴팁으로 보인다(PRD-ext-chatbot SD-2). `disabled`가 아니라 `aria-disabled`라 포커스와 툴팁이 남는다.
 * 어느 탭을 골랐는지와 챗봇을 쓸 수 있는지는 부르는 쪽(`PanelBody`)이 준다. 탭의 본문
 * (`role="tabpanel"`)도 부르는 쪽이 그리고, id `panel-tab-<탭>` · `panel-tab-body-<탭>`으로 서로 잇는다.
 */
export function PanelTabs({
  selected,
  chatbot,
  onSelect,
}: {
  selected: PanelTab
  chatbot: { enabled: true } | { enabled: false; reason: string }
  onSelect(tab: PanelTab): void
}) {
  const { t } = useTranslation()
  return (
    <div
      role="tablist"
      className="bg-surface border-border flex h-9 shrink-0 border-b"
    >
      <Tab
        tab="chat"
        selected={selected === 'chat'}
        onClick={() => onSelect('chat')}
      >
        {t('panel.tabs.chat')}
      </Tab>
      <Tab
        tab="chatbot"
        selected={selected === 'chatbot'}
        disabledReason={chatbot.enabled ? undefined : chatbot.reason}
        onClick={() => onSelect('chatbot')}
      >
        {t('panel.tabs.chatbot')}
      </Tab>
    </div>
  )
}

function Tab({
  tab,
  selected,
  disabledReason,
  onClick,
  children,
}: {
  tab: PanelTab
  selected: boolean
  /** 있으면 비활성이다 — 이 문구가 툴팁이 된다. */
  disabledReason?: string
  onClick: () => void
  children: ReactNode
}) {
  const disabled = disabledReason !== undefined
  return (
    <button
      type="button"
      role="tab"
      id={`panel-tab-${tab}`}
      aria-controls={`panel-tab-body-${tab}`}
      aria-selected={selected}
      aria-disabled={disabled || undefined}
      title={disabledReason}
      onClick={disabled ? undefined : onClick}
      // 고른 탭의 2px 선은 탭 줄의 아래 경계선 위에 겹친다(`-mb-px`).
      className={`-mb-px flex-1 border-b-2 text-[13.5px] font-bold tracking-[-0.135px] ${
        selected
          ? 'border-primary text-primary'
          : 'text-secondary border-transparent'
      } ${disabled ? 'cursor-not-allowed opacity-40' : 'hover:text-primary'}`}
    >
      {children}
    </button>
  )
}
