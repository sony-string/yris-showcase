import { useEffect, useLayoutEffect, useRef, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { usePhoneLayout } from '@/hooks/use-phone-layout'
import { ExamShell } from './ExamShell'
import {
  MAX_POINTS,
  REACTION_FALSE_START_MS,
  REACTION_ROUNDS,
  reactionPoints,
} from './hero-rank-data'
import { FOCUS_RING } from './hr-theme'
import { ReactionStage } from './ReactionStage'
import type { RoundState } from './ReactionStage'
import { useExamKeys } from './use-exam-keys'
import { useTimedExam } from './use-timed-exam'

export interface ReactionRecord {
  averageMs: number
  points: number
}

interface ReactionExamProps {
  onDone: (record: ReactionRecord) => void
}

const REACTION_KEYS = ['Space'] as const
/** 「괴인 출현!」이 뜨기까지 기다리는 시간 — 매번 1.5~3.5초 사이에서 정한다. */
const MIN_WAIT_MS = 1500
const WAIT_SPREAD_MS = 2000
/** 한 회차 결과를 보여 주는 시간. */
const SHOW_MS = 900

function average(values: readonly number[]): number {
  return Math.round(
    values.reduce((sum, value) => sum + value, 0) / values.length,
  )
}

/**
 * 체력 시험 2 「반응 속도」 — 도시를 지켜보다 괴인이 솟아오르는 순간 스페이스바(휴대폰은 화면)를 누른다. 세 번 재서
 * 평균을 낸다. 나오기 전에 누르면 그 회차는 실격(1초)이다. 무대 연출은 `ReactionStage`가 맡는다.
 */
export function ReactionExam({ onDone }: ReactionExamProps) {
  const { t } = useTranslation()
  const isPhone = usePhoneLayout()
  const exam = useTimedExam(null)
  const [times, setTimes] = useState<number[]>([])
  const [round, setRound] = useState<RoundState>('waiting')
  const goAtRef = useRef(0)
  const isPlaying = exam.phase === 'play'
  const lastMs = times.at(-1)
  const { finish } = exam

  useEffect(() => {
    if (!isPlaying) return
    if (round === 'waiting') {
      const timer = window.setTimeout(
        () => setRound('go'),
        MIN_WAIT_MS + Math.random() * WAIT_SPREAD_MS,
      )
      return () => window.clearTimeout(timer)
    }
    if (round === 'early' || round === 'hit') {
      const timer = window.setTimeout(() => {
        if (times.length >= REACTION_ROUNDS) finish()
        else setRound('waiting')
      }, SHOW_MS)
      return () => window.clearTimeout(timer)
    }
  }, [isPlaying, round, times.length, finish])

  // 「괴인 출현!」 화면이 실제로 그려지는 장면의 시각부터 잰다. 바꾸라고 한 순간(타이머)부터 재면 화면을 그리는
  // 시간까지 반응 시간에 섞인다. 바뀐 화면을 넣은 시각으로 먼저 잡아 두고, 다음 장면 콜백이 오면 그 장면이 그려지기
  // 시작한 시각으로 고친다.
  useLayoutEffect(() => {
    if (!isPlaying || round !== 'go') return
    goAtRef.current = performance.now()
    const frame = requestAnimationFrame((frameTime) => {
      goAtRef.current = Math.max(goAtRef.current, frameTime)
    })
    return () => cancelAnimationFrame(frame)
  }, [isPlaying, round])

  /** `at`은 누른 시각 — 키·손가락 이벤트의 `timeStamp`라 처리가 늦게 돌아도 누른 순간 그대로다. */
  const handlePress = (at: number) => {
    if (!isPlaying) return
    if (round === 'waiting') {
      setTimes((value) => [...value, REACTION_FALSE_START_MS])
      setRound('early')
    } else if (round === 'go') {
      setTimes((value) => [
        ...value,
        Math.max(1, Math.round(at - goAtRef.current)),
      ])
      setRound('hit')
    }
  }
  useExamKeys(REACTION_KEYS, (_key, at) => handlePress(at), isPlaying)

  const averageMs =
    times.length === 0 ? REACTION_FALSE_START_MS : average(times)

  return (
    <ExamShell
      step={2}
      title={t('event.heroRank.reaction.title')}
      guide={
        isPhone
          ? t('event.heroRank.reaction.guideTouch')
          : t('event.heroRank.reaction.guideKey')
      }
      preview={
        <div className="h-40 overflow-hidden rounded-3xl border-4 border-(--hr-ink)">
          <ReactionStage round="waiting" lastMs={undefined} />
        </div>
      }
      exam={exam}
      record={t('event.heroRank.reaction.record', { ms: averageMs })}
      points={exam.phase === 'done' ? reactionPoints(averageMs) : null}
      maxPoints={MAX_POINTS.reaction}
      onNext={() => onDone({ averageMs, points: reactionPoints(averageMs) })}
    >
      <p className="text-center text-sm font-black text-(--hr-ink-soft)">
        {t('event.heroRank.reaction.round', {
          round: Math.min(times.length + 1, REACTION_ROUNDS),
          total: REACTION_ROUNDS,
        })}
      </p>
      <button
        type="button"
        onPointerDown={(event) => handlePress(event.timeStamp)}
        aria-label={t('event.heroRank.reaction.press')}
        className={`block h-60 w-full overflow-hidden rounded-3xl border-4 border-(--hr-ink) select-none ${FOCUS_RING}`}
      >
        <ReactionStage round={round} lastMs={lastMs} />
      </button>
    </ExamShell>
  )
}
