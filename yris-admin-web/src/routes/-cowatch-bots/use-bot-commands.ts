import { useCallback, useState } from 'react'
import { useQueryClient } from '@tanstack/react-query'
import { useNavigate } from '@tanstack/react-router'
import { COWATCH_BOT_ACCOUNT_LIST_KEY } from '@/api/cowatch-bot-accounts'
import {
  COWATCH_BOT_LIST_KEY,
  cowatchBotKey,
  deleteCowatchBot,
  stopCowatchBot,
} from '@/api/cowatch-bots'
import { useConfirm } from '@/components/confirm/use-confirm'
import type { CowatchBotSummary } from '@/schemas/cowatch-bots'
import { accountName, episodeCode, withObjectParticle } from './display'
import {
  BOT_MESSAGES,
  classifyCommandFailure,
  deleteConfirmTitle,
  stopConfirmRoomLine,
  stopConfirmTitle,
} from './messages'
import type { BotNotice } from './messages'

/** 화면 배너 — 실패는 빨강, 실행 창이 닫히며 남긴 안내도 같은 자리다. */
export interface ScreenNotice extends BotNotice {
  tone: 'error' | 'warn'
}

/**
 * 중지·지우기와 무효화(SPEC-FDH-307-admin-fe §2 실행·중지 버튼·지우기, §3.7 명령 실패 표).
 *
 * - 중지는 307.5A 확인 창(`useConfirm`)을 거친다. 취소면 요청을 보내지 않는다. 요청 중에는 그 봇의
 *   「중지」만 잠근다.
 * - 지우기는 위험 표시 확인 창을 거친다. 성공하면 그 봇의 상세·기록 캐시를 지우고 목록을 무효로 하고
 *   목록으로 간다.
 * - 명령 응답 본문은 그리지 않는다 — 성공·실패 모두 다시 받은 조회로 그린다.
 * - 중지·지우기가 끝나면 결과와 관계없이 계정 목록도 무효로 한다 — 계정의 쓰는 봇 칸이 바뀐다
 *   (SPEC-FDH-336-admin-fe §2 계정 목록 받기).
 * - 화면 배너는 다음 명령 때 지운다.
 */
export function useBotCommands() {
  const confirm = useConfirm()
  const queryClient = useQueryClient()
  const navigate = useNavigate()
  const [stopping, setStopping] = useState<ReadonlySet<string>>(new Set())
  const [isDeleting, setIsDeleting] = useState(false)
  const [notice, setNotice] = useState<ScreenNotice | null>(null)

  const refetch = useCallback(
    (botId: string) => {
      void queryClient.invalidateQueries({ queryKey: COWATCH_BOT_LIST_KEY })
      void queryClient.invalidateQueries({ queryKey: cowatchBotKey(botId) })
    },
    [queryClient],
  )

  const invalidateAccounts = useCallback(() => {
    void queryClient.invalidateQueries({
      queryKey: COWATCH_BOT_ACCOUNT_LIST_KEY,
    })
  }, [queryClient])

  const stop = useCallback(
    async (bot: CowatchBotSummary): Promise<void> => {
      setNotice(null)
      const confirmed = await confirm({
        title: stopConfirmTitle(withObjectParticle(accountName(bot.account))),
        description: stopDescription(bot),
        cancelLabel: BOT_MESSAGES.cancel,
        confirmLabel: BOT_MESSAGES.stop,
      })
      if (!confirmed) return
      setStopping((current) => new Set(current).add(bot.botId))
      try {
        await stopCowatchBot(bot.botId)
        refetch(bot.botId)
      } catch (error) {
        const failure = classifyCommandFailure(error, 'stop')
        if (failure.place === 'banner') {
          setNotice({ tone: 'error', title: failure.text })
          if (failure.refetch) refetch(bot.botId)
        }
      } finally {
        setStopping((current) => {
          const next = new Set(current)
          next.delete(bot.botId)
          return next
        })
        invalidateAccounts()
      }
    },
    [confirm, refetch, invalidateAccounts],
  )

  const remove = useCallback(
    async (bot: CowatchBotSummary): Promise<void> => {
      setNotice(null)
      const confirmed = await confirm({
        title: deleteConfirmTitle(withObjectParticle(accountName(bot.account))),
        description: BOT_MESSAGES.deleteConfirmBody,
        cancelLabel: BOT_MESSAGES.cancel,
        confirmLabel: BOT_MESSAGES.deleteConfirmLabel,
        destructive: true,
      })
      if (!confirmed) return
      setIsDeleting(true)
      try {
        await deleteCowatchBot(bot.botId)
        queryClient.removeQueries({ queryKey: cowatchBotKey(bot.botId) })
        void queryClient.invalidateQueries({ queryKey: COWATCH_BOT_LIST_KEY })
        await navigate({ to: '/cowatch/bots' })
      } catch (error) {
        const failure = classifyCommandFailure(error, 'delete')
        if (failure.place === 'banner') {
          setNotice({ tone: 'error', title: failure.text })
          if (failure.refetch) refetch(bot.botId)
        }
      } finally {
        setIsDeleting(false)
        invalidateAccounts()
      }
    },
    [confirm, navigate, queryClient, refetch, invalidateAccounts],
  )

  return {
    stop,
    remove,
    isStopping: (botId: string) => stopping.has(botId),
    isDeleting,
    notice,
    setNotice,
  }
}

/** 5A 본문 — 운영 중이고 진행이 있으면 지금 방 작은 줄을 붙인다. */
function stopDescription(bot: CowatchBotSummary): string {
  const progress = bot.run.status === 'RUNNING' ? bot.run.progress : null
  if (progress === null) return BOT_MESSAGES.stopConfirmBody
  // 확인 창 규약(ARCH-FDH-131 §6 ④)에 줄을 나눌 칸이 없어 본문 끝에 이어 붙인다.
  return `${BOT_MESSAGES.stopConfirmBody} ${stopConfirmRoomLine(
    progress.roomTitle,
    episodeCode(progress.episode),
    progress.viewerCount,
  )}`
}
