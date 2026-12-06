import { useEffect, useRef } from 'react'
import { useTranslation } from 'react-i18next'
import { QUESTIONS } from './watch-type-data'

interface WatchTypeQuizProps {
  /** 지금까지 고른 선택지 번호 — 길이가 곧 현재 문항 번호다. */
  answers: readonly number[]
  onAnswer: (choice: number) => void
  onBack: () => void
}

/**
 * 문항 화면 — 위에 가는 진행 막대와 「n / 12」, 가운데 질문, 아래 선택지 넷(알약), 「이전 문항」.
 *
 * 선택지는 누르면 바로 다음 문항으로 넘어간다(확인 버튼 없음) — 답을 재지 않고 빠르게 고르게 두는 쪽이
 * 끝까지 가는 비율이 높다. 문항이 바뀌면 포커스를 질문으로 옮겨 화면 낭독기가 새 질문을 읽는다. 질문은 늘
 * 두 줄 높이를 잡아, 한 줄짜리 질문에서 선택지가 위로 튀어 엉뚱한 답을 누르는 일이 없게 한다.
 */
export function WatchTypeQuiz({
  answers,
  onAnswer,
  onBack,
}: WatchTypeQuizProps) {
  const { t } = useTranslation()
  const headingRef = useRef<HTMLHeadingElement>(null)
  const index = answers.length
  const question = QUESTIONS[index]
  const percent = Math.round(((index + 1) / QUESTIONS.length) * 100)

  useEffect(() => {
    headingRef.current?.focus()
  }, [index])

  if (question === undefined) return null

  return (
    <section
      aria-labelledby="watch-type-question"
      className="flex flex-col items-center gap-6 pt-2 text-center"
    >
      <div className="flex w-full flex-col items-center gap-2">
        <span className="text-ev-accent text-sm font-black tabular-nums">
          {t('event.watchType.quiz.counter', {
            current: index + 1,
            total: QUESTIONS.length,
          })}
        </span>
        <div
          role="progressbar"
          aria-label={t('event.watchType.quiz.progress')}
          aria-valuemin={1}
          aria-valuemax={QUESTIONS.length}
          aria-valuenow={index + 1}
          className="bg-ev-accent-soft h-2 w-full overflow-hidden rounded-full"
        >
          <div
            className="bg-ev-accent h-full rounded-full transition-[width] duration-(--duration-fast) motion-reduce:transition-none"
            style={{ width: `${percent}%` }}
          />
        </div>
      </div>
      <h2
        ref={headingRef}
        id="watch-type-question"
        tabIndex={-1}
        className="flex min-h-[2lh] items-center text-[22px] leading-snug font-black text-balance whitespace-pre-line outline-none"
      >
        {question.text}
      </h2>
      <ul className="flex w-full flex-col gap-3">
        {question.options.map((option, choice) => (
          <li key={option.text}>
            <button
              type="button"
              onClick={() => onAnswer(choice)}
              className="bg-ev-bg border-ev-line text-ev-ink hover:border-ev-accent hover:bg-ev-accent-soft focus-visible:outline-ev-accent w-full rounded-2xl border-2 px-4 py-3.5 text-[15px] leading-snug font-bold transition-colors duration-(--duration-fast) focus-visible:outline-2 focus-visible:outline-offset-2 active:translate-y-px motion-reduce:transition-none"
            >
              {option.text}
            </button>
          </li>
        ))}
      </ul>
      {index > 0 && (
        <button
          type="button"
          onClick={onBack}
          className="text-ev-ink-soft hover:text-ev-ink text-sm font-bold underline-offset-4 hover:underline"
        >
          {t('event.watchType.quiz.back')}
        </button>
      )}
    </section>
  )
}
