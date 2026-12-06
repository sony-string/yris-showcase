import { useCallback, useEffect, useRef, useState } from 'react'
import { useQueryClient } from '@tanstack/react-query'
import { reconnectChatTurn, sendChatMessage } from '@/api/chat'
import { track } from '@/lib/analytics'
import { isApiError, type ApiError } from '@/lib/api-client'
import { currentLanguage } from '@/lib/i18n'
import { readNdjson } from '@/lib/ndjson'
import { reportChatStreamAnomaly } from '@/lib/observability'
import {
  parseChatStreamEvent,
  type ChatEpisodeRef,
  type ChatEvidenceItem,
  type ChatStreamEvent,
  type ChatUsage,
  type ChatVisitorUsage,
} from '@/schemas/chat'
import { ERROR_TYPES } from '@/schemas/problem-detail'
import type { EffectiveBasis } from '@/components/chat/chat-rules'
import { REFUSED_SCOPE } from '@/components/chat/chat-turn-view'

/**
 * 질문 한 건의 전송 상태 (SPEC-FDH-12-fe-panel §5 · ARCH-FDH-12 §5.1 FE 문단).
 *
 * ```
 * sending → waiting(start 받음) → streaming(첫 delta) → done
 *      ↘ (HTTP 오류 · 재시도 소진) unsent → (다시 보내기) sending
 *                                         streaming → reconnecting → streaming | (포기) 대화 로딩
 *                                         waiting | streaming → aborted(error 이벤트)
 * ```
 *
 * 스트림은 TanStack Query를 거치지 않는다 — 턴이 끝나면 그 대화의 로딩 쿼리와 대화 목록 쿼리를
 * 무효화해 저장된 턴으로 바꿔 그린다. 패널을 닫아도 스트림을 끊지 않는다(이 훅을 쥔 컴포넌트가
 * 살아 있는 동안). 서버는 클라이언트가 떠나도 끝까지 생성하므로, 끊고 나가는 것은 연결뿐이다.
 */

export type ChatTurnPhase =
  | 'sending'
  | 'waiting'
  | 'streaming'
  | 'reconnecting'
  | 'done'
  | 'aborted'
  | 'unsent'

export interface LiveTurn {
  /** 멱등 키 — 재전송 · 「다시 보내기」는 같은 값, 「다시 질문」은 새 값이다. */
  requestId: string
  question: string
  conversationId: string | null
  turnId: number | null
  /** 받은 마지막 `seq` — 재연결의 `after`이고, 이 값 이하의 이벤트는 버린다. */
  lastSeq: number
  text: string
  /** 마지막으로 붙인 문장이 시작하는 자리 — 도착 중인 문장을 흐리게 그린다. */
  tailStart: number
  evidence: ChatEvidenceItem[]
  /** 안내 줄의 기준 — 보낸 `basis`에서 시작해 `usage.answerBasis`로 바뀐다. */
  answerBasis: ChatEpisodeRef
  result: string | null
  /** 서버에서 순서를 기다리는 중이다(`progress`의 `state`가 `queued`) — 진행 표시의 문구만 바꾼다. */
  queued: boolean
  phase: ChatTurnPhase
}

/** 스트림을 열기 전에 거절된 사유 — 질문 말풍선을 걷고 질문을 입력 중인 질문으로 되돌린다. */
export type ChatRejection =
  | 'busy'
  | 'generic'
  | 'exhausted'
  | 'unauthenticated'
  | 'visitorLimit'
  | 'visitorUnidentified'

interface ChatTurnHandlers {
  /** `start`를 받았다 — 대화 id를 기억한다(새 대화의 id가 여기서 처음 온다). */
  onStart: (conversationId: string) => void
  /** 회원은 남은 비율 · 만료 시각, 방문자는 `{canAsk}`다. */
  onUsage: (usage: ChatUsage | ChatVisitorUsage) => void
  onRejected: (reason: ChatRejection, question: string) => void
}

/** 재시도 · 재연결 간격(ms) — 횟수는 이 배열의 길이다. 무작위 지터를 더한다. */
const BACKOFF_MS = [1000, 2000, 4000]
const JITTER_MS = 500
/** 이 시간 동안 줄이 하나도 없으면 연결이 죽은 것으로 본다 — 서버는 이벤트가 없어도 10초마다 진행 신호를 보낸다. */
const IDLE_MS = 30_000
/** `start`를 받기 전에 끊겼을 때 같은 `requestId`로 다시 보내는 횟수. */
const RESEND_MAX = 2

const BUSY_PHASES: readonly ChatTurnPhase[] = [
  'sending',
  'waiting',
  'streaming',
  'reconnecting',
]

