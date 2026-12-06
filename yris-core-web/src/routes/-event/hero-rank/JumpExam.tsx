import { useEffect, useRef, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { usePhoneLayout } from '@/hooks/use-phone-layout'
import { ExamShell } from './ExamShell'
import {
  JUMP_TRIES,
  MAX_POINTS,
  jumpAccuracy,
  jumpMeters,
  jumpPoints,
  jumpTotalMeters,
} from './hero-rank-data'
import { FOCUS_RING } from './hr-theme'
import { JumpField } from './JumpField'
import { useExamKeys } from './use-exam-keys'
import { useTimedExam } from './use-timed-exam'

export interface JumpRecord {
  /** 두 번 뛴 거리의 합(m). */
  meters: number
  points: number
}

interface JumpExamProps {
  onDone: (record: JumpRecord) => void
}

const JUMP_KEYS = ['Space'] as const
/** 표시가 한 번 오가는 시간 — 두 번째 시도는 더 빠르다. */
const PERIOD_MS = [1400, 1000] as const
const SHOW_MS = 900

/**
 * 체력 시험 3 「멀리뛰기」 — 좌우로 오가는 표시를 한가운데에서 멈춘다(스페이스바·휴대폰은 화면). 가운데에 가까울수록
 * 멀리 뛴다. 두 번 뛰어 두 거리를 더한 것이 기록이고, 두 번째는 표시가 더 빨리 움직인다.
 */
export function JumpExam({ onDone }: JumpExamProps) {
  const { t } = useTranslation()
  const isPhone = usePhoneLayout()
  const exam = useTimedExam(null)
  const { finish } = exam
  const [position, setPosition] = useState(0)
  const [accuracies, setAccuracies] = useState<number[]>([])
  const [isMoving, setIsMoving] = useState(true)
  const positionRef = useRef(0)
  const isPlaying = exam.phase === 'play'
  const totalMeters = jumpTotalMeters(accuracies)
  const last = accuracies.at(-1)

  useEffect(() => {
    if (!isPlaying || !isMoving) return
    const period = PERIOD_MS[Math.min(accuracies.length, PERIOD_MS.length - 1)]
    const startedAt = performance.now()
    let frame = 0
    const tick = (now: number) => {
      const next =
        (1 - Math.cos((2 * Math.PI * (now - startedAt)) / period)) / 2
      positionRef.current = next
      setPosition(next)
      frame = requestAnimationFrame(tick)
    }
    frame = requestAnimationFrame(tick)
    return () => cancelAnimationFrame(frame)
  }, [isPlaying, isMoving, accuracies.length])

  useEffect(() => {
    if (!isPlaying || isMoving) return
    const timer = window.setTimeout(() => {
      if (accuracies.length >= JUMP_TRIES) finish()
      else setIsMoving(true)
    }, SHOW_MS)
    return () => window.clearTimeout(timer)
  }, [isPlaying, isMoving, accuracies.length, finish])

  const handleStop = () => {
    if (!isPlaying || !isMoving) return
    setIsMoving(false)
    setAccuracies((value) => [...value, jumpAccuracy(positionRef.current)])
  }
  useExamKeys(JUMP_KEYS, handleStop, isPlaying)

  return (
    <ExamShell
      step={3}
      title={t('event.heroRank.jump.title')}
      guide={
        isPhone
          ? t('event.heroRank.jump.guideTouch')
          : t('event.heroRank.jump.guideKey')
      }
      preview={<JumpField landed={undefined} attempt={0} />}
      exam={exam}
      record={t('event.heroRank.jump.record', { meters: totalMeters })}
      points={exam.phase === 'done' ? jumpPoints(accuracies) : null}
      maxPoints={MAX_POINTS.jump}
      onNext={() =>
        onDone({ meters: totalMeters, points: jumpPoints(accuracies) })
      }
    >
      <p className="text-center text-sm font-black text-(--hr-ink-soft)">
        {t('event.heroRank.jump.try', {
          current: Math.min(accuracies.length + 1, JUMP_TRIES),
          total: JUMP_TRIES,
        })}
      </p>
      <div className="relative h-12 w-full overflow-hidden rounded-full border-[3px] border-(--hr-ink) bg-[linear-gradient(90deg,#ff8a8a,#ffe08a_35%,#9fe39a_50%,#ffe08a_65%,#ff8a8a)]">
        {/* 한가운데 구역 — 여기에 멈추면 멀리 뛴다. */}
        <div className="absolute inset-y-0 left-[42%] w-[16%] border-x-2 border-dashed border-(--hr-ink) bg-white/40" />
        <div
          aria-hidden="true"
          className="absolute top-1/2 size-8 -translate-x-1/2 -translate-y-1/2 rounded-full border-[3px] border-(--hr-ink) bg-(--hr-red) shadow-[2px_2px_0_var(--hr-ink)]"
          style={{ left: `${position * 100}%` }}
        />
      </div>
      <JumpField
        landed={isMoving ? undefined : last}
        attempt={accuracies.length}
      />
      <div aria-live="polite" className="flex min-h-14 flex-col items-center">
        <p className="text-2xl font-black">
          {!isMoving && last !== undefined
            ? t('event.heroRank.jump.meters', { meters: jumpMeters(last) })
            : ''}
        </p>
        {accuracies.length > 0 && (
          <p className="text-sm font-black text-(--hr-ink-soft)">
            {t('event.heroRank.jump.record', { meters: totalMeters })}
          </p>
        )}
      </div>
      <button
        type="button"
        onPointerDown={handleStop}
        className={`h-16 w-full rounded-full border-[3px] border-(--hr-ink) bg-(--hr-red) text-xl font-black text-white select-none ${FOCUS_RING}`}
      >
        {t('event.heroRank.jump.button')}
      </button>
    </ExamShell>
  )
}
