import { useEffect, useState, useSyncExternalStore } from 'react'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import { recallQuotaQueryOptions } from '@/api/episode-recall'
import { currentLanguage } from '@/lib/i18n'
import {
  RecallChatController,
  candidateKey,
  type RecallNotice,
} from '@/lib/recall-chat'
import { useAuthStore } from '@/stores/auth-store'
import type { EpisodeRef } from '@/lib/reading-history'
import type { RecallBubble, RecallPoint } from '@/schemas/episode-recall'

/**
 * 회차 추론 대화 — 모달(`EpisodeSelectDialog`)이 들고 있는 **활성 대화**다(SD-5 · §3.1).
 *
 * 폼과 패널을 오가도 모달이 이 훅을 쥐고 있어 같은 대화가 이어진다. 상태 기계는
 * `lib/recall-chat.ts`이고, 이 훅은 React 쪽 배선만 한다 — 패널 표시·세션 확정·AT 교체·
 * 한도 조회·충전 시각을 상태 기계에 알리고, 화면이 쓸 파생값을 만든다.
 */

export type CandidateState = 'default' | 'stale' | 'notReady'

/**
 * 입력창 모양
 * - `open`: 입력·전송 가능
 * - `locked`: 찾는 중·연결 확인 중·후보 확인 중·세션 확인 중 — 잠금
 * - `login`: 비로그인·로그인 풀림 — 「로그인하면 입력할 수 있어요.」
 * - `closed`: 5번째 결과·입력 수 초과 — 입력 닫힘 문구와 [직접 고르기]
 * - `unsupported`: 미지원 작품 — 입력 닫힘, [직접 고르기]
 * - `quota`: 한도 소진 — 막힘, 쓴 글은 그대로
 */
export type RecallInputMode =
  'open' | 'locked' | 'login' | 'closed' | 'unsupported' | 'quota'

