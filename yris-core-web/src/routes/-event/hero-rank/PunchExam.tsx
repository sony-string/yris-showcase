import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { usePhoneLayout } from '@/hooks/use-phone-layout'
import { ExamShell } from './ExamShell'
import { MASH_DURATION_MS, MAX_POINTS, punchPoints } from './hero-rank-data'
import { FOCUS_RING } from './hr-theme'
import { PunchMachine } from './PunchMachine'
import { useExamKeys } from './use-exam-keys'
import { useTimedExam } from './use-timed-exam'

export interface PunchRecord {
  hits: number
  points: number
}

interface PunchExamProps {
  onDone: (record: PunchRecord) => void
}

const PUNCH_KEYS = ['Space'] as const
/** 전광판 숫자 — 한 번 칠 때마다 이만큼 kg이 오른다(재미로 보여 주는 값). */
const KG_PER_HIT = 13

/**
 * 체력 시험 1 「펀치 측정」 — 10초 동안 스페이스바(휴대폰은 화면의 펀치 버튼)를 연타한다. 칠 때마다 펀치 기계의
 * 미트가 흔들리고 전광판 kg이 오른다. 열 번마다 화면이 흔들린다. 꾹 누르고 있는 것은 한 번이다(`useExamKeys`).
 */
export function PunchExam({ onDone }: PunchExamProps) {
  const { t } = useTranslation()
  const isPhone = usePhoneLayout()
  const exam = useTimedExam(MASH_DURATION_MS)
  const [hits, setHits] = useState(0)
  const isPlaying = exam.phase === 'play'
  const handleHit = () => {
    if (isPlaying) setHits((value) => value + 1)
  }
  useExamKeys(PUNCH_KEYS, handleHit, isPlaying)

  return (
    <ExamShell
      step={1}
      title={t('event.heroRank.punch.title')}
      guide={
        isPhone
          ? t('event.heroRank.punch.guideTouch')
          : t('event.heroRank.punch.guideKey')
      }
      preview={<PunchMachine hits={0} power={0} />}
      exam={exam}
      record={t('event.heroRank.punch.record', { hits })}
      points={exam.phase === 'done' ? punchPoints(hits) : null}
      maxPoints={MAX_POINTS.punch}
      onNext={() => onDone({ hits, points: punchPoints(hits) })}
    >
      <div
        key={Math.floor(hits / 10)}
        className={`flex flex-col items-center gap-3 ${hits >= 10 ? 'animate-[hr-shake_0.3s_ease-out] motion-reduce:animate-none' : ''}`}
      >
        <PunchMachine hits={hits} power={hits * KG_PER_HIT} />
        <p className="text-lg font-black">
          {t('event.heroRank.punch.record', { hits })}
        </p>
        <button
          type="button"
          onPointerDown={handleHit}
          className={`flex h-20 w-full items-center justify-center gap-2 rounded-full border-4 border-(--hr-ink) bg-(--hr-red) text-2xl font-black text-white shadow-[5px_5px_0_var(--hr-ink)] select-none active:translate-x-1 active:translate-y-1 active:shadow-none ${FOCUS_RING}`}
        >
          {isPhone ? (
            t('event.heroRank.punch.button')
          ) : (
            <>
              <kbd className="rounded-lg border-2 border-white/80 px-3 py-0.5 text-base">
                SPACE
              </kbd>
              {t('event.heroRank.punch.button')}
            </>
          )}
        </button>
      </div>
    </ExamShell>
  )
}
