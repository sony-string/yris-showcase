import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { ExamShell } from './ExamShell'
import { MAX_POINTS, WRITTEN_COUNT, writtenPoints } from './hero-rank-data'
import type { DrawnQuestion } from './hero-rank-data'
import { BUTTON_SECONDARY, FOCUS_RING } from './hr-theme'
import { useTimedExam } from './use-timed-exam'

export interface WrittenRecord {
  correct: number
  points: number
}

interface WrittenExamProps {
  /** 이번 판에 뽑힌 다섯 문항 — 판마다 문제·선택지 순서가 다르다(`drawWritten`). */
  questions: readonly DrawnQuestion[]
  onDone: (record: WrittenRecord) => void
}

const OPTION = `w-full rounded-2xl border-[3px] border-(--hr-ink) px-4 py-3 text-left text-base leading-snug font-bold break-keep ${FOCUS_RING}`

/**
 * 필기 시험 — 히어로가 마주칠 상황 다섯 개. 답을 고르면 맞았는지와 해설 한 줄을 보여 주고 다음 문제로 넘어간다.
 */
export function WrittenExam({ questions, onDone }: WrittenExamProps) {
  const { t } = useTranslation()
  const exam = useTimedExam(null)
  const [index, setIndex] = useState(0)
  const [picked, setPicked] = useState<number | null>(null)
  const [correct, setCorrect] = useState(0)
  const current = questions[index]
  const isAnswered = picked !== null

  const handlePick = (option: number) => {
    if (isAnswered) return
    setPicked(option)
    if (option === current.answerIndex) setCorrect((value) => value + 1)
  }
  const handleNext = () => {
    if (index + 1 >= questions.length) {
      exam.finish()
      return
    }
    setIndex((value) => value + 1)
    setPicked(null)
  }

  const optionClass = (option: number) => {
    if (!isAnswered) return `${OPTION} bg-(--hr-card)`
    if (option === current.answerIndex) return `${OPTION} bg-(--hr-yellow)`
    if (option === picked) return `${OPTION} bg-(--hr-ink) text-white`
    return `${OPTION} bg-(--hr-card) opacity-60`
  }

  return (
    <ExamShell
      step={5}
      title={t('event.heroRank.written.title')}
      guide={t('event.heroRank.written.guide', { count: WRITTEN_COUNT })}
      exam={exam}
      record={t('event.heroRank.written.record', {
        correct,
        total: WRITTEN_COUNT,
      })}
      points={exam.phase === 'done' ? writtenPoints(correct) : null}
      maxPoints={MAX_POINTS.written}
      onNext={() => onDone({ correct, points: writtenPoints(correct) })}
    >
      {/* 시험지 — 줄 친 종이에 문제 번호와 문제. */}
      <div className="relative rounded-2xl border-[3px] border-(--hr-ink) bg-[repeating-linear-gradient(#fff_0_27px,#e3e8f5_27px_28px)] px-4 pt-3 pb-4">
        <p className="text-xs font-black text-(--hr-ink-soft)">
          {t('event.heroRank.written.sheet')} ·{' '}
          {t('event.heroRank.written.progress', {
            current: index + 1,
            total: questions.length,
          })}
        </p>
        <h3 className="mt-1 text-lg leading-snug font-black break-keep">
          {current.question.prompt}
        </h3>
        {isAnswered && (
          <span
            aria-hidden="true"
            className={`absolute -top-3 -right-2 flex size-16 animate-[hr-stamp_0.35s_ease-out_both] items-center justify-center rounded-full border-4 text-base font-black motion-reduce:animate-none ${
              picked === current.answerIndex
                ? 'border-(--hr-red) bg-white text-(--hr-red)'
                : 'border-(--hr-ink) bg-white text-(--hr-ink)'
            }`}
          >
            {picked === current.answerIndex
              ? t('event.heroRank.written.right')
              : t('event.heroRank.written.wrong')}
          </span>
        )}
      </div>
      <ul className="flex flex-col gap-2">
        {current.options.map((option, optionIndex) => (
          <li key={option}>
            <button
              type="button"
              onClick={() => handlePick(optionIndex)}
              aria-pressed={picked === optionIndex}
              className={optionClass(optionIndex)}
            >
              {option}
            </button>
          </li>
        ))}
      </ul>
      {isAnswered && (
        <div className="flex flex-col gap-3">
          <p role="status" className="text-base font-black break-keep">
            {picked === current.answerIndex
              ? t('event.heroRank.written.right')
              : t('event.heroRank.written.wrong')}{' '}
            <span className="font-bold text-(--hr-ink-soft)">
              {current.question.explain}
            </span>
          </p>
          <button
            type="button"
            onClick={handleNext}
            className={BUTTON_SECONDARY}
          >
            {index + 1 >= questions.length
              ? t('event.heroRank.written.finish')
              : t('event.heroRank.written.next')}
          </button>
        </div>
      )}
    </ExamShell>
  )
}
