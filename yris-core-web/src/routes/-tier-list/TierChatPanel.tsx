import { useEffect, useRef, useState, type FormEvent } from 'react'
import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import { IconButton } from '@astryxdesign/core/IconButton'
import { ReportChatDialog } from './CommentDialogs'
import { MoreIcon } from './TierListIcons'
import type { TierChat, TierChatMessage } from './use-tier-chat'

const TEXT_MAX_LENGTH = 200

interface TierChatRowProps {
  message: TierChatMessage
  isMenuOpen: boolean
  onToggleMenu: () => void
  onReport: () => void
  onBlock: () => void
}

/** 메시지 한 줄 — ⋯를 누르면 그 줄 아래에 신고·차단이 펼쳐진다(겹쳐 뜨면 목록 스크롤에 잘린다). */
function TierChatRow({
  message,
  isMenuOpen,
  onToggleMenu,
  onReport,
  onBlock,
}: TierChatRowProps) {
  const { t } = useTranslation()
  const name = message.by ?? t('tierList.board.someone')
  return (
    <li className="flex flex-col">
      <div className="flex items-start gap-1">
        <p className="text-primary min-w-0 flex-1 py-1 text-base wrap-anywhere">
          <b
            className={`mr-1.5 font-bold ${message.isMine ? 'text-brand-coral' : ''}`}
          >
            {name}
          </b>
          {message.text}
        </p>
        {!message.isMine && (
          <IconButton
            label={t('tierList.chat.menu', { name })}
            aria-expanded={isMenuOpen}
            variant="ghost"
            size="sm"
            icon={<MoreIcon className="size-4" />}
            onClick={onToggleMenu}
          />
        )}
      </div>
      {isMenuOpen && (
        <div className="flex gap-2 pt-0.5 pb-2">
          <Button
            size="sm"
            label={t('tierList.chat.report')}
            onClick={onReport}
          />
          <Button
            size="sm"
            label={t('tierList.chat.block')}
            onClick={onBlock}
          />
        </div>
      )}
    </li>
  )
}

interface TierChatPanelProps {
  boardId: string
  chat: TierChat
  displayName: string | null
  isConnected: boolean
  isPhone: boolean
  onSend: (text: string, nonce: string) => boolean
  onFocusChange: (isFocused: boolean) => void
}

/** 티어표 실시간 채팅 — 지난 대화는 불러오지 않는다. 새 글이 오면 맨 아래에 머문다(뒤집힌 스크롤 칸). */
export function TierChatPanel({
  boardId,
  chat,
  displayName,
  isConnected,
  isPhone,
  onSend,
  onFocusChange,
}: TierChatPanelProps) {
  const { t } = useTranslation()
  const [draft, setDraft] = useState('')
  const [menuId, setMenuId] = useState<string | null>(null)
  const [reporting, setReporting] = useState<TierChatMessage | null>(null)
  const inputRef = useRef<HTMLInputElement>(null)

  // PC는 칸이 화면보다 아래까지 내려갈 수 있다 — 초점을 주면 입력칸까지 스크롤된다. 휴대폰은 키보드가 칸을 가려 주지 않는다.
  useEffect(() => {
    if (!isPhone) inputRef.current?.focus()
  }, [isPhone])

  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const text = draft.trim()
    if (text !== '' && chat.send(text, onSend)) setDraft('')
  }

  return (
    <div className="flex min-h-0 flex-1 flex-col gap-2">
      <div className="flex min-h-0 flex-1 flex-col-reverse overflow-y-auto">
        <div>
          <p className="text-secondary pb-2 text-sm">
            {t('tierList.chat.notice')}
          </p>
          <ol
            aria-label={t('tierList.chat.label')}
            aria-live="polite"
            data-clarity-mask="true"
            className="flex flex-col gap-0.5"
          >
            {chat.messages.map((message) => (
              <TierChatRow
                key={message.id}
                message={message}
                isMenuOpen={menuId === message.id}
                onToggleMenu={() =>
                  setMenuId(menuId === message.id ? null : message.id)
                }
                onReport={() => {
                  setMenuId(null)
                  setReporting(message)
                }}
                onBlock={() => {
                  setMenuId(null)
                  chat.block(message.sender)
                }}
              />
            ))}
          </ol>
        </div>
      </div>
      {chat.blockedCount > 0 && (
        <div className="text-secondary flex items-center justify-between gap-2 text-sm">
          <span>
            {t('tierList.chat.blocked', { count: chat.blockedCount })}
          </span>
          <button
            type="button"
            onClick={chat.unblockAll}
            className="text-primary shrink-0 underline"
          >
            {t('tierList.chat.unblockAll')}
          </button>
        </div>
      )}
      {chat.error !== null && (
        <p role="alert" className="text-error text-sm">
          {t(`tierList.chat.${chat.error}`)}
        </p>
      )}
      <form onSubmit={handleSubmit} className="flex shrink-0 gap-2">
        <label className="border-border-strong bg-surface flex h-10 min-w-0 flex-1 items-center rounded-md border px-3">
          <span className="sr-only">{t('tierList.chat.input')}</span>
          <input
            ref={inputRef}
            type="text"
            enterKeyHint="send"
            autoComplete="off"
            maxLength={TEXT_MAX_LENGTH}
            value={draft}
            disabled={!isConnected}
            onChange={(event) => setDraft(event.target.value)}
            onFocus={() => onFocusChange(true)}
            onBlur={() => onFocusChange(false)}
            // 한글을 조합하는 중의 Enter는 조합을 끝낼 뿐이다 — 보내면 끝 글자가 한 번 더 간다.
            onKeyDown={(event) => {
              if (event.key === 'Enter' && event.nativeEvent.isComposing) {
                event.preventDefault()
              }
            }}
            placeholder={
              isConnected
                ? t('tierList.chat.placeholder', {
                    name: displayName ?? t('tierList.board.someone'),
                  })
                : t('tierList.board.reconnecting')
            }
            className="text-primary placeholder:text-secondary min-w-0 flex-1 bg-transparent text-base outline-none"
          />
        </label>
        <Button
          type="submit"
          size="lg"
          variant="primary"
          label={t('tierList.chat.send')}
          isDisabled={!isConnected}
          // 누를 때 초점을 뺏지 않는다 — 휴대폰 키보드가 내려갔다 올라오며 칸이 출렁인다.
          onMouseDown={(event) => event.preventDefault()}
        />
      </form>
      {reporting !== null && (
        <ReportChatDialog
          boardId={boardId}
          message={reporting}
          isSheet={isPhone}
          onClose={() => setReporting(null)}
        />
      )}
    </div>
  )
}
