import { useEffect, useRef } from 'react'
import { useTranslation } from 'react-i18next'
import {
  ChatDialog,
  DialogButton,
  DialogHeader,
  WarnLine,
} from '@/components/cowatch/chat/ChatDialog'
import checkIcon from '@/components/cowatch/chat/check.svg'
import radioOn from '@/components/cowatch/chat/radio-on.svg'
import { MessageTime } from '@/lib/cowatch/chat/chat-codec'
import { nickStyle } from '@/lib/cowatch/chat/nick-color'
import {
  REPORT_REASONS,
  type ModalView,
  type ReportReason,
} from '@/lib/cowatch/chat/report'

const MAX_OTHER = 200

/**
 * 메시지 신고 모달(SPEC-FDH-239-report-ui · Figma `FDH239/ReportModal` Pick · PickOther · Done ·
 * DoneNoBlock + `FDH243/WarnLine`). 상태는 `ReportModalState`가 정하고 여기는 `view`만 그린다. 딤을
 * 눌러도 닫지 않는다 — 흐르는 채팅 옆에서 잘못 눌러 입력을 잃지 않게.
 */
export function ReportModal({
  view,
  canSubmit,
  otherCount,
  onPick,
  onTypeOther,
  onSubmit,
  onBlock,
  onClose,
}: {
  view: ModalView
  canSubmit: boolean
  otherCount: number
  onPick(reason: ReportReason): void
  onTypeOther(text: string): void
  onSubmit(): void
  onBlock(): void
  onClose(): void
}) {
  const { t, i18n } = useTranslation()
  const { target } = view
  const firstReason = useRef<HTMLInputElement>(null)

  // 열리면 첫 사유에 포커스(§2) — 모달 틀의 showModal()이 먼저 돈 뒤다(자식 효과가 먼저 실행된다).
  useEffect(() => firstReason.current?.focus(), [])
  const nickname = target.nickname ?? t('panel.chat.unknown')

  return (
    <ChatDialog
      label={t('panel.chat.report.title')}
      top="6vh"
      closeOnBackdrop={false}
      onClose={onClose}
    >
      {view.step === 'done' ? (
        <>
          <div className="flex flex-col items-center gap-3 pt-1.5 pb-1">
            <span className="bg-body flex size-11 items-center justify-center rounded-full">
              <img src={checkIcon} alt="" className="size-[22px] dark:invert" />
            </span>
            <p className="text-primary text-[16px] leading-[24px] font-bold">
              {t('panel.chat.report.done')}
            </p>
          </div>
          {view.block === 'none' ? (
            <div className="flex justify-end">
              <DialogButton primary onClick={onClose}>
                {t('panel.chat.report.close')}
              </DialogButton>
            </div>
          ) : (
            <div className="border-border flex flex-col gap-1 border-t pt-3.5">
              <p className="text-primary text-[14px] leading-[21px] font-bold">
                {target.nickname
                  ? t('panel.chat.report.blockAsk', { nickname })
                  : t('panel.chat.report.blockAskNoName')}
              </p>
              <p className="text-secondary text-[12.5px] leading-[18.125px] font-medium">
                {t('panel.chat.report.blockBody')}
              </p>
              {view.block === 'block-failed' && (
                <div className="pt-2">
                  <WarnLine>{t('panel.chat.block.failed')}</WarnLine>
                </div>
              )}
              {view.block === 'block-full' && (
                <div className="pt-2">
                  <WarnLine>{t('panel.chat.block.full')}</WarnLine>
                </div>
              )}
              <div className="flex justify-end gap-2 pt-2">
                <DialogButton
                  primary={view.block === 'block-full'}
                  onClick={onClose}
                >
                  {t('panel.chat.report.close')}
                </DialogButton>
                {view.block !== 'block-full' && (
                  <DialogButton
                    primary
                    disabled={view.block === 'blocking'}
                    onClick={onBlock}
                  >
                    {view.block === 'blocking'
                      ? t('panel.chat.report.blocking')
                      : t('panel.chat.block.confirm')}
                  </DialogButton>
                )}
              </div>
            </div>
          )}
        </>
      ) : (
        <>
          <DialogHeader
            title={t('panel.chat.report.title')}
            closeLabel={t('panel.chat.report.close')}
            onClose={onClose}
          />
          <div className="bg-body flex flex-col gap-0.5 rounded-[10px] px-3 py-2.5">
            <div className="flex items-baseline justify-between gap-2">
              <span className="flex min-w-0 items-baseline gap-1.5">
                <span
                  style={nickStyle(nickname)}
                  className="truncate text-[13.5px] leading-[20.25px] font-bold"
                >
                  {nickname}
                </span>
                {target.nicknameCode && (
                  <span className="text-secondary text-[11.5px] leading-[17.25px] font-medium tabular-nums">
                    #{target.nicknameCode}
                  </span>
                )}
              </span>
              <time className="text-border-strong shrink-0 text-[11px] leading-[16.5px] font-medium tabular-nums">
                {MessageTime.hhmm(target.serverTimeMs, i18n.language)}
              </time>
            </div>
            <p className="text-primary text-[13.5px] leading-[20.25px] font-medium [overflow-wrap:anywhere]">
              {target.text}
            </p>
          </div>
          <fieldset className="flex flex-col gap-0.5">
            <legend className="text-secondary px-0.5 pb-1 text-[12px] leading-[18px] font-medium tracking-[0.36px]">
              {t('panel.chat.report.reasonTitle')}
            </legend>
            {REPORT_REASONS.map((reason, index) => {
              const checked = view.reason === reason
              return (
                <label
                  key={reason}
                  className="hover:bg-hover flex cursor-pointer items-center gap-2.5 rounded-[9px] px-2.5 py-2"
                >
                  <input
                    type="radio"
                    name="report-reason"
                    value={reason}
                    checked={checked}
                    ref={index === 0 ? firstReason : undefined}
                    disabled={view.step === 'submitting'}
                    onChange={() => onPick(reason)}
                    className="peer sr-only"
                  />
                  {checked ? (
                    <img
                      src={radioOn}
                      alt=""
                      className="size-4 shrink-0 dark:invert"
                    />
                  ) : (
                    <span className="border-border-strong size-4 shrink-0 rounded-full border-[1.5px]" />
                  )}
                  <span
                    className={`text-primary text-[14px] leading-[21px] peer-focus-visible:underline ${checked ? 'font-bold' : 'font-medium'}`}
                  >
                    {t(`panel.chat.report.reason.${reason}`)}
                  </span>
                </label>
              )
            })}
            {view.reason === 'OTHER' && (
              <div className="flex flex-col items-end gap-1 pt-0.5 pl-[26px]">
                <textarea
                  value={view.otherText}
                  onChange={(event) => onTypeOther(event.target.value)}
                  aria-label={t('panel.chat.report.otherPlaceholder')}
                  placeholder={t('panel.chat.report.otherPlaceholder')}
                  disabled={view.step === 'submitting'}
                  className="bg-surface border-border-strong text-primary placeholder:text-secondary min-h-16 w-full resize-none rounded-[10px] border px-2.5 py-2 text-[13.5px] leading-[20.25px] font-medium outline-none"
                />
                <span
                  className={`text-[11px] leading-[16.5px] font-medium tabular-nums ${otherCount > MAX_OTHER ? 'text-brand-coral' : 'text-secondary'}`}
                >
                  {otherCount}/{MAX_OTHER}
                </span>
              </div>
            )}
          </fieldset>
          <p className="text-secondary text-[12px] leading-[17.4px] font-medium">
            {t('panel.chat.report.warning')}
          </p>
          {view.step === 'failed' && (
            <WarnLine>{t('panel.chat.report.failed')}</WarnLine>
          )}
          <div className="flex justify-end gap-2">
            <DialogButton onClick={onClose}>
              {t('panel.chat.report.cancel')}
            </DialogButton>
            <DialogButton primary disabled={!canSubmit} onClick={onSubmit}>
              {view.step === 'submitting'
                ? t('panel.chat.report.submitting')
                : t('panel.chat.report.submit')}
            </DialogButton>
          </div>
        </>
      )}
    </ChatDialog>
  )
}
