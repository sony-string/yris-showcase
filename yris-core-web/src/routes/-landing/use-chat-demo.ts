import { useEffect, useState } from 'react'
import { useTranslation } from 'react-i18next'
import type { TurnView } from '@/components/chat/chat-turn-view'
import { useLanguage } from '@/hooks/use-language'
import { track } from '@/lib/analytics'
import type { Language } from '@/lib/i18n'
import {
  DEMO_ANSWER_WAIT_MS,
  DEMO_BASIS,
  DEMO_STREAM_CHARS,
  DEMO_STREAM_INTERVAL_MS,
  type DemoQuestion,
  type DemoQuestionKey,
  type LandingDemo,
} from './landing-demo'
import { useReducedMotion } from './use-reduced-motion'

/** 챗봇이 다음 말을 꺼내기 전 기다리는 시간(ms) — 점 세 개가 잠깐 선다. */
const BOT_WAIT_MS = 600

/**
 * 데모 대화의 단계 — 작품 고르기 → 「1화는 봤어요?」 → 스포 없는 질문 → 1화 뒤 이야기 질문 → 끝 갈래.
 * 단계마다 아래 칸에 누를 단추가 1~3개만 선다.
 */
export type ChatDemoStep = 'pick' | 'confirm' | 'question' | 'spoiler' | 'end'

export type ChatDemoEntry =
  | { kind: 'bot'; key: string; text: string }
  | { kind: 'me'; key: string; text: string }
  | { kind: 'turn'; key: string; turn: TurnView }
  | { kind: 'guard'; key: string }

type RawEntry =
  | { kind: 'bot' | 'me'; text: string }
  | { kind: 'turn'; question: DemoQuestionKey }
  | { kind: 'guard' }

/** 저장 답 턴 — 대기 줄 → 스트리밍(글자가 차례로) → 끝. */
interface PlayingTurn {
  question: DemoQuestionKey
  phase: 'waiting' | 'streaming' | 'done'
  shown: number
}

interface FlowState {
  work: LandingDemo | null
  step: ChatDemoStep
  /** 「아직이요」로 들어왔는가 — 질문 단계에 「다른 작품 고르기」를 같이 둔다. */
  isNotYet: boolean
  entries: RawEntry[]
  /** 곧 꺼낼 챗봇 말과 그 뒤 단계 — 기다리는 동안 점 세 개가 선다. */
  pendingBot: { text: string; next: ChatDemoStep } | null
  turn: PlayingTurn | null
}

export interface ChatDemo {
  work: LandingDemo | null
  step: ChatDemoStep
  isNotYet: boolean
  entries: ChatDemoEntry[]
  /** 챗봇이 말을 꺼내는 중이거나 답을 흘리는 중 — 단추를 감춘다. */
  isBusy: boolean
  pick: (work: LandingDemo) => void
  confirm: (hasWatched: boolean) => void
  ask: (question: DemoQuestionKey) => void
  restart: () => void
}

/**
 * 챗봇 데모 대화 — 누르기만 하면 끝까지 가는 저장 대화다. 챗봇 API를 부르지 않고, 상태는 메모리뿐이라
 * 새로고침하면 처음(작품 고르기)이다. 움직임 줄이기면 기다림·스트리밍 없이 바로 보인다.
 */
