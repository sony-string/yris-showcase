import { useEffect, useId, useRef } from 'react'
import type { FormEvent } from 'react'
import { Banner } from '@astryxdesign/core'
import type { MemberDetail } from '@/schemas/members'
import { evaluateNicknameForm } from './form-state'
import type { BlockedReason } from './form-state'
import { MEMBER_MESSAGES, codeText, reasonCountText } from './messages'
import { BUTTON, CARD, fieldClass } from './ui'

/** 폼 위 안내 — `reload`가 참이면 「저장」 대신 「다시 불러오기」를 둔다(409·결과 모름). */
export interface FormNotice {
  message: string
  reload: boolean
}

interface NicknameChangePanelProps {
  detail: MemberDetail
  isOpen: boolean
  nickname: string
  reason: string
  notice: FormNotice | null
  /** 닉네임 칸 아래 서버 오류 문구(형식 400). */
  fieldError: string | null
  isSaving: boolean
  isReloading: boolean
  onOpen: () => void
  onCancel: () => void
  onNicknameChange: (value: string) => void
  onReasonChange: (value: string) => void
  onSave: () => void
  onReload: () => void
}

const BLOCKED_MESSAGES: Record<BlockedReason, string> = {
  'same-nickname': MEMBER_MESSAGES.blockedSameNickname,
  'reason-empty': MEMBER_MESSAGES.blockedReasonEmpty,
}

/**
 * 닉네임 바꾸기 카드 — 상세 오른쪽(시안 294.2A·3A~3I · SPEC §2 닉네임 바꾸기 카드·변경 입력).
 *
 * 제목·설명 두 줄은 늘 보이고, 폼은 버튼을 눌러야 버튼 자리에 열린다. 열림 여부와 입력값은 이
 * 카드가 아니라 페이지가 든다 — 상세 영역이 다시 받는 동안 이 카드가 사라졌다 돌아와도 남는다.
 */
