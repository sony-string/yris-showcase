import { useEffect, useId, useRef, useState, type SVGProps } from 'react'
import { useTranslation } from 'react-i18next'
import { nickStyle } from '@/lib/cowatch/chat/nick-color'
import { env } from '@/lib/cowatch/env'

export type MenuItem = {
  id: string
  label: string
  tone: 'primary' | 'danger' | 'disabled'
  onSelect(opener: HTMLElement | null): void
  /**
   * 있으면 잠긴 항목이다(비회원의 「차단」) — 앞에 자물쇠, 올리거나 포커스하면 `hint`, 누르면 그 자리에
   * `hint`와 「로그인」 말풍선. `onSelect`는 부르지 않는다.
   */
  locked?: { hint: string; loginLabel: string; onLogin(): void }
}

/** 웹: 휴대폰 시트(`chat-screen/MessageSheet`)가 같은 자물쇠를 쓰려고 내보낸다(확장은 이 파일 안에서만 쓴다). */
export function LockIcon(props: SVGProps<SVGSVGElement>) {
  return (
    <svg
      viewBox="0 0 24 24"
      fill="none"
      xmlns="http://www.w3.org/2000/svg"
      aria-hidden
      stroke="currentColor"
      strokeWidth={2}
      strokeLinecap="round"
      strokeLinejoin="round"
      {...props}
    >
      <rect x="5" y="11" width="14" height="9" rx="2" />
      <path d="M8 11V8a4 4 0 0 1 8 0v3" />
    </svg>
  )
}

/**
 * 잠긴 항목 — 메뉴를 닫지 않는다. 안내는 늘 `aria-describedby`로 잇고, 올리거나 포커스하면 항목 위에 메뉴
 * 폭만 한 말풍선으로 보인다(메뉴 밖으로 나가지 않아 패널 가장자리 · 목록 스크롤 상자에 잘리지 않는다).
 * 누르면(Enter·Space 포함) 항목 아래에 안내를 이름으로 단 묶음(`group`)을 펼치고(`aria-controls`) 그 안의
 * 「로그인」 메뉴 항목으로 포커스를 옮긴다. 「로그인」은 메뉴를 닫고 로그인 흐름을 연다.
 */
function LockedItem({
  item,
  locked,
  onClose,
}: {
  item: MenuItem
  locked: NonNullable<MenuItem['locked']>
  onClose(): void
}) {
  const hintId = useId()
  const groupId = useId()
  const groupLabelId = useId()
  const loginRef = useRef<HTMLButtonElement>(null)
  const [isHinting, setIsHinting] = useState(false)
  const [isOpen, setIsOpen] = useState(false)
  const showsTooltip = isHinting && !isOpen
  useEffect(() => {
    if (isOpen) loginRef.current?.focus()
  }, [isOpen])
  return (
    <div className="relative">
      <button
        type="button"
        role="menuitem"
        aria-describedby={hintId}
        aria-expanded={isOpen}
        aria-controls={isOpen ? groupId : undefined}
        onMouseEnter={() => setIsHinting(true)}
        onMouseLeave={() => setIsHinting(false)}
        onFocus={() => setIsHinting(true)}
        onBlur={() => setIsHinting(false)}
        onClick={() => setIsOpen(true)}
        className="text-secondary hover:bg-hover flex w-full items-center gap-1.5 rounded-[8px] px-2.5 py-2 text-left text-[13.5px] leading-[20.25px] font-medium focus-visible:outline-none"
      >
        <LockIcon className="size-3.5 shrink-0" />
        {item.label}
      </button>
      <span
        id={hintId}
        role="tooltip"
        className={
          showsTooltip
            ? 'bg-elevated border-border-elevated text-primary absolute inset-x-0 bottom-full z-20 mb-1 rounded-[8px] border px-2.5 py-1.5 text-[12.5px] leading-[18px] font-medium break-keep shadow-[0_6px_12px_rgba(0,0,0,0.12)]'
            : 'sr-only'
        }
      >
        {locked.hint}
      </span>
      {isOpen && (
        <div
          id={groupId}
          role="group"
          aria-labelledby={groupLabelId}
          className="bg-body mx-1 mt-0.5 mb-1 flex flex-col gap-2 rounded-[10px] p-2.5"
        >
          <p
            id={groupLabelId}
            className="text-primary text-[12.5px] leading-[18px] font-medium break-keep"
          >
            {locked.hint}
          </p>
          <button
            ref={loginRef}
            type="button"
            role="menuitem"
            onClick={() => {
              onClose()
              locked.onLogin()
            }}
            className="bg-accent-bg text-on-accent flex h-7 items-center justify-center rounded-[8px] px-3 text-[13px] leading-[16px] font-medium focus-visible:outline-2 focus-visible:outline-offset-2"
          >
            {locked.loginLabel}
          </button>
        </div>
      )}
    </div>
  )
}