export function useRecallChat({
  animeId,
  isPanelVisible,
  onSelect,
}: {
  animeId: number
  isPanelVisible: boolean
  onSelect: (ref: EpisodeRef) => void
}) {
  const queryClient = useQueryClient()
  const [controller] = useState(
    () =>
      new RecallChatController({
        animeId,
        queryClient,
        language: currentLanguage,
        onSelect,
      }),
  )
  const state = useSyncExternalStore(controller.subscribe, controller.getState)
  const accessToken = useAuthStore((store) => store.accessToken)
  const isSessionResolved = useAuthStore((store) => store.isSessionResolved)
  const isLoggedIn = isSessionResolved && accessToken !== null

  // 한도는 로그인 사용자가 패널을 열었을 때만 조회한다(§2.3 1 · §3.3).
  const quotaQuery = useQuery({
    ...recallQuotaQueryOptions(),
    enabled: isPanelVisible && isLoggedIn,
  })

  useEffect(() => {
    controller.setOnSelect(onSelect)
  }, [controller, onSelect])

  // 세션 확인 중에는 로그인·복귀 판정을 미룬다(§2.2 6).
  useEffect(() => {
    if (!isPanelVisible || !isSessionResolved) return
    controller.activate()
    return () => controller.deactivate()
  }, [controller, isPanelVisible, isSessionResolved])

  // AT가 새 값으로 바뀐 직후 계정을 대조한다(§2.9 2). zustand 구독은 `setAccessToken` 안에서
  // 동기로 불려 공용 래퍼의 재시도보다 먼저 요청을 끊는다(§2.9 4).
  useEffect(
    () =>
      useAuthStore.subscribe((next, previous) => {
        if (next.accessToken !== previous.accessToken) {
          controller.handleAccessTokenChange(next.accessToken)
        }
      }),
    [controller],
  )

  // 모달이 닫힌다(언마운트) — 복구 정보가 없는 메모는 지운다(§2.1 6).
  useEffect(() => () => controller.dispose(), [controller])

  const { conversation, phase, notice, draft, notReady } = state
  const quota =
    isLoggedIn && !quotaQuery.isError ? (quotaQuery.data ?? null) : null
  const derivedExhausted =
    quota !== null && quota.remaining === 0 && !conversation.answered
  const effectiveNotice: RecallNotice | null =
    notice ??
    (derivedExhausted && isLoggedIn
      ? { kind: 'quotaExhausted', resetsAt: quota.resetsAt }
      : null)
  const isQuotaBlocked =
    !conversation.answered &&
    (derivedExhausted || notice?.kind === 'quotaExhausted')

  // 충전 시각이 지나면 한도를 다시 조회하고, 남은 대화가 있으면 입력을 연다(§2.3 5).
  const resetsAt =
    isQuotaBlocked && effectiveNotice?.kind === 'quotaExhausted'
      ? (effectiveNotice.resetsAt ?? null)
      : null
  useEffect(() => {
    if (resetsAt === null || !isPanelVisible || !isLoggedIn) return
    let timer: ReturnType<typeof setTimeout>
    let cancelled = false
    const check = async () => {
      try {
        const next = await queryClient.fetchQuery(recallQuotaQueryOptions())
        if (cancelled) return
        if (next.remaining > 0) {
          controller.clearQuotaNotice()
          return
        }
      } catch {
        if (cancelled) return
      }
      // 서버 시계가 조금 늦으면 아직 0일 수 있다 — 1분 뒤 다시 본다.
      timer = setTimeout(() => void check(), 60_000)
    }
    timer = setTimeout(
      () => void check(),
      Math.max(0, Date.parse(resetsAt) - Date.now()),
    )
    return () => {
      cancelled = true
      clearTimeout(timer)
    }
  }, [controller, queryClient, resetsAt, isPanelVisible, isLoggedIn])

  const needsLogin =
    phase === 'loginRequired' || (isSessionResolved && accessToken === null)
  const isSearching = phase === 'searching' && !needsLogin
  const showsPending =
    conversation.pending !== null &&
    (phase === 'searching' || phase === 'loginRequired')
  const bubbles: RecallBubble[] =
    showsPending && conversation.pending
      ? [
          ...conversation.bubbles,
          {
            role: 'user',
            seq: conversation.pending.seq,
            text: conversation.pending.text,
          },
        ]
      : conversation.bubbles
  const lastBot = conversation.bubbles.findLast(
    (bubble) => bubble.role === 'bot',
  )
  const lastResult = conversation.bubbles.findLast(
    (bubble) => bubble.role === 'bot' && 'result' in bubble,
  )
  const turn = lastResult && 'result' in lastResult ? lastResult.result.turn : 0
  const isUnsupported = lastBot !== undefined && 'unsupported' in lastBot
  const isClosed =
    conversation.turnLimited ||
    (lastBot !== undefined && 'result' in lastBot && !lastBot.result.canSubmit)
  const isLocked =
    !isSessionResolved || phase === 'searching' || phase === 'checking'
  // [대화 초기화] 비활성(SD-19) — 시작 전(사용자 말풍선 없음)·보내던 요청이 남음(찾는 중·연결 확인
  // 중·혼잡 재전송 대기·복귀 대기·후보 확인 중)·남은 대화 0(모르면 막지 않음)·미지원 작품.
  // 로그인 안내 중에는 입력·버튼이 모두 막힌다(§2.2 4).
  const hasStarted = conversation.bubbles.some(
    (bubble) => bubble.role === 'user',
  )
  const isInFlight = isLocked || conversation.pending !== null
  const isQuotaZero =
    quota?.remaining === 0 || notice?.kind === 'quotaExhausted'
  const canReset =
    hasStarted && !isInFlight && !isQuotaZero && !isUnsupported && !needsLogin

  const inputMode: RecallInputMode = !isSessionResolved
    ? 'locked'
    : needsLogin
      ? 'login'
      : isUnsupported
        ? 'unsupported'
        : isClosed
          ? 'closed'
          : isQuotaBlocked
            ? 'quota'
            : isLocked
              ? 'locked'
              : 'open'

  function candidateState(seq: number, point: RecallPoint): CandidateState {
    // 누를 수 있는 버튼은 가장 최근 응답의 것뿐이다(§2.5 9). 잠금은 Stale 모양이다(§3.6).
    if (lastBot?.seq !== seq || isLocked || needsLogin) return 'stale'
    return notReady.has(candidateKey(seq, point)) ? 'notReady' : 'default'
  }

  return {
    animeId,
    bubbles,
    // 로그인 안내만 있는 첫 화면에는 첫 안내를 두지 않는다(§2.2 1).
    showsIntro: !(needsLogin && bubbles.length === 0),
    showsLoginPrompt: needsLogin,
    isSearching,
    notice: needsLogin ? null : effectiveNotice,
    // 후보 확인 중에는 알림이 남아도 [다시 보내기]를 잠근다(§2.8 4).
    isResendDisabled: isLocked,
    inputMode,
    draft,
    turn,
    gauge:
      quota === null
        ? null
        : { remaining: quota.remaining, limit: quota.limit },
    candidateState,
    canReset,
    reset: () => controller.resetConversation(),
    setDraft: (next: string) => controller.setDraft(next),
    send: () => controller.send(),
    resend: () => controller.resend(),
    selectCandidate: (seq: number, point: RecallPoint) =>
      void controller.selectCandidate(seq, point),
    enterPanel: () => controller.enterPanel(),
  }
}

export type RecallChat = ReturnType<typeof useRecallChat>