function backoff(attempt: number): Promise<void> {
  const base = BACKOFF_MS[Math.min(attempt, BACKOFF_MS.length - 1)] ?? 0
  return new Promise((resolve) => {
    setTimeout(resolve, base + Math.random() * JITTER_MS)
  })
}

/** 실행 한 번의 취소 손잡이 — 「새 대화」 · 대화 전환 · 언마운트가 진행 중인 실행을 멈춘다. */
interface Run {
  cancelled: boolean
  controller: AbortController | null
}

interface TurnContext {
  animeId: number
  run: Run
  live: LiveTurn
  basis: EffectiveBasis
  publish: () => void
  drop: () => void
  handlers: () => ChatTurnHandlers
  invalidate: (conversationId: string) => Promise<void>
}

function trackAnswerFail(
  context: TurnContext,
  reason: 'aborted' | 'unsent' | 'refused',
): void {
  track('chat_answer_fail', {
    chat_type: 'guide',
    anime_id: context.animeId,
    fail_reason: reason,
  })
}

/** 이벤트 하나를 진행 중인 턴에 반영한다. 종료 이벤트(`done` · `error`)면 true. */
function applyEvent(context: TurnContext, event: ChatStreamEvent): boolean {
  const { live } = context
  if (event.event === 'start') {
    live.conversationId = event.conversationId
    live.turnId = event.turnId
    // 서버가 질문을 받은 순간 — 재연결·새로고침 뒤 다시 붙을 때도 `start`가 오므로 보내는 중일 때만 센다.
    if (live.phase === 'sending') {
      live.phase = 'waiting'
      track('chat_send', { chat_type: 'guide', anime_id: context.animeId })
    }
    context.handlers().onStart(event.conversationId)
    context.publish()
    return false
  }
  if (event.event === 'progress') {
    // `seq`가 없다 — 받은 마지막 `seq`를 건드리지 않는다.
    const queued = event.state === 'queued'
    if (queued !== live.queued) {
      live.queued = queued
      context.publish()
    }
    return false
  }
  // 재연결 · 재전송으로 다시 받은 이벤트는 버린다 — 문장이 두 번 붙지 않는다.
  if (event.seq <= live.lastSeq) return false
  live.lastSeq = event.seq
  live.queued = false

  if (event.event === 'delta') {
    live.tailStart = live.text.length
    live.text += event.text
    live.phase = 'streaming'
  } else if (event.event === 'evidence') {
    live.evidence = event.items
  } else if (event.event === 'usage') {
    if (event.canAsk !== undefined) {
      // 방문자 턴 — 입력 가능 여부만 온다(게이지 · 기준 회차 갱신 없음).
      context.handlers().onUsage({ canAsk: event.canAsk })
    } else if (event.remainingRatio !== undefined) {
      context.handlers().onUsage({
        remainingRatio: event.remainingRatio,
        resetAt: event.resetAt ?? null,
      })
    }
    if (event.answerBasis) live.answerBasis = event.answerBasis
  } else if (event.event === 'done') {
    live.phase = 'done'
    live.result = event.result
    if (event.result === REFUSED_SCOPE) trackAnswerFail(context, 'refused')
  } else {
    live.phase = 'aborted'
    live.result = 'aborted'
    trackAnswerFail(context, 'aborted')
  }
  context.publish()
  return event.event === 'done' || event.event === 'error'
}

/**
 * 연결 한 번 — 요청을 열고 닫힐 때까지 줄을 읽는다.
 *
 * - `'ended'` — 종료 이벤트를 받았다.
 * - `'closed'` — 종료 이벤트 없이 닫혔거나, 읽다가 끊겼거나, 30초 동안 줄이 하나도 없었다.
 * - `ApiError` — 스트림이 열리기 전의 실패(4xx · 5xx · 네트워크).
 */
async function connect(
  context: TurnContext,
  open: (signal: AbortSignal) => Promise<Response>,
): Promise<'ended' | 'closed' | ApiError> {
  const controller = new AbortController()
  context.run.controller = controller
  let idleTimer = setTimeout(() => controller.abort(), IDLE_MS)
  const touch = () => {
    clearTimeout(idleTimer)
    idleTimer = setTimeout(() => controller.abort(), IDLE_MS)
  }
  try {
    const response = await open(controller.signal)
    touch()
    const lines = readNdjson(
      response,
      () => reportChatStreamAnomaly('invalid-json'),
      controller.signal,
    )
    for await (const line of lines) {
      touch()
      if (context.run.cancelled) return 'closed'
      const event = parseChatStreamEvent(line, () =>
        reportChatStreamAnomaly('schema-mismatch'),
      )
      if (event !== null && applyEvent(context, event)) return 'ended'
    }
    return 'closed'
  } catch (error) {
    return isApiError(error) ? error : 'closed'
  } finally {
    clearTimeout(idleTimer)
  }
}

