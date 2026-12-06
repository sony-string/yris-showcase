import { useEffect, useRef } from 'react'
import { Trans, useTranslation } from 'react-i18next'
import {
  ChatDialog,
  DialogButton,
  DialogHeader,
  WarnLine,
} from '@/components/cowatch/chat/ChatDialog'
import { nickStyle } from '@/lib/cowatch/chat/nick-color'

export type BlockTarget = {
  userId: string
  nickname: string | null
  nicknameCode: string | null
}

/**
 * 사용자 차단 확인 모달(SPEC-FDH-243-block-ui §2 「확인 모달」 · Figma `FDH243/BlockModal` Confirm ·
 * Failed · Full). 첫 포커스는 「취소」, 딤을 눌러도 닫힌다. 성공하면 부른 쪽이 닫는다(완료 안내 없음).
 */
export function BlockConfirmModal({
  target,
  phase,
  onConfirm,
  onClose,
}: {
  target: BlockTarget
  phase: 'confirm' | 'blocking' | 'failed' | 'full'
  onConfirm(): void
  onClose(): void
}) {
  const { t } = useTranslation()
  const cancel = useRef<HTMLButtonElement>(null)
  const nickname = target.nickname ?? t('panel.chat.unknown')

  useEffect(() => cancel.current?.focus(), [])

  return (
    <ChatDialog
      label={t('panel.chat.block.title')}
      top="34px"
      closeOnBackdrop
      onClose={onClose}
    >
      <DialogHeader
        title={t('panel.chat.block.title')}
        closeLabel={t('panel.chat.block.close')}
        onClose={onClose}
      />
      <div className="bg-body flex flex-col rounded-[10px] px-3 py-2.5">
        <span
          style={nickStyle(nickname)}
          className="text-[15px] leading-[18.75px] font-bold"
        >
          {nickname}
        </span>
        {target.nickname && target.nicknameCode && (
          <span className="text-secondary text-[11.5px] leading-[14.375px] font-medium tabular-nums">
            #{target.nicknameCode}
          </span>
        )}
      </div>
      {phase === 'full' ? (
        <WarnLine>{t('panel.chat.block.full')}</WarnLine>
      ) : (
        <>
          <p className="text-primary text-[13.5px] leading-[20.925px] font-medium">
            {/* 닉네임은 문구에 끼우지 않고 요소로 넣는다 — 닉네임 속 `<`가 태그로 읽히지 않게. */}
            <Trans
              i18nKey="panel.chat.block.body"
              components={{ nick: <b className="font-bold">{nickname}</b> }}
            />
          </p>
          {phase === 'failed' && (
            <WarnLine>{t('panel.chat.block.failed')}</WarnLine>
          )}
        </>
      )}
      <div className="flex justify-end gap-2">
        {phase === 'full' ? (
          <DialogButton primary onClick={onClose}>
            {t('panel.chat.block.close')}
          </DialogButton>
        ) : (
          <>
            <button
              ref={cancel}
              type="button"
              onClick={onClose}
              className="border-border-strong text-primary flex h-9 items-center justify-center rounded-[10px] border px-4 text-[13.5px] leading-[20.25px] font-bold"
            >
              {t('panel.chat.block.cancel')}
            </button>
            <DialogButton
              primary
              disabled={phase === 'blocking'}
              onClick={onConfirm}
            >
              {t('panel.chat.block.confirm')}
            </DialogButton>
          </>
        )}
      </div>
    </ChatDialog>
  )
}
