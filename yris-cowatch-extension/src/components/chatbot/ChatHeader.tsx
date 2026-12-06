import type { ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import {
  ArrowLeftIcon,
  HistoryIcon,
  PencilIcon,
  SparkleIcon,
} from '@/components/chatbot/ChatIcons'
import { useDisplayEpisode } from '@/lib/chatbot/display-episode'
import type { ChatEpisodeRef } from '@/schemas/chatbot'

/**
 * 패널 헤더 (Figma `FDH12/PanelHeader` 2461:15 · 대화 목록 화면의 헤더 4058:1243).
 *
 * 턴 화면: 제목 · 실효 기준 배지 · 대화 목록 · 「새 대화」. 대화 목록 화면: 뒤로 · 제목 · 「새 대화」.
 * 닫기 버튼은 없다 — 익스텐션에서는 방 화면의 탭이 챗봇을 여닫는다(SPEC-ext-chatbot-tab §2).
 */
export function ChatHeader({
  animeId,
  view,
  basis,
  actions,
  onBack,
}: {
  /** 배지의 회차를 표시 번호로 적을 회차 목록의 작품(FDH-371). */
  animeId: number
  view: 'turns' | 'list'
  basis: ChatEpisodeRef
  /** 없으면 대화 목록 · 「새 대화」 버튼을 그리지 않는다. */
  actions?: {
    isLocked: boolean
    isNewChatDisabled: boolean
    onOpenList: () => void
    onNewChat: () => void
  }
  onBack: () => void
}) {
  const { t } = useTranslation()
  const toDisplay = useDisplayEpisode(animeId)
  const isList = view === 'list'
  return (
    <div
      className={`border-border bg-surface flex h-17 shrink-0 items-center border-b pr-3 ${
        isList ? 'gap-1 pl-2' : 'gap-3 pl-5'
      }`}
    >
      {isList ? (
        <HeaderButton label={t('chatbot.header.back')} onClick={onBack}>
          <ArrowLeftIcon className="size-5" />
        </HeaderButton>
      ) : (
        <SparkleIcon className="text-primary size-5 shrink-0" />
      )}
      <div className="flex min-w-0 flex-1 items-center gap-2">
        <h2 className="text-primary text-lg leading-6 font-medium whitespace-nowrap">
          {isList ? t('chatbot.list.title') : t('chatbot.title')}
        </h2>
        {isList ? null : (
          // `min-w-0 truncate`는 익스텐션에서 더했다 — 패널이 좁으면(320px · 영어) 배지가 버튼을 덮는다.
          <span className="bg-body text-secondary min-w-0 truncate rounded-full px-2 py-1 text-sm leading-5 font-medium whitespace-nowrap">
            {t('chatbot.header.basisBadge', toDisplay(basis))}
          </span>
        )}
      </div>
      <div className="flex shrink-0 items-center">
        {actions && !isList ? (
          <HeaderButton
            label={t('chatbot.header.list')}
            onClick={actions.onOpenList}
            isDisabled={actions.isLocked}
          >
            <HistoryIcon className="size-5" />
          </HeaderButton>
        ) : null}
        {actions ? (
          <HeaderButton
            label={t('chatbot.header.newChat')}
            onClick={actions.onNewChat}
            isDisabled={actions.isLocked || actions.isNewChatDisabled}
          >
            <PencilIcon className="size-5" />
          </HeaderButton>
        ) : null}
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