export function useChatDemo(): ChatDemo {
  const { t } = useTranslation()
  const language = useLanguage()
  const isReducedMotion = useReducedMotion()
  const [state, setState] = useState<FlowState>(() => initial(t))
  const { pendingBot, turn, work } = state
  const answerLength =
    turn === null || work === null
      ? 0
      : findQuestion(work, turn.question).answer[language].length

  useEffect(() => {
    if (pendingBot === null) return
    const timer = window.setTimeout(
      () =>
        setState((current) => ({
          ...current,
          entries: [...current.entries, { kind: 'bot', text: pendingBot.text }],
          step: pendingBot.next,
          pendingBot: null,
        })),
      isReducedMotion ? 0 : BOT_WAIT_MS,
    )
    return () => window.clearTimeout(timer)
  }, [pendingBot, isReducedMotion])

  useEffect(() => {
    if (turn === null || turn.phase === 'done') return
    const timer = window.setTimeout(
      () =>
        setState((current) => {
          if (current.turn === null) return current
          const next = advance(current.turn, answerLength)
          if (next.phase !== 'done') return { ...current, turn: next }
          return finishTurn(current, next)
        }),
      turn.phase === 'waiting' ? DEMO_ANSWER_WAIT_MS : DEMO_STREAM_INTERVAL_MS,
    )
    return () => window.clearTimeout(timer)
  }, [turn, answerLength])

  const isBusy = pendingBot !== null || (turn !== null && turn.phase !== 'done')

  function pick(next: LandingDemo) {
    if (isBusy) return
    setState((current) => ({
      ...current,
      work: next,
      entries: [...current.entries, { kind: 'me', text: next.title[language] }],
      pendingBot: {
        text: t('landing.guide.chat.flow.confirm', { n: DEMO_BASIS.episode }),
        next: 'confirm',
      },
    }))
  }

  function confirm(hasWatched: boolean) {
    if (isBusy) return
    const n = DEMO_BASIS.episode
    setState((current) => ({
      ...current,
      isNotYet: !hasWatched,
      entries: [
        ...current.entries,
        {
          kind: 'me',
          text: hasWatched
            ? t('landing.guide.chat.flow.yes', { n })
            : t('landing.guide.chat.flow.notYet'),
        },
      ],
      pendingBot: {
        text: t(
          hasWatched
            ? 'landing.guide.chat.flow.readyYes'
            : 'landing.guide.chat.flow.readyNotYet',
          { n },
        ),
        next: 'question',
      },
    }))
  }

  function ask(question: DemoQuestionKey) {
    if (isBusy) return
    track('landing_cta_click', { cta_id: `chat_${question}` })
    setState((current) => {
      const playing: PlayingTurn = isReducedMotion
        ? { question, phase: 'done', shown: Number.POSITIVE_INFINITY }
        : { question, phase: 'waiting', shown: 0 }
      const next: FlowState = {
        ...current,
        entries: [...current.entries, { kind: 'turn', question }],
        turn: playing,
      }
      return playing.phase === 'done' ? finishTurn(next, playing) : next
    })
  }

  function restart() {
    setState(initial(t))
  }

  return {
    work,
    step: state.step,
    isNotYet: state.isNotYet,
    entries: viewEntries(state, language, isBusy),
    isBusy,
    pick,
    confirm,
    ask,
    restart,
  }
}

function initial(t: (key: string) => string): FlowState {
  return {
    work: null,
    step: 'pick',
    isNotYet: false,
    entries: [{ kind: 'bot', text: t('landing.guide.chat.flow.pick') }],
    pendingBot: null,
    turn: null,
  }
}

/** 답을 다 흘렸다 — 인물 질문이면 앞일 질문 단계로, 앞일 질문이면 막힘 안내를 붙이고 끝 갈래로. */
function finishTurn(state: FlowState, turn: PlayingTurn): FlowState {
  if (turn.question === 'who') return { ...state, turn, step: 'spoiler' }
  return {
    ...state,
    turn,
    step: 'end',
    entries: [...state.entries, { kind: 'guard' }],
  }
}

function viewEntries(
  state: FlowState,
  language: Language,
  isBusy: boolean,
): ChatDemoEntry[] {
  const { work, turn } = state
  const entries = state.entries.flatMap((entry, index): ChatDemoEntry[] => {
    const key = `${entry.kind}-${index}`
    if (entry.kind === 'guard') return [{ kind: 'guard', key }]
    if (entry.kind !== 'turn') {
      return [{ kind: entry.kind, key, text: entry.text }]
    }
    if (work === null) return []
    const question = findQuestion(work, entry.question)
    const playing = turn?.question === entry.question ? turn : null
    const shown = playing?.shown ?? Number.POSITIVE_INFINITY
    const phase = playing?.phase ?? 'done'
    return [
      {
        kind: 'turn',
        key,
        turn: {
          key,
          question: question.question[language],
          text: question.answer[language].slice(0, shown),
          tailStart: null,
          evidence: [...question.evidence[language]],
          basis: DEMO_BASIS,
          state: phase,
        },
      },
    ]
  })
  // 챗봇이 말을 꺼내기 전 — 점 세 개 자리(빈 챗봇 말).
  if (isBusy && state.pendingBot !== null) {
    entries.push({ kind: 'bot', key: 'bot-pending', text: '' })
  }
  return entries
}

function findQuestion(work: LandingDemo, key: DemoQuestionKey): DemoQuestion {
  const question = work.questions.find((item) => item.key === key)
  if (question === undefined) throw new Error(`demo question ${key} missing`)
  return question
}

function advance(turn: PlayingTurn, answerLength: number): PlayingTurn {
  const shown = Math.min(turn.shown + DEMO_STREAM_CHARS, answerLength)
  return { ...turn, phase: shown >= answerLength ? 'done' : 'streaming', shown }
}