/** 턴이 끝났다(`done` · `error`) — 저장된 턴과 목록의 마지막 시각이 바뀌었으니 다시 읽게 한다. */
function settle(context: TurnContext): void {
  if (context.live.conversationId !== null) {
    void context.invalidate(context.live.conversationId)
  }
}

/** 스트림이 열리기 전의 실패를 가른다 — 거절(말풍선을 걷는다)이거나 못 보냄(말풍선을 남긴다)이다. */
function fail(context: TurnContext, error: ApiError): void {
  const { live } = context
  const handlers = context.handlers()
  let rejection: ChatRejection | null = null
  if (error.status === 409 && error.type === ERROR_TYPES.conversationBusy) {
    rejection = 'busy'
  } else if (error.status === 422) {
    rejection = 'generic'
  } else if (
    error.status === 429 &&
    error.type === ERROR_TYPES.quotaExhausted
  ) {
    handlers.onUsage({
      remainingRatio: 0,
      resetAt: error.problem.resetAt ?? null,
    })
    rejection = 'exhausted'
    track('chat_quota_exhausted', { chat_type: 'guide' })
  } else if (
    error.status === 429 &&
    error.type === ERROR_TYPES.visitorLimitReached
  ) {
    handlers.onUsage({ canAsk: false })
    rejection = 'visitorLimit'
  } else if (
    error.status === 400 &&
    error.type === ERROR_TYPES.visitorUnidentified
  ) {
    rejection = 'visitorUnidentified'
  } else if (error.status === 401) {
    // 갱신 1회 뒤에도 401 — 래퍼가 이미 비로그인으로 확정했다. 패널이 방문자로 다시 읽는다.
    rejection = 'unauthenticated'
  }
  if (rejection === null) {
    live.phase = 'unsent'
    trackAnswerFail(context, 'unsent')
    context.publish()
    return
  }
  context.drop()
  handlers.onRejected(rejection, live.question)
}

/**
 * 받은 마지막 `seq`로 재연결한다 — 최대 3번. 다 써도 종료 이벤트를 못 받으면 대화를 다시 로딩해
 * 그 턴의 저장된 상태로 표시한다(진행 중 표시를 걷는다).
 */
async function reconnect(
  context: TurnContext,
  waitFirst: boolean,
): Promise<void> {
  const { live, run } = context
  const { conversationId, turnId } = live
  if (conversationId === null || turnId === null) return
  live.phase = 'reconnecting'
  context.publish()
  for (let attempt = 0; attempt < BACKOFF_MS.length; attempt += 1) {
    if (waitFirst || attempt > 0) {
      await backoff(waitFirst ? attempt : attempt - 1)
      if (run.cancelled) return
    }
    const outcome = await connect(context, (signal) =>
      reconnectChatTurn(conversationId, turnId, live.lastSeq, signal),
    )
    if (run.cancelled) return
    if (outcome === 'ended') {
      settle(context)
      return
    }
  }
  await context.invalidate(conversationId)
  if (!run.cancelled) context.drop()
}

/** 질문을 보낸다 — `server-busy`와 `start` 전 끊김은 같은 `requestId`로 다시 보낸다. */
async function transmit(context: TurnContext): Promise<void> {
  const { live, run, basis } = context
  let busyRetries = 0
  let resends = 0
  for (;;) {
    const outcome = await connect(context, (signal) =>
      sendChatMessage(
        live.conversationId === null
          ? { animeId: context.animeId }
          : { conversationId: live.conversationId },
        {
          question: live.question,
          lang: currentLanguage(),
          basis,
          requestId: live.requestId,
        },
        signal,
      ),
    )
    if (run.cancelled) return
    if (outcome === 'ended') {
      settle(context)
      return
    }
    if (isApiError(outcome)) {
      const isServerBusy =
        outcome.status === 503 && outcome.type === ERROR_TYPES.serverBusy
      if (isServerBusy && busyRetries < BACKOFF_MS.length) {
        await backoff(busyRetries)
        busyRetries += 1
      } else if (outcome.status === 0 && resends < RESEND_MAX) {
        await backoff(resends)
        resends += 1
      } else {
        fail(context, outcome)
        return
      }
    } else if (live.turnId !== null) {
      // `start`는 받았는데 종료 이벤트 없이 닫혔다 — 턴은 서버에서 계속 돈다.
      await reconnect(context, true)
      return
    } else if (resends < RESEND_MAX) {
      await backoff(resends)
      resends += 1
    } else {
      live.phase = 'unsent'
      trackAnswerFail(context, 'unsent')
      context.publish()
      return
    }
    if (run.cancelled) return
  }
}

