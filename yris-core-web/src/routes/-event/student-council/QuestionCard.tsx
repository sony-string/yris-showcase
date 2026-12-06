import { useEffect, useId, useRef } from 'react'
import type { SVGProps } from 'react'
import { useTranslation } from 'react-i18next'
import { Icon } from '@astryxdesign/core/Icon'
import { QuizProgress } from './QuizProgress'
import {
  BODY_FONT,
  CARD,
  CHECK,
  DISPLAY_FONT,
  FOCUS_RING,
  PRESS,
} from './sc-theme'
import type { HeroineId, QuizQuestion } from './quiz-data'

interface QuestionCardProps {
  question: QuizQuestion
  total: number
  /** 이 문항에서 이미 고른 보기 — 이전 문항으로 돌아왔을 때 노랑 + 「✔」로 보인다. */
  selectedId?: HeroineId
  onAnswer: (heroineId: HeroineId) => void
  /** 첫 문항에는 없다. */
  onBack?: () => void
  className?: string
}

/**
 * 보기 — 흰 바탕에 먹 그림자, 고른 보기는 노랑 바탕에 분홍 그림자. 보기가 다섯이라 휴대폰(390×844) 한 화면에
 * 들도록 위아래 여백을 조금 줄였다.
 */
const OPTION = `flex min-h-13 w-full items-center gap-3 rounded-[14px] border-3 border-(--sc-ink) bg-(--sc-paper) px-4.5 py-3 text-left text-[17px] leading-[1.5] font-bold break-keep text-(--sc-ink) shadow-[4px_4px_0_var(--sc-ink)] aria-pressed:bg-(--sc-yellow) aria-pressed:shadow-[4px_4px_0_var(--sc-pink)] ${BODY_FONT} ${FOCUS_RING} ${PRESS}`

/**
 * 문항 카드 — 진행 막대(「n / 전체」), 질문, 크게 누르는 보기 5개, (2번째 문항부터) 이전 문항 버튼.
 *
 * 문항이 바뀌면 포커스를 새 질문 제목으로 옮긴다 — 화면 낭독기가 새 질문을 읽고, 휴대폰에서는 질문이 보이는
 * 자리로 올라간다. 바뀜을 따로 소리 내어 알리지(aria-live) 않는다 — 포커스 이동이 이미 읽어 준다.
 */
export function QuestionCard({
  question,
  total,
  selectedId,
  onAnswer,
  onBack,
  className = '',
}: QuestionCardProps) {
  const { t } = useTranslation()
  const headingId = useId()
  const headingRef = useRef<HTMLHeadingElement>(null)
  useEffect(() => {
    headingRef.current?.focus()
  }, [question.number])

  return (
    <section
      aria-labelledby={headingId}
      className={`flex flex-col gap-4 px-4.5 pt-5 pb-5.5 shadow-[6px_6px_0_var(--sc-yellow)] lg:gap-5.5 lg:rounded-[20px] lg:p-8 lg:shadow-[8px_8px_0_var(--sc-yellow)] ${CARD} ${className}`}
    >
      <QuizProgress current={question.number} total={total} />
      <h2
        ref={headingRef}
        id={headingId}
        tabIndex={-1}
        className={`m-0 text-[26px] leading-[1.3] break-keep outline-none lg:text-[34px] ${DISPLAY_FONT}`}
      >
        {t(question.promptKey)}
      </h2>
      <ul className="m-0 flex list-none flex-col gap-2.5 p-0">
        {question.options.map((option) => {
          const isSelected = option.heroineId === selectedId
          return (
            <li key={option.heroineId}>
              <button
                type="button"
                aria-pressed={isSelected}
                onClick={() => onAnswer(option.heroineId)}
                className={OPTION}
              >
                <span className="flex-1">{t(option.labelKey)}</span>
                {isSelected && (
                  <span
                    aria-hidden="true"
                    className={`shrink-0 text-[18px] leading-none ${DISPLAY_FONT}`}
                  >
                    {CHECK}
                  </span>
                )}
              </button>
            </li>
          )
        })}
      </ul>
      {onBack !== undefined && (
        <button
          type="button"
          onClick={onBack}
          className={`flex w-fit items-center gap-1.5 rounded-full border-2 border-(--sc-ink) bg-(--sc-paper) py-2 pr-4 pl-3 text-[14px] leading-[1.4] font-black text-(--sc-ink) ${BODY_FONT} ${FOCUS_RING}`}
        >
          <Icon icon={ChevronLeftBold} size="sm" />
          {t('event.studentCouncil.back')}
        </button>
      )}
    </section>
  )
}

/** 「이전 문항」 꺾쇠 — Astryx 꺾쇠와 같은 모양에 선만 시안 두께(16px에서 2)로 굵힌다. */
function ChevronLeftBold(props: SVGProps<SVGSVGElement>) {
  return (
    <svg
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth={3}
      strokeLinecap="round"
      strokeLinejoin="round"
      {...props}
    >
      <path d="M15 18l-6-6 6-6" />
    </svg>
  )
}
