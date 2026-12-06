import { useEffect, useRef } from 'react'
import { useTranslation } from 'react-i18next'
import { ChatDialog, WarnLine } from '@/components/cowatch/chat/ChatDialog'

export type KickTarget = {
  userId: string
  nickname: string | null
  nicknameCode: string | null
}

/**
 * 채팅 닉네임에서 고른 사람의 내보내기 확인(PRD-FDH-253 US-3 수용기준 2). 생김새는 FDH-234 Figma
 * P28 「내보내기 확인」(카드 320 · 제목 16 Bold · 본문 13 · 버튼 44)이고, 실패 문구는 P28e와 같은 말을
 * 채팅 모달의 경고 줄(`FDH243/WarnLine`)로 보인다. 보내는 중엔 버튼을 잠그고 Esc·딤으로 닫히지 않는다.
 */
export function KickConfirmModal({
  target,
  phase,
  onConfirm,
  onClose,
}: {
  target: KickTarget
  phase: 'confirm' | 'kicking' | 'failed'
  onConfirm(): void
  onClose(): void
}) {
  const { t } = useTranslation()
  const cancel = useRef<HTMLButtonElement>(null)
  const kicking = phase === 'kicking'
  const name = target.nickname
    ? `${target.nickname}${target.nicknameCode ? `#${target.nicknameCode}` : ''}`
    : t('panel.chat.unknown')
  const close = () => {
    if (!kicking) onClose()
  }

  useEffect(() => cancel.current?.focus(), [])

  return (
    <ChatDialog
      label={t('panel.chat.kick.label')}
      narrow
      closeOnBackdrop
      onClose={close}
    >
      <h2 className="text-primary text-[16px] leading-[24px] font-bold break-all">
        {t('panel.chat.kick.title', { name })}
      </h2>
      <p className="text-secondary text-[13px] leading-[19.5px] font-medium">
        {t('panel.chat.kick.body')}
      </p>
      {phase === 'failed' && (
        <div className="mt-2.5">
          <WarnLine>{t('panel.chat.kick.failed')}</WarnLine>
        </div>
      )}
      <div className="mt-4 flex justify-end gap-2">
        <button
          ref={cancel}
          type="button"
          disabled={kicking}
          onClick={close}
          className="border-border text-primary bg-elevated flex h-11 items-center justify-center rounded-[12px] border px-4 text-[17px] font-medium disabled:opacity-35"
        >
          {t('panel.chat.kick.cancel')}
        </button>
        <button
          type="button"
          disabled={kicking}
          onClick={onConfirm}
          className="bg-accent-bg text-on-accent flex h-11 items-center justify-center rounded-[12px] px-4 text-[17px] font-medium disabled:opacity-35"
        >
          {t('panel.chat.kick.confirm')}
        </button>
      </div>
    </ChatDialog>
  )
}
