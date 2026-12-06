import { useId, useRef, useState } from 'react'
import { useRouterState } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import { Icon } from '@astryxdesign/core/Icon'
import { useCowatchIdentity } from '@/hooks/use-cowatch-identity'
import { usePhoneLayout } from '@/hooks/use-phone-layout'
import { useRoomState } from '@/lib/cowatch/room/room-state'
import { useAuthModalStore } from '@/stores/auth-modal-store'
import { useChatScreen } from './chat-screen-context'
import { promptChatLogin } from './chat-login'
import { PersonIcon } from './icons'

/**
 * 비회원 안내 카드 — 비회원으로 들어온 채팅 화면의 채팅 목록 맨 위에 둔다(확장 채팅의 카드와 같은 모양·문구).
 * 「로그인」은 로그인 창을 띄우고, 로그인하면 클릭 없이 다시 참여해 지금 채팅 화면으로 돌아온다(`promptChatLogin`).
 * X는 지금 보고 있는 채팅 화면에서만 숨긴다 — 기억하지 않아 방에 다시 들어오거나 새로고침하면 다시 보인다. 회원이면
 * 그리지 않는다.
 *
 * 띄운 창(`isPopout`)에도 둔다. 거기서 「로그인」을 누르면 원래 탭을 앞으로 가져와 그 탭에 로그인 창을 띄우고, 창이 떠
 * 있는 동안 카드는 「원래 탭에서 로그인해 주세요」로 바뀐다(「로그인」 없이). 로그인 없이 창을 닫으면 원래 문구로
 * 돌아온다. 로그인은 원래 탭을 떠나는 이동이라 그때 띄운 창은 닫힌다.
 *
 * X를 누르면 사라지는 자리 대신 채팅 입력창으로 포커스를 옮긴다(입력이 잠겼으면 입력 줄의 ⋯ 방 메뉴). 휴대폰
 * 배치는 입력창에 포커스를 주면 키보드가 올라오므로 ⋯ 방 메뉴로 옮긴다.
 *
 * 회원 없는 방이라 곧 끝나는 동안(방 상태의 `closingAt`)은 카드 대신 그 안내 한 줄을 둔다(`ClosingNotice`). 마감
 * 시각이 걷히면 카드가 돌아온다(X로 닫았던 카드는 그대로 닫혀 있다).
 */
export function GuestBand({ isPopout }: { isPopout: boolean }) {
  const { t } = useTranslation()
  const identity = useCowatchIdentity()
  const { roomId } = useChatScreen()
  const roomState = useRoomState(roomId)
  const here = useRouterState({ select: (state) => state.location.href })
  const messageId = useId()
  const isPhone = usePhoneLayout()
  const cardRef = useRef<HTMLDivElement>(null)
  const [isDismissed, setIsDismissed] = useState(false)
  const isLoginOpen = useAuthModalStore((state) => state.isManuallyOpened)
  const isWaitingLogin = isPopout && isLoginOpen
  const isClosing = roomState?.closingAt != null && roomState.ended !== true

  function handleDismiss() {
    // 카드와 입력 줄은 같은 채팅 화면 열 안에 있다 — 사라지기 전에 옮길 자리를 찾는다.
    const composer = cardRef.current?.parentElement?.querySelector(
      '[data-chat-composer]',
    )
    const input = isPhone
      ? null
      : composer?.querySelector<HTMLInputElement>('input:not(:disabled)')
    const next =
      input ??
      composer?.querySelector<HTMLButtonElement>('button:not(:disabled)')
    setIsDismissed(true)
    next?.focus()
  }

  if (identity !== 'guest') return null
  if (isClosing) return <ClosingNotice />
  if (isDismissed) return null
  return (
    <div ref={cardRef} className="shrink-0 px-3 pt-2">
      <div className="bg-brand-violet/10 dark:bg-brand-violet/18 flex items-center gap-2 rounded-[12px] px-3 py-2.5">
        <PersonIcon className="text-brand-violet size-4 shrink-0" />
        <p
          id={messageId}
          aria-live="polite"
          className="text-primary min-w-0 flex-1 text-[13px] font-medium text-balance break-keep"
        >
          {t(
            isWaitingLogin
              ? 'cowatch.guest.band.loginInOriginalTab'
              : 'cowatch.guest.band.message',
          )}
        </p>
        {!isWaitingLogin && (
          <Button
            type="button"
            variant="primary"
            size="sm"
            label={t('cowatch.guest.band.login')}
            aria-describedby={messageId}
            className="h-7 shrink-0 rounded-[8px]"
            onClick={() => promptChatLogin(roomId, here)}
          />
        )}
        <button
          type="button"
          aria-label={t('cowatch.guest.band.dismiss')}
          className="text-secondary hover:text-primary flex size-6 shrink-0 items-center justify-center rounded-md"
          onClick={handleDismiss}
        >
          <Icon icon="close" size="sm" />
        </button>
      </div>
    </div>
  )
}

/**
 * 회원 없는 방의 곧 끝남 안내 — 확장으로 보는 회원이 모두 나가 서버가 빈 방 기한을 건 동안 비회원에게 보인다.
 * 로그인 줄·버튼은 두지 않는다 — 웹 채팅 연결은 회원이어도 방을 살리지 못해 로그인해도 방이 이어지지 않는다.
 */
function ClosingNotice() {
  const { t } = useTranslation()

  return (
    <div className="shrink-0 px-3 pt-2">
      <p
        role="status"
        className="bg-warning/10 text-primary flex items-center gap-2 rounded-[12px] px-3 py-2.5 text-[13px] font-medium break-keep"
      >
        <Icon icon="info" size="sm" color="warning" />
        {t('cowatch.guest.closingSoon')}
      </p>
    </div>
  )
}
