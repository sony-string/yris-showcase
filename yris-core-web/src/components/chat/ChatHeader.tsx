import type { ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import {
  ArrowLeftIcon,
  ChatCloseIcon,
  HistoryIcon,
  PencilIcon,
  SparkleIcon,
} from '@/components/chat/ChatIcons'
import { useDisplayEpisode } from '@/hooks/use-display-episode'
import type { ChatEpisodeRef } from '@/schemas/chat'

/**
 * 패널 헤더 (Figma `FDH12/PanelHeader` 2461:15 · 대화 목록 화면의 헤더 4058:1243).
 *
 * 턴 화면: 제목 · 실효 기준 배지 · 대화 목록 · 「새 대화」 · 닫기. 대화 목록 화면: 뒤로 · 제목 ·
 * 「새 대화」 · 닫기. 비로그인(`actions`가 없음)이면 닫기만 남는다.
 */
export function ChatHeader({
  view,
  basis,
  actions,
  onBack,
  onClose,
}: {
  view: 'turns' | 'list'
  basis: ChatEpisodeRef
  /** 로그인했을 때만 준다 — 없으면 대화 목록 · 「새 대화」 버튼을 그리지 않는다. */
  actions?: {
    isLocked: boolean
    isNewChatDisabled: boolean
    onOpenList: () => void
    onNewChat: () => void
  }
  onBack: () => void
  onClose: () => void
}) {
  const { t } = useTranslation()
  const toDisplay = useDisplayEpisode()
  const isList = view === 'list'
  return (
    <div
      className={`border-border bg-surface flex h-17 shrink-0 items-center border-b pr-3 ${
        isList ? 'gap-1 pl-2' : 'gap-3 pl-5'
      }`}
    >
      {isList ? (
        <HeaderButton label={t('chat.header.back')} onClick={onBack}>
          <ArrowLeftIcon className="size-5" />
        </HeaderButton>
      ) : (
        <SparkleIcon className="text-primary size-5 shrink-0" />
      )}
      <div className="flex min-w-0 flex-1 items-center gap-2">
        <h2 className="text-primary text-lg leading-6 font-medium whitespace-nowrap">
          {isList ? t('chat.list.title') : t('chat.title')}
        </h2>
        {isList ? null : (
          <span className="bg-body text-secondary rounded-full px-2 py-1 text-sm leading-5 font-medium whitespace-nowrap">
            {t('chat.header.basisBadge', toDisplay(basis))}
          </span>
        )}
      </div>
      <div className="flex shrink-0 items-center">
        {actions && !isList ? (
          <HeaderButton
            label={t('chat.header.list')}
            onClick={actions.onOpenList}
            isDisabled={actions.isLocked}
          >
            <HistoryIcon className="size-5" />
          </HeaderButton>
        ) : null}
        {actions ? (
          <HeaderButton
            label={t('chat.header.newChat')}
            onClick={actions.onNewChat}
            isDisabled={actions.isLocked || actions.isNewChatDisabled}
          >
            <PencilIcon className="size-5" />
          </HeaderButton>
        ) : null}
        <HeaderButton label={t('chat.header.close')} onClick={onClose}>
          <ChatCloseIcon className="text-secondary size-5" />
        </HeaderButton>
      </div>
    </div>
  )
}

/** 헤더의 아이콘 버튼 — 36px 원, 아이콘 20px. 이름은 `aria-label`이 진다. */
function HeaderButton({
  label,
  onClick,
  isDisabled = false,
  children,
}: {
  label: string
  onClick: () => void
  isDisabled?: boolean
  children: ReactNode
}) {
  return (
    <button
      type="button"
      aria-label={label}
      onClick={onClick}
      disabled={isDisabled}
      className="text-primary enabled:hover:bg-overlay-hover flex size-9 shrink-0 items-center justify-center rounded-full disabled:opacity-40"
    >
      {children}
    </button>
  )
}