/** 메뉴 항목 줄 — 누르면 메뉴를 닫고 고른 일을 한다. 잠긴 항목은 `LockedItem`이 그린다. */
export function Items({
  items,
  opener,
  onClose,
}: {
  items: MenuItem[]
  opener: { current: HTMLButtonElement | null }
  onClose(): void
}) {
  const tone = {
    primary: 'text-primary hover:bg-hover',
    danger: 'text-brand-coral hover:bg-hover',
    disabled: 'text-border-strong cursor-default',
  }
  return items.map((item) =>
    item.locked ? (
      <LockedItem
        key={item.id}
        item={item}
        locked={item.locked}
        onClose={onClose}
      />
    ) : (
      <button
        key={item.id}
        type="button"
        role="menuitem"
        disabled={item.tone === 'disabled'}
        onClick={() => {
          onClose()
          item.onSelect(opener.current)
        }}
        className={`flex w-full items-center rounded-[8px] px-2.5 py-2 text-left text-[13.5px] leading-[20.25px] font-medium focus-visible:outline-none ${tone[item.tone]}`}
      >
        {item.label}
      </button>
    ),
  )
}

/**
 * 프로필 메뉴 속(Figma `FDH239/ProfileMenu`) — 머리(닉네임·코드), 「프로필」(자리만 — 눌러도 메뉴만 닫힌다)과
 * 받은 항목, `hostItems`가 있으면 끝에 「방장」 묶음. 채팅 닉네임 메뉴와 시청자 목록 줄 메뉴가 같이 쓴다.
 * 「프로필」은 `env.profileMenuEnabled`가 켜졌을 때만 보인다 — 프로필 화면이 생길 때까지 꺼 둔다.
 */
export function ProfileMenuContent({
  label,
  nicknameCode,
  items,
  hostItems,
  opener,
  onClose,
}: {
  label: string
  nicknameCode: string | null
  items: MenuItem[]
  hostItems: MenuItem[]
  opener: { current: HTMLButtonElement | null }
  onClose(): void
}) {
  const { t } = useTranslation()
  return (
    <>
      <div className="border-border flex max-w-[230px] flex-wrap items-baseline gap-x-1.5 border-b px-2.5 pt-1.5 pb-2.5 leading-[1.3]">
        <span
          style={nickStyle(label)}
          className="max-w-[117px] text-[14px] font-bold break-all"
        >
          {label}
        </span>
        {nicknameCode && (
          <span className="text-secondary text-[11.5px] font-medium tabular-nums">
            #{nicknameCode}
          </span>
        )}
      </div>
      <div className="pt-1">
        <Items
          items={[
            ...(env.profileMenuEnabled
              ? [
                  {
                    id: 'profile',
                    label: t('panel.chat.menu.profile'),
                    tone: 'primary' as const,
                    onSelect: () => undefined,
                  },
                ]
              : []),
            ...items,
          ]}
          opener={opener}
          onClose={onClose}
        />
      </div>
      {hostItems.length > 0 && (
        <div className="border-border mt-1 border-t pt-1">
          <div className="text-secondary px-2.5 pt-1 pb-0.5 text-[11px] font-medium tracking-[0.06em]">
            {t('panel.chat.kick.hostGroup')}
          </div>
          <Items items={hostItems} opener={opener} onClose={onClose} />
        </div>
      )}
    </>
  )
}
