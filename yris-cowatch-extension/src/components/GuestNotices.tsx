import { useId, useState, type SVGProps } from 'react'
import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import { Icon } from '@astryxdesign/core/Icon'
import { openWebRoomLogin } from '@/lib/handoff/web-lobby'

/** 카드 왼쪽의 사람(로그인하면 원하는 닉네임으로) — core-web 채팅 화면 `PersonIcon`과 같은 선. */
function PersonIcon(props: SVGProps<SVGSVGElement>) {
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
      <circle cx="12" cy="8" r="4" />
      <path d="M4 20.5c1.4-3.6 4.4-5.5 8-5.5s6.6 1.9 8 5.5" />
    </svg>
  )
}

/**
 * 비회원 안내 카드 — 방 화면 「채팅」 탭 본문 맨 위(웹 채팅 화면의 카드와 같은 모양·문구). 「로그인」은 보던
 * 방의 웹 페이지를 로그인 창과 함께 새 탭으로 연다. 로그인하면 계정 신호로 사라진다.
 *
 * X는 들어와 있는 동안만 숨긴다(화면 상태) — 방 화면은 방마다 새로 그려지므로 다른 방에 갔다 오거나 패널을
 * 다시 열면 다시 보인다.
 */
export function GuestBand({
  roomId,
  hidden = false,
}: {
  roomId: string
  /** 곧 끝남 안내가 떠 있는 동안 — 숨기기만 하고 X로 닫은 기억은 둔다. */
  hidden?: boolean
}) {
  const { t } = useTranslation()
  const messageId = useId()
  const [isDismissed, setIsDismissed] = useState(false)

  if (isDismissed || hidden) return null
  return (
    // 여백 칸도 채팅 목록과 같은 바탕이다 — 패널 바탕이 비쳐 회색 띠처럼 보이지 않게.
    <div className="bg-surface shrink-0 px-3 pt-2">
      <div
        role="note"
        className="bg-brand-violet/10 dark:bg-brand-violet/18 flex items-center gap-2 rounded-[12px] px-3 py-2.5"
      >
        <PersonIcon className="text-brand-violet size-4 shrink-0" />
        <p
          id={messageId}
          className="text-primary min-w-0 flex-1 text-[13px] font-medium text-balance break-keep"
        >
          {t('panel.guest.band')}
        </p>
        <Button
          type="button"
          variant="primary"
          size="sm"
          label={t('panel.guest.login')}
          aria-describedby={messageId}
          className="h-7 shrink-0 rounded-[8px]"
          onClick={() => openWebRoomLogin(roomId)}
        />
        <button
          type="button"
          aria-label={t('panel.guest.dismiss')}
          className="text-secondary hover:text-primary flex size-6 shrink-0 items-center justify-center rounded-md"
          onClick={(event) => {
            // 닫으면 그 자리가 사라진다 — 포커스를 채팅 입력창(잠겨 있으면 「채팅」 탭)으로 옮긴다.
            const next =
              event.currentTarget
                .closest('[role="tabpanel"]')
                ?.querySelector<HTMLElement>('input:not([disabled])') ??
              document.getElementById('panel-tab-chat')
            setIsDismissed(true)
            next?.focus()
          }}
        >
          <Icon icon="close" size="sm" />
        </button>
      </div>
    </div>
  )
}

/** 곧 끝남 안내의 시계. */
function ClockIcon(props: SVGProps<SVGSVGElement>) {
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
      <circle cx="12" cy="12" r="9" />
      <path d="M12 7v5l3 2" />
    </svg>
  )
}

/**
 * 곧 끝남 안내(비회원) — 확장으로 보는 회원이 모두 나가 방이 곧 끝나는 동안 「채팅」 탭 맨 위에 둔다. 비회원
 * 안내 카드 자리(카드는 그동안 숨는다)이고 X로 닫지 않는다. 「로그인」은 카드의 「로그인」과 같은 흐름이다 — 웹에서
 * 로그인해 그 방에 다시 참여하면 회원이 들어와 방이 이어진다.
 */
export function GuestClosingNotice({ roomId }: { roomId: string }) {
  const { t } = useTranslation()
  const titleId = useId()
  return (
    <div className="bg-surface shrink-0 px-3 pt-2">
      <div
        role="status"
        aria-labelledby={titleId}
        className="bg-brand-coral-soft flex items-center gap-2 rounded-[12px] px-3 py-2.5"
      >
        <ClockIcon className="text-brand-coral size-4 shrink-0" />
        <div className="min-w-0 flex-1 break-keep">
          <p
            id={titleId}
            className="text-primary text-[13px] leading-[18px] font-bold text-balance"
          >
            {t('panel.guest.closing.title')}
          </p>
          <p className="text-secondary text-[12.5px] leading-[18px] font-medium text-balance">
            {t('panel.guest.closing.body')}
          </p>
        </div>
        <Button
          type="button"
          variant="primary"
          size="sm"
          label={t('panel.guest.login')}
          aria-describedby={titleId}
          className="h-7 shrink-0 rounded-[8px]"
          onClick={() => openWebRoomLogin(roomId)}
        />
      </div>
    </div>
  )
}
