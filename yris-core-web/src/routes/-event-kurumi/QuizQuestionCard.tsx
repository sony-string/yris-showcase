import { useEffect, useId, useRef } from 'react'
import { useTranslation } from 'react-i18next'
import { BODY_FONT, CARD, FOCUS_RING, HEAVY_FONT, PRESS } from './kurumi-theme'
import type { QuizCharacter, QuizQuestion } from './quiz'

interface QuizQuestionCardProps {
  question: QuizQuestion
  /** 지금 문항 번호(1부터). */
  number: number
  total: number
  /** 이 문항에서 이미 고른 보기 — 이전 문항으로 돌아왔을 때 켜진 모양으로 보인다. */
  selected: QuizCharacter | undefined
  /** 처음 그릴 때가 아니라 답·이전으로 문항이 바뀌었을 때만 질문으로 초점을 옮긴다. */
  shouldFocus: boolean
  onAnswer: (answer: QuizCharacter) => void
  /** 첫 문항에는 없다. */
  onBack?: () => void
}

/** 시안 A/Option — Off는 흰 바탕 2 먹 테두리, On은 줄무늬색 2.5 테두리 3,3 그림자와 핑크 점. */
const OPTION = `flex h-13 w-full items-center gap-2.5 rounded-[14px] border-2 border-(--ku-ink) bg-(--ku-surface) px-3.5 text-left text-sm leading-[1.3] font-bold break-keep text-(--ku-ink) aria-pressed:border-[2.5px] aria-pressed:bg-(--ku-stripe) aria-pressed:shadow-(--ku-shadow-3) md:h-14 ${BODY_FONT} ${FOCUS_RING} ${PRESS}`

/**
 * 문항 카드 — 진행(「문항」 · 「n / 5」 · 막대), 질문, 보기 4개(한 줄에 하나), 2번째 문항부터 「이전 문항」.
 *
 * 보기를 누르면 곧바로 다음 문항으로 넘어가므로 보기는 라디오가 아니라 눌림 상태(`aria-pressed`)를 가진
 * 버튼이다 — 화살표 키로 고르는 라디오 묶음이면 키를 움직이기만 해도 다음 문항으로 넘어가 버린다.
 * 문항이 바뀌면 초점을 새 질문으로 옮겨 화면 낭독기가 새 질문을 읽게 한다.
 */
export function QuizQuestionCard({
  question,
  number,
  total,
  selected,
  shouldFocus,
  onAnswer,
  onBack,
}: QuizQuestionCardProps) {
  const { t } = useTranslation()
  const headingId = useId()
  const headingRef = useRef<HTMLHeadingElement>(null)

  useEffect(() => {
    if (shouldFocus) headingRef.current?.focus()
  }, [shouldFocus, number])

  return (
    <div className={`flex flex-col gap-4.5 p-5 md:p-7 ${CARD}`}>
      <QuizProgress current={number} total={total} />
      <h2
        ref={headingRef}
        id={headingId}
        tabIndex={-1}
        className={`m-0 text-xl leading-[1.4] font-extrabold break-keep text-(--ku-ink) outline-none md:text-2xl ${BODY_FONT}`}
      >
        {t(`event.kurumi.quiz.${question.id}.title`)}
      </h2>
      <ul
        aria-labelledby={headingId}
        className="m-0 flex list-none flex-col gap-2.5 p-0"
      >
        {question.options.map((character) => {
          const isSelected = character === selected
          return (
            <li key={character}>
              <button
                type="button"
                aria-pressed={isSelected}
                onClick={() => onAnswer(character)}
                className={OPTION}
              >
                <span
                  aria-hidden="true"
                  className="flex size-5 shrink-0 items-center justify-center rounded-full border-2 border-(--ku-ink) bg-(--ku-surface)"
                >
                  {isSelected && (
                    <span className="size-2.5 rounded-full bg-(--ku-primary)" />
                  )}
                </span>
                <span className="flex-1">
                  {t(`event.kurumi.quiz.${question.id}.${character}`)}
                </span>
              </button>
            </li>
          )
        })}
      </ul>
      {onBack !== undefined && (
        <button
          type="button"
          onClick={onBack}
          className={`-mt-1 flex h-9 w-fit items-center gap-1 rounded-full pr-3 pl-2 text-[13px] font-extrabold text-(--ku-ink-soft) ${BODY_FONT} ${FOCUS_RING}`}
        >
          <svg
            viewBox="0 0 18 18"
            fill="none"
            aria-hidden="true"
            className="size-4.5"
          >
            <path
              d="M11 4.5L6.5 9l4.5 4.5"
              stroke="currentColor"
              strokeWidth="1.8"
              strokeLinecap="round"
              strokeLinejoin="round"
            />
          </svg>
          {t('event.kurumi.quiz.back')}
        </button>
      )}
    </div>
  )
}

/**
 * 진행 — 윗줄 왼쪽 「문항」, 오른쪽 「n / 5」, 그 아래 핑크로 차는 막대. 폭은 답한 수가 아니라 지금 문항 번호다
 * (1번에서 이미 20%). 막대가 진행 막대 역할을 지고 이름은 「문항」, 값 글자는 「n / 5」다.
 */
function QuizProgress({ current, total }: { current: number; total: number }) {
  const { t } = useTranslation()
  const labelId = useId()
  const valueText = t('event.kurumi.quiz.progress', { current, total })

  return (
    <div className="flex flex-col gap-2">
      <div className="flex items-end justify-between gap-3">
        <span
          id={labelId}
          className={`text-xs leading-[1.4] font-bold text-(--ku-ink-soft) ${BODY_FONT}`}
        >
          {t('event.kurumi.quiz.progressLabel')}
        </span>
        <span
          aria-hidden="true"
          className={`text-base leading-none text-(--ku-ink) tabular-nums ${HEAVY_FONT}`}
        >
          {valueText}
        </span>
      </div>
      <div
        role="progressbar"
        aria-labelledby={labelId}
        aria-valuemin={0}
        aria-valuemax={total}
        aria-valuenow={current}
        aria-valuetext={valueText}
        className="relative h-3.5 rounded-full border-2 border-(--ku-ink) bg-(--ku-stripe)"
      >
        {/* 채움은 막대 테두리 위에 겹쳐 그린다 — 채움에도 먹 테두리가 있어 끝이 둥근 알약 모양이 된다. */}
        <div
          className="absolute -inset-y-0.5 -left-0.5 rounded-full border-2 border-(--ku-ink) bg-(--ku-primary)"
          // 폭은 진행에 따라 이어지는 값이라 클래스가 아니라 스타일로 준다(막대 바깥 폭 × 진행).
          style={{ width: `calc((100% + 4px) * ${current / total})` }}
        />
      </div>
    </div>
  )
}