export function NicknameChangePanel({
  detail,
  isOpen,
  nickname,
  reason,
  notice,
  fieldError,
  isSaving,
  isReloading,
  onOpen,
  onCancel,
  onNicknameChange,
  onReasonChange,
  onSave,
  onReload,
}: NicknameChangePanelProps) {
  const ids = useId()
  const nicknameRef = useRef<HTMLInputElement>(null)
  const openButtonRef = useRef<HTMLButtonElement>(null)
  // 연 사람·닫은 사람이 누른 자리로 포커스를 옮긴다. 다시 그려질 때마다 옮기지 않게 한 번만 쓴다.
  const pendingFocus = useRef<'nickname' | 'open' | null>(null)

  useEffect(() => {
    if (pendingFocus.current === 'nickname') nicknameRef.current?.focus()
    if (pendingFocus.current === 'open') openButtonRef.current?.focus()
    pendingFocus.current = null
  }, [isOpen])

  const state = evaluateNicknameForm({
    nickname,
    reason,
    currentNickname: detail.nickname,
    isSaving,
  })
  const showsReload = notice?.reload === true

  function handleOpen() {
    pendingFocus.current = 'nickname'
    onOpen()
  }

  function handleCancel() {
    pendingFocus.current = 'open'
    onCancel()
  }

  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!showsReload && state.canSave) onSave()
  }

  const nicknameHintId = `${ids}-nickname-hint`
  const reasonHintId = `${ids}-reason-hint`

  return (
    <section
      aria-label={MEMBER_MESSAGES.changeCard}
      className={`${CARD} gap-4 px-6 py-5`}
    >
      <div className="flex flex-col gap-2.5">
        <h2 className="text-primary text-[15px] font-bold">
          {MEMBER_MESSAGES.changeCard}
        </h2>
        <div className="text-secondary flex flex-col gap-0.5 text-[11px]">
          <p>{MEMBER_MESSAGES.changeDescription}</p>
          <p>{MEMBER_MESSAGES.changeCodeNotice}</p>
        </div>
      </div>

      {!isOpen ? (
        <button
          ref={openButtonRef}
          type="button"
          className={`${BUTTON.outline} w-full`}
          onClick={handleOpen}
        >
          {MEMBER_MESSAGES.changeOpen}
        </button>
      ) : (
        <form onSubmit={handleSubmit} className="flex flex-col gap-4">
          {notice !== null && <Banner status="error" title={notice.message} />}

          <div className="flex flex-col gap-1.5">
            <p
              id={`${ids}-current`}
              className="text-primary text-[11px] font-bold"
            >
              {MEMBER_MESSAGES.currentNickname}
            </p>
            <div
              role="textbox"
              aria-readonly="true"
              aria-labelledby={`${ids}-current`}
              tabIndex={0}
              className="border-border bg-muted/60 text-primary rounded-[10px] border px-3.5 py-[11px] text-[13px] break-all"
            >
              {detail.nickname}{' '}
              <span className="text-secondary/70">
                {codeText(detail.nicknameCode)}
              </span>
            </div>
          </div>

          <div className="flex flex-col gap-1.5">
            <label
              htmlFor={`${ids}-nickname`}
              className="text-primary text-[11px] font-bold"
            >
              {MEMBER_MESSAGES.newNickname}
            </label>
            <input
              ref={nicknameRef}
              id={`${ids}-nickname`}
              type="text"
              autoComplete="off"
              value={nickname}
              disabled={isSaving}
              aria-invalid={fieldError !== null}
              aria-describedby={
                fieldError !== null || state.isSameNickname
                  ? nicknameHintId
                  : undefined
              }
              onChange={(event) => onNicknameChange(event.target.value)}
              className={`${fieldClass(fieldError !== null)} w-full`}
            />
            {(fieldError !== null || state.isSameNickname) && (
              <div id={nicknameHintId} className="flex flex-col gap-0.5">
                {fieldError !== null && (
                  <p className="text-error text-[11px] font-medium">
                    {fieldError}
                  </p>
                )}
                {state.isSameNickname && (
                  <p className="text-secondary text-[11px]">
                    {MEMBER_MESSAGES.sameNicknameHint}
                  </p>
                )}
              </div>
            )}
          </div>

          <div className="flex flex-col gap-1.5">
            <div className="flex items-baseline justify-between gap-2">
              <label
                htmlFor={`${ids}-reason`}
                className="text-primary text-[11px] font-bold"
              >
                {MEMBER_MESSAGES.reason}
              </label>
              <span
                id={`${ids}-reason-count`}
                className={`text-[10px] ${
                  state.isReasonTooLong
                    ? 'text-error font-bold'
                    : 'text-secondary/70'
                }`}
              >
                {reasonCountText(state.reasonLength)}
              </span>
            </div>
            <textarea
              id={`${ids}-reason`}
              rows={3}
              value={reason}
              disabled={isSaving}
              aria-invalid={state.isReasonTooLong}
              aria-describedby={`${reasonHintId} ${ids}-reason-count`}
              onChange={(event) => onReasonChange(event.target.value)}
              className={`${fieldClass(state.isReasonTooLong)} w-full resize-none`}
            />
            <div id={reasonHintId} className="flex flex-col gap-0.5">
              <p className="text-secondary/70 text-[10px]">
                {MEMBER_MESSAGES.reasonHint}
              </p>
              {state.isReasonTooLong && (
                <p className="text-error text-[11px] font-medium">
                  {MEMBER_MESSAGES.reasonTooLong}
                </p>
              )}
            </div>
          </div>

          <div className="flex flex-col items-end gap-2">
            <div className="flex justify-end gap-2">
              <button
                type="button"
                className={BUTTON.outline}
                disabled={isSaving}
                onClick={handleCancel}
              >
                {MEMBER_MESSAGES.cancel}
              </button>
              {showsReload ? (
                <button
                  type="button"
                  className={BUTTON.dark}
                  disabled={isReloading}
                  onClick={onReload}
                >
                  {MEMBER_MESSAGES.reload}
                </button>
              ) : (
                <button
                  type="submit"
                  className={BUTTON.dark}
                  disabled={!state.canSave}
                >
                  {MEMBER_MESSAGES.save}
                </button>
              )}
            </div>
            {/* 꺼진 이유는 맞는 것마다 한 줄씩 — 눌러 보고서야 왜 안 되는지 알게 하지 않는다. */}
            {!showsReload &&
              state.blockedReasons.map((blocked) => (
                <p
                  key={blocked}
                  className="text-secondary/70 text-right text-[10px]"
                >
                  {BLOCKED_MESSAGES[blocked]}
                </p>
              ))}
          </div>
        </form>
      )}
    </section>
  )
}
