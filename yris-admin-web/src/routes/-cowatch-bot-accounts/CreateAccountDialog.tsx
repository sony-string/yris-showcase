import { useId, useState } from 'react'
import { Dialog, TextInput } from '@astryxdesign/core'
import { useQueryClient } from '@tanstack/react-query'
import {
  COWATCH_BOT_ACCOUNT_LIST_KEY,
  createCowatchBotAccount,
} from '@/api/cowatch-bot-accounts'
import { BUTTON, Banner } from '../-cowatch-titles/ui'
import { checkNickname } from './display'
import { ACCOUNT_MESSAGES, createFailureNotice } from './messages'
import type { AccountNotice } from './messages'

interface CreateAccountDialogProps {
  onClose: () => void
}

/**
 * 계정 만들기 창(6B, SPEC-FDH-336-admin-fe §2 계정 만들기·§3.3 입력 규칙).
 *
 * - 닉네임은 입력값 그대로 보낸다 — 앞뒤 공백을 다듬지 않고 형식·금칙어 검사도 없다(SD-2). 글자 수는 코드
 *   포인트로 세고 0이거나 50을 넘으면 「만들기」를 끈다.
 * - 요청 중에는 칸·버튼을 잠그고 Esc·바깥 누름으로 닫히지 않는다.
 * - 끝나면 결과와 관계없이 계정 목록을 무효로 한다. 성공이면 창을 닫고, 응답으로 목록을 고치지 않는다 —
 *   다시 받은 목록으로 그린다. 실패면 입력을 두고 창 안 배너를 보인다.
 * - 창을 닫으면 이 컴포넌트가 내려가 입력이 사라진다 — 다시 열면 빈칸이다.
 */
export function CreateAccountDialog({ onClose }: CreateAccountDialogProps) {
  const queryClient = useQueryClient()
  const headingId = useId()
  const [nickname, setNickname] = useState('')
  const [notice, setNotice] = useState<AccountNotice | null>(null)
  const [isSubmitting, setIsSubmitting] = useState(false)

  const check = checkNickname(nickname)

  async function handleSubmit() {
    if (!check.canSubmit || isSubmitting) return
    setIsSubmitting(true)
    setNotice(null)
    try {
      await createCowatchBotAccount(nickname)
      onClose()
    } catch (error) {
      setNotice(createFailureNotice(error))
    } finally {
      setIsSubmitting(false)
      void queryClient.invalidateQueries({
        queryKey: COWATCH_BOT_ACCOUNT_LIST_KEY,
      })
    }
  }

  function close() {
    if (isSubmitting) return
    onClose()
  }

  return (
    <Dialog
      isOpen
      width={480}
      padding={6}
      purpose="form"
      aria-labelledby={headingId}
      onOpenChange={(isOpen) => {
        if (!isOpen) close()
      }}
    >
      <div className="flex flex-col gap-[14px]">
        <h2 id={headingId} className="text-primary text-[16px] font-bold">
          {ACCOUNT_MESSAGES.createTitle}
        </h2>
        <div className="flex flex-col gap-1.5">
          <TextInput
            label={ACCOUNT_MESSAGES.nicknameLabel}
            width="100%"
            value={nickname}
            isDisabled={isSubmitting}
            status={check.tooLong ? { type: 'error' } : undefined}
            onChange={(value) => {
              setNickname(value)
              setNotice(null)
            }}
            onEnter={() => void handleSubmit()}
          />
          <div className="flex items-start justify-between gap-3">
            <p className="text-secondary/70 text-[10px]">
              {ACCOUNT_MESSAGES.nicknameHelp}
            </p>
            <p
              className={`shrink-0 text-[10px] ${
                check.tooLong ? 'text-red-vivid font-bold' : 'text-secondary/70'
              }`}
            >
              {check.counter}
            </p>
          </div>
          {check.tooLong && (
            <p role="alert" className="text-red-vivid text-[11px]">
              {ACCOUNT_MESSAGES.nicknameTooLong}
            </p>
          )}
        </div>
        {notice !== null && (
          <Banner tone="error" title={notice.title} role="alert">
            {notice.body}
          </Banner>
        )}
        <div className="flex flex-wrap items-center justify-end gap-2">
          <button
            type="button"
            className={BUTTON.outline}
            disabled={isSubmitting}
            onClick={close}
          >
            {ACCOUNT_MESSAGES.cancel}
          </button>
          <button
            type="button"
            className={BUTTON.dark}
            disabled={!check.canSubmit || isSubmitting}
            onClick={() => void handleSubmit()}
          >
            {ACCOUNT_MESSAGES.submit}
          </button>
        </div>
      </div>
    </Dialog>
  )
}
