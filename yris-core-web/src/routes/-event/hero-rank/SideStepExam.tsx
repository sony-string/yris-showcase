import { useRef, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { usePhoneLayout } from '@/hooks/use-phone-layout'
import { ExamShell } from './ExamShell'
import {
  MASH_DURATION_MS,
  MAX_POINTS,
  isAlternateStep,
  sidePoints,
} from './hero-rank-data'
import { FOCUS_RING } from './hr-theme'
import { Runner } from './Runner'
import { useExamKeys } from './use-exam-keys'
import { useTimedExam } from './use-timed-exam'

export interface SideRecord {
  steps: number
  points: number
}

interface SideStepExamProps {
  onDone: (record: SideRecord) => void
}

type Side = 'left' | 'right'

const SIDE_KEYS = ['ArrowLeft', 'ArrowRight'] as const

const STEP_BUTTON = `flex h-24 flex-1 items-center justify-center rounded-2xl border-[3px] border-(--hr-ink) bg-(--hr-card) text-4xl font-black shadow-[4px_4px_0_var(--hr-ink)] select-none active:translate-x-0.5 active:translate-y-0.5 active:shadow-none ${FOCUS_RING}`

/**
 * 체력 시험 4 「반복옆뛰기」 — 10초 동안 ← → 화살표 키를 번갈아 누른다(휴대폰은 화면의 ← → 버튼). 왼쪽·오른쪽을
 * 번갈아 눌러야 한 번으로 친다 — 같은 쪽을 거듭 누르면 세지 않는다.
 */
export function SideStepExam({ onDone }: SideStepExamProps) {
  const { t } = useTranslation()
  const isPhone = usePhoneLayout()
  const exam = useTimedExam(MASH_DURATION_MS)
  const [steps, setSteps] = useState(0)
  const [side, setSide] = useState<Side | null>(null)
  const lastSideRef = useRef<Side | null>(null)
  const isPlaying = exam.phase === 'play'
  const sideLeft = side === 'left' ? '16%' : side === 'right' ? '84%' : '50%'

  const handleStep = (next: Side) => {
    if (!isPlaying) return
    if (!isAlternateStep(lastSideRef.current, next)) return
    lastSideRef.current = next
    setSide(next)
    setSteps((value) => value + 1)
  }
  useExamKeys(
    SIDE_KEYS,
    (key) => handleStep(key === 'ArrowLeft' ? 'left' : 'right'),
    isPlaying,
  )

  return (
    <ExamShell
      step={4}
      title={t('event.heroRank.side.title')}
      guide={
        isPhone
          ? t('event.heroRank.side.guideTouch')
          : t('event.heroRank.side.guideKey')
      }
      exam={exam}
      record={t('event.heroRank.side.record', { steps })}
      points={exam.phase === 'done' ? sidePoints(steps) : null}
      maxPoints={MAX_POINTS.side}
      onNext={() => onDone({ steps, points: sidePoints(steps) })}
    >
      <p
        key={steps}
        aria-live="off"
        className="animate-[hr-bump_0.18s_ease-out] text-center text-6xl font-black tabular-nums motion-reduce:animate-none"
      >
        {steps}
      </p>
      {/* 바닥의 세 줄 — 사람이 왼쪽·오른쪽 줄로 옮겨 가고, 디딜 때마다 먼지가 인다. */}
      <div
        aria-hidden="true"
        className="relative h-28 w-full overflow-hidden rounded-2xl border-[3px] border-(--hr-ink) bg-[linear-gradient(#ffe9a8,#ffd23f)] [perspective:300px]"
      >
        <div className="absolute inset-x-6 bottom-0 h-16 origin-bottom [transform:rotateX(55deg)]">
          <div className="absolute inset-y-0 left-[10%] w-1.5 bg-(--hr-ink)" />
          <div className="absolute inset-y-0 left-1/2 w-1.5 -translate-x-1/2 bg-(--hr-ink)/40" />
          <div className="absolute inset-y-0 right-[10%] w-1.5 bg-(--hr-ink)" />
        </div>
        <span
          className="absolute bottom-3 -translate-x-1/2 transition-[left] duration-75 motion-reduce:transition-none"
          style={{ left: sideLeft }}
        >
          <Runner className="h-16 w-14" facingLeft={side === 'left'} />
        </span>
        {steps > 0 && (
          <span
            key={`dust-${steps}`}
            className="absolute bottom-2 size-8 -translate-x-1/2 animate-[hr-dust_0.35s_ease-out_forwards] rounded-full bg-white/80 motion-reduce:hidden"
            style={{ left: sideLeft }}
          />
        )}
      </div>
      <div className="flex gap-3">
        <button
          type="button"
          aria-label={t('event.heroRank.side.left')}
          onPointerDown={() => handleStep('left')}
          className={STEP_BUTTON}
        >
          ←
        </button>
        <button
          type="button"
          aria-label={t('event.heroRank.side.right')}
          onPointerDown={() => handleStep('right')}
          className={STEP_BUTTON}
        >
          →
        </button>
      </div>
    </ExamShell>
  )
}
