import { useEffect, useId, useRef } from 'react'
import type { ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { GuideCta } from './GuideCta'
import { HeroinePortrait } from './HeroinePortrait'
import { ResultLines, RunnerUpCard, TwistNote } from './ResultSections'
import { ScreenHeader, Tag } from './ScreenHeader'
import { BODY_FONT, BUTTON, CARD, DISPLAY_FONT } from './sc-theme'
import type { Heroine } from './quiz-data'

interface QuizResultScreenProps {
  result: Heroine
  runnerUp: Heroine
  /** Yris 안내 카드가 여는 작품 — 비우면 그 카드를 그리지 않는다. */
  animeId?: number
  shareCard: ReactNode
  onRetry: () => void
}

/**
 * 결과 화면 — 「당신의 취향 히로인은 ○○!」 카드(이름·반전 문구·직책·관계도 그림 + 장면 컷), 「당신은 ~한
 * 타입에 약한 사람」 3줄, 그 히로인의 매력 포인트 3줄, 2위 히로인, 「다시 하기」, Yris 안내 카드(1화 가이드),
 * 공유 카드. 반전 문구(「(참고: 남자입니다)」)는 그 문구를 둔 후보(오토리 탄)만 이름 바로 아래에 보인다.
 *
 * PC는 두 칸이다 — 왼쪽에 머리와 결과 카드, 오른쪽에 나머지를 맨 위부터 쌓는다(풀이가 길어 머리 높이만큼
 * 올려 둔다).
 * 들어오면 포커스를 결과 제목으로 옮긴다. 제목을 카드 맨 위에 두어 포커스가 옮겨 간 자리에서 결과가 보인다.
 */
export function QuizResultScreen({
  result,
  runnerUp,
  animeId,
  shareCard,
  onRetry,
}: QuizResultScreenProps) {
  const { t } = useTranslation()
  const headingId = useId()
  const headingRef = useRef<HTMLHeadingElement>(null)
  const name = t(result.nameKey)
  useEffect(() => {
    headingRef.current?.focus()
  }, [])

  return (
    <div className="flex flex-col gap-5 lg:grid lg:grid-cols-[minmax(0,520fr)_minmax(0,504fr)] lg:grid-rows-[auto_1fr] lg:items-start lg:gap-x-16 lg:gap-y-5.5 lg:pt-14">
      <ScreenHeader size="result" className="lg:col-start-1 lg:gap-5.5" />
      <section
        aria-labelledby={headingId}
        className={`flex flex-col items-center gap-3.5 px-5 pt-5 pb-5 text-center shadow-[6px_6px_0_var(--sc-pink)] lg:col-start-1 lg:pt-6 lg:pb-6.5 ${CARD}`}
      >
        <h2
          ref={headingRef}
          id={headingId}
          tabIndex={-1}
          className="m-0 flex flex-col items-center gap-2 outline-none"
        >
          <span className={`text-[15px] leading-[1.4] font-black ${BODY_FONT}`}>
            {t('event.studentCouncil.result.heading')}
          </span>{' '}
          <span
            className={`text-[38px] leading-[1.12] break-keep text-(--sc-pink) [-webkit-text-stroke:5px_var(--sc-ink)] [paint-order:stroke_fill] text-shadow-[3px_3px_0_var(--sc-ink)] lg:text-[48px] ${DISPLAY_FONT}`}
          >
            {t('event.studentCouncil.result.name', { name })}
          </span>
        </h2>
        {result.twist !== undefined && <TwistNote twist={result.twist} />}
        <Tag>{t(result.roleKey)}</Tag>
        <HeroinePortrait heroine={result} />
        <p
          className={`m-0 text-[14px] leading-[1.5] font-black break-keep text-(--sc-pink) ${BODY_FONT}`}
        >
          {t('event.studentCouncil.result.kicker')}
        </p>
      </section>

      <div className="flex flex-col gap-5 lg:col-start-2 lg:row-span-2 lg:row-start-1 lg:gap-6">
        <ResultLines
          heading={t(result.weakForKey)}
          lines={result.weakLineKeys.map((key) => t(key))}
          tone="pink"
        />
        <ResultLines
          heading={t('event.studentCouncil.result.charm', { name })}
          lines={result.charmKeys.map((key) => t(key))}
          tone="teal"
        />
        <RunnerUpCard heroine={runnerUp} />
        <button
          type="button"
          onClick={onRetry}
          className={`${BUTTON.secondary} h-14 w-full px-4`}
        >
          {t('event.studentCouncil.result.retry')}
        </button>
        {animeId !== undefined && <GuideCta animeId={animeId} />}
        {shareCard}
      </div>
    </div>
  )
}