export function useChatTurn(animeId: number, handlers: ChatTurnHandlers) {
  const queryClient = useQueryClient()
  const [turn, setTurn] = useState<LiveTurn | null>(null)
  const runRef = useRef<Run | null>(null)
  /** 이 패널이 스트림을 붙인 적 있는 턴 — 같은 턴에 두 번 재연결하지 않는다. */
  const attachedRef = useRef(new Set<number>())
  const handlersRef = useRef(handlers)
  useEffect(() => {
    handlersRef.current = handlers
  })

  // 언마운트(가이드를 떠남) — 연결만 놓는다. 서버의 턴은 끝까지 돌고, 다음에 열 때 로딩으로 읽는다.
  useEffect(() => {
    return () => cancelRun(runRef)
  }, [])

  const begin = useCallback(
    (live: LiveTurn, basis: EffectiveBasis): TurnContext => {
      cancelRun(runRef)
      const run: Run = { cancelled: false, controller: null }
      runRef.current = run
      setTurn({ ...live })
      return {
        animeId,
        run,
        live,
        basis,
        publish: () => {
          if (!run.cancelled) setTurn({ ...live })
        },
        drop: () => {
          if (!run.cancelled) setTurn(null)
        },
        handlers: () => ({
          ...handlersRef.current,
          onStart: (conversationId) => {
            if (live.turnId !== null) attachedRef.current.add(live.turnId)
            handlersRef.current.onStart(conversationId)
          },
        }),
        invalidate: async (conversationId) => {
          await Promise.all([
            queryClient.invalidateQueries({
              queryKey: ['chat', 'conversation', conversationId],
            }),
            queryClient.invalidateQueries({
              queryKey: ['chat', 'conversations', animeId],
            }),
          ])
        },
      }
    },
    [animeId, queryClient],
  )

  /** 새 질문 — 새 `requestId`. `conversationId`가 null이면 새 대화로 간다. */
  const send = useCallback(
    (
      question: string,
      basis: EffectiveBasis,
      conversationId: string | null,
    ): void => {
      void transmit(
        begin(
          {
            requestId: crypto.randomUUID(),
            question,
            conversationId,
            turnId: null,
            lastSeq: 0,
            text: '',
            tailStart: 0,
            evidence: [],
            answerBasis: { season: basis.season, episode: basis.episode },
            result: null,
            queued: false,
            phase: 'sending',
          },
          basis,
        ),
      )
    },
    [begin],
  )

  /** 「다시 보내기」 — 못 보낸 질문을 **같은** `requestId`로 다시 보낸다. */
  function resend(basis: EffectiveBasis): void {
    if (turn?.phase !== 'unsent') return
    void transmit(
      begin(
        {
          ...turn,
          turnId: null,
          lastSeq: 0,
          text: '',
          tailStart: 0,
          evidence: [],
          result: null,
          queued: false,
          phase: 'sending',
        },
        basis,
      ),
    )
  }

  /** 로딩한 대화의 진행 중 턴에 `after=0`으로 붙는다(새로고침 뒤 · 다른 창에서 보낸 질문). */
  const attach = useCallback(
    (
      conversationId: string,
      loaded: { turnId: number; question: string; answerBasis: ChatEpisodeRef },
    ): void => {
      if (attachedRef.current.has(loaded.turnId)) return
      attachedRef.current.add(loaded.turnId)
      void reconnect(
        begin(
          {
            requestId: '',
            question: loaded.question,
            conversationId,
            turnId: loaded.turnId,
            lastSeq: 0,
            text: '',
            tailStart: 0,
            evidence: [],
            answerBasis: loaded.answerBasis,
            result: null,
            queued: false,
            phase: 'reconnecting',
          },
          { ...loaded.answerBasis, kind: 'view' },
        ),
        false,
      )
    },
    [begin],
  )

  /** 진행 중인 실행을 멈추고 턴을 걷는다 — 「새 대화」와 대화 전환. */
  const reset = useCallback((): void => {
    cancelRun(runRef)
    setTurn(null)
  }, [])

  return {
    turn,
    isBusy: turn !== null && BUSY_PHASES.includes(turn.phase),
    send,
    resend,
    attach,
    reset,
  }
}

function cancelRun(runRef: { current: Run | null }): void {
  const run = runRef.current
  if (run === null) return
  run.cancelled = true
  run.controller?.abort()
  runRef.current = null
}
