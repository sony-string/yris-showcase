import { useId, useState } from 'react'
import { Dialog } from '@astryxdesign/core'
import { useQueryClient } from '@tanstack/react-query'
import { COWATCH_BOT_ACCOUNT_LIST_KEY } from '@/api/cowatch-bot-accounts'
import {
  COWATCH_BOT_LIST_KEY,
  cowatchBotKey,
  runCowatchBot,
} from '@/api/cowatch-bots'
import type { CowatchBotSummary } from '@/schemas/cowatch-bots'
import { BUTTON, Banner } from '../-cowatch-titles/ui'
import {
  accountName,
  accountWithCode,
  rangeText,
  titleName,
  withObjectParticle,
} from './display'
import { BOT_MESSAGES, runDialogSubtitle, runDialogTitle } from './messages'
import type { BotNotice } from './messages'
import { classifyDialogRunFailure } from './run-errors'

interface RunDialogProps {
  bot: CowatchBotSummary
  /** 창을 닫는다 — `notice`가 있으면 화면 배너로 보인다(409 실행 중·404). */
  onClose: (notice?: BotNotice) => void
}

/**
 * 실행 확인 창(SPEC-FDH-307-admin-fe §2 실행 창 · SPEC-FDH-336-admin-fe §2 실행 창) — 목록 행·상세 머리·
 * 종료 배너의 「실행」이 같은 창을 연다.
 *
 * 입력 칸이 없다 — 실행은 봇의 계정 그대로이고, 토큰은 어드민 서버가 core에서 새로 받는다. 「실행」은
 * `POST …/run` `{}`를 한 번 보낸다. 요청 중에는 버튼을 잠그고 Esc·바깥 누름으로 닫히지 않는다.
 *
 * 끝나면 결과와 관계없이 계정 목록을 무효로 한다(쓰는 봇 칸이 바뀜). 실패는 거절 표대로 창 안 배너를 보이거나
 * 창을 닫는다.
 */
export function RunDialog({ bot, onClose }: RunDialogProps) {
  const queryClient = useQueryClient()
  const headingId = useId()
  const [notice, setNotice] = useState<BotNotice | null>(null)
  const [isSubmitting, setIsSubmitting] = useState(false)

  function refetchBot() {
    void queryClient.invalidateQueries({ queryKey: COWATCH_BOT_LIST_KEY })
    void queryClient.invalidateQueries({ queryKey: cowatchBotKey(bot.botId) })
  }

  async function handleSubmit() {
    if (isSubmitting) return
    setIsSubmitting(true)
    setNotice(null)
    try {
      await runCowatchBot(bot.botId)
      refetchBot()
      onClose()
    } catch (error) {
      const failure = classifyDialogRunFailure(error)
      if (failure.kind === 'close') {
        refetchBot()
        onClose(failure.notice)
        return
      }
      if (failure.refetch) refetchBot()
      setNotice(failure.notice)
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
      width={560}
      padding={6}
      purpose="form"
      aria-labelledby={headingId}
      onOpenChange={(isOpen) => {
        if (!isOpen) close()
      }}
    >
      <div className="flex flex-col gap-[14px]">
        <div className="flex flex-col gap-1">
          <h2 id={headingId} className="text-primary text-[16px] font-bold">
            {runDialogTitle(withObjectParticle(accountName(bot.account)))}
          </h2>
          <p className="text-secondary text-[11px]">
            {runDialogSubtitle(
              accountWithCode(bot.account),
              titleName(bot.title),
              rangeText(bot.range),
            )}
          </p>
        </div>
        <p className="text-primary text-[12px]">{BOT_MESSAGES.runDialogBody}</p>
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
            {BOT_MESSAGES.cancel}
          </button>
          <button
            type="button"
            className={BUTTON.dark}
            disabled={isSubmitting}
            onClick={() => void handleSubmit()}
          >
            {BOT_MESSAGES.run}
          </button>
        </div>
      </div>
    </Dialog>
  )
}
