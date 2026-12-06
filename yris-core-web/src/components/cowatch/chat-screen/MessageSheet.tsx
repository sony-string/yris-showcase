import { useId, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import type { MessageAction } from '@/components/cowatch/chat/MessageList'
import { LockIcon, type MenuItem } from '@/components/cowatch/chat/ProfileMenu'
import { MessageTime } from '@/lib/cowatch/chat/chat-codec'
import { nickStyle } from '@/lib/cowatch/chat/nick-color'
import { ChatSheet } from './ChatSheet'

const TONE = {
  primary: 'text-primary',
  danger: 'text-brand-coral',
  disabled: 'text-border-strong',
} as const

/**
 * 휴대폰 배치에서 남의 메시지를 길게 눌렀을 때의 시트(SPEC-FDH-344-chat-web §2 「화면 배치」, 시안 Main
 * MessageMenu) — 닉네임·태그·시각·본문 상자 아래 「신고」·「차단」(복사한 메시지 메뉴와 같은 항목)과 「취소」.
 * 항목을 누르면 시트를 닫고 복사한 신고·차단 모달로 이어진다. 모달이 닫히면 그 메시지 줄에 포커스가 돌아간다.
 * 비회원의 잠긴 「차단」은 누르면 시트를 닫지 않고 그 자리에 로그인 안내와 「로그인」을 펼친다(휴대폰에는 올려 볼
 * 마우스가 없다).
 */
export function MessageSheet({
  action,
  onClose,
}: {
  action: MessageAction
  onClose(): void
}) {
  const { t, i18n } = useTranslation()

  return (
    <ChatSheet label={t('cowatch.chat.messageMenu')} onClose={onClose}>
      <div className="flex flex-col gap-2.5 px-1">
        <div className="bg-body flex flex-col gap-0.5 rounded-md px-3 py-2.5">
          <p className="flex items-baseline gap-1.5">
            <b
              className="text-[14.5px] font-bold"
              style={nickStyle(action.label)}
            >
              {action.label}
            </b>
            {action.nicknameCode !== null && (
              <span className="text-secondary text-[11.5px] tabular-nums">
                #{action.nicknameCode}
              </span>
            )}
            <time className="text-secondary ml-auto text-[11px] tabular-nums">
              {MessageTime.hhmm(action.timeMs, i18n.language)}
            </time>
          </p>
          <p className="text-primary text-[14.5px] [overflow-wrap:anywhere]">
            {action.text}
          </p>
        </div>
        <div className="flex flex-col">
          {action.items.map((item, index) => {
            const divider =
              index < action.items.length - 1 ? 'border-border border-b' : ''
            return item.locked ? (
              <LockedSheetItem
                key={item.id}
                item={item}
                locked={item.locked}
                className={divider}
                onClose={onClose}
              />
            ) : (
              <button
                key={item.id}
                type="button"
                disabled={item.tone === 'disabled'}
                onClick={() => {
                  onClose()
                  item.onSelect(action.opener)
                }}
                className={`h-[52px] px-1 text-left text-base font-bold ${TONE[item.tone]} ${divider}`}
              >
                {item.label}
              </button>
            )
          })}
        </div>
        <button
          type="button"
          onClick={onClose}
          className="border-border-strong bg-elevated text-primary h-12 rounded-md border text-[15px] font-bold"
        >
          {t('common.cancel')}
        </button>
      </div>
    </ChatSheet>
  )
}

/** 시트의 잠긴 항목 — 앞에 자물쇠, 누르면 그 아래에 안내와 「로그인」. 「로그인」은 시트를 닫고 로그인 창을 연다. */
function LockedSheetItem({
  item,
  locked,
  className,
  onClose,
}: {
  item: MenuItem
  locked: NonNullable<MenuItem['locked']>
  className: string
  onClose(): void
}) {
  const hintId = useId()
  const [isOpen, setIsOpen] = useState(false)

  return (
    <div className={className}>
      <button
        type="button"
        aria-describedby={hintId}
        aria-expanded={isOpen}
        onClick={() => setIsOpen(true)}
        className="text-secondary flex h-[52px] w-full items-center gap-2 px-1 text-left text-base font-bold"
      >
        <LockIcon className="size-4 shrink-0" />
        {item.label}
      </button>
      <div
        className={
          isOpen
            ? 'bg-body mb-2.5 flex items-center gap-3 rounded-md px-3 py-2.5'
            : 'sr-only'
        }
      >
        <p
          id={hintId}
          className="text-primary min-w-0 flex-1 text-[14px] font-medium break-keep"
        >
          {locked.hint}
        </p>
        {isOpen && (
          <Button
            type="button"
            variant="primary"
            size="sm"
            label={locked.loginLabel}
            className="h-8 shrink-0 rounded-[8px]"
            onClick={() => {
              onClose()
              locked.onLogin()
            }}
          />
        )}
      </div>
    </div>
  )
}
