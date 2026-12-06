import { useEffect, useRef, type ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { CandleBullet } from './KurumiDecor'
import { BODY_FONT, CAPTION, CREAM_BOX, HEAVY_FONT } from './kurumi-theme'
import { QUIZ_IMAGE_SIZE, QUIZ_PROFILES, type QuizCharacter } from './quiz'

interface QuizResultCardProps {
  character: QuizCharacter
  /** 내 결과 「당신은 ○○형 투자자」인가, 친구 결과 「친구는 ○○형 투자자」인가. */
  owner: 'mine' | 'friend'
  actions: ReactNode
  /** 테스트를 마쳐 결과가 막 나왔을 때 — 초점을 결과 제목으로 옮겨 결과를 읽게 한다. */
  shouldFocus?: boolean
}

const LIKE_LINES = ['like1', 'like2', 'like3'] as const

/**
 * 성향 결과 카드 — 크림 바탕 스티커 카드에 닮은 인물 표정 그림 · 「당신은 ○○형 투자자」 · 별명, 닮은 점 세 줄,
 * 한 줄 독설, 잘 맞는/안 맞는 인물, 버튼 줄. 휴대폰 한 화면(390×844)에 Yris 안내·고지·출처 줄과 함께 들도록
 * 줄 간격을 좁게 잡았다.
 */
export function QuizResultCard({
  character,
  owner,
  actions,
  shouldFocus = false,
}: QuizResultCardProps) {
  const { t } = useTranslation()
  const headingRef = useRef<HTMLHeadingElement>(null)
  const profile = QUIZ_PROFILES[character]
  const name = t(`event.kurumi.quiz.character.${character}.name`)

  useEffect(() => {
    if (shouldFocus) headingRef.current?.focus()
  }, [shouldFocus, character])

  return (
    <article
      aria-label={t(`event.kurumi.quiz.${owner}`)}
      className={`flex flex-col gap-2.5 rounded-[20px] border-[2.5px] border-(--ku-ink) bg-(--ku-surface-tint) p-4 text-(--ku-ink) shadow-(--ku-shadow-5) md:gap-4 md:p-6 ${BODY_FONT}`}
    >
      <div className="flex items-center gap-3.5">
        <img
          src={profile.image}
          width={QUIZ_IMAGE_SIZE}
          height={QUIZ_IMAGE_SIZE}
          alt={t(`event.kurumi.quiz.character.${character}.imageAlt`)}
          decoding="async"
          className="size-24 shrink-0 rounded-2xl border-[2.5px] border-(--ku-ink) bg-(--ku-stripe) object-cover shadow-(--ku-shadow-3) md:size-32"
        />
        <div className="flex min-w-0 flex-col items-start gap-1.5">
          <p className={`m-0 ${CAPTION}`}>{t(`event.kurumi.quiz.${owner}`)}</p>
          <h2
            ref={headingRef}
            tabIndex={-1}
            className={`m-0 text-[22px] leading-[1.25] break-keep text-(--ku-ink) outline-none md:text-[28px] ${HEAVY_FONT}`}
          >
            {t(`event.kurumi.quiz.result.${owner}Heading`, { character: name })}
          </h2>
          <p className="m-0 rounded-xl border-2 border-(--ku-ink) bg-(--ku-primary) px-2.5 py-1 text-xs leading-[1.3] font-extrabold break-keep">
            {t(`event.kurumi.quiz.character.${character}.nickname`)}
          </p>
        </div>
      </div>
      <ul
        aria-label={t('event.kurumi.quiz.result.likeTitle')}
        className="m-0 flex list-none flex-col gap-1 p-0 text-[13px] leading-[1.45] font-bold break-keep md:text-sm"
      >
        {LIKE_LINES.map((line) => (
          <li key={line} className="flex items-start gap-2">
            <CandleBullet direction="up" />
            {t(`event.kurumi.quiz.character.${character}.${line}`)}
          </li>
        ))}
      </ul>
      <p className={`m-0 flex flex-col gap-0.5 px-3 py-2 ${CREAM_BOX}`}>
        <span className={CAPTION}>
          {t('event.kurumi.quiz.result.roastLabel')}
        </span>
        <span className="text-sm leading-[1.4] font-extrabold break-keep">
          {t(`event.kurumi.quiz.character.${character}.roast`)}
        </span>
      </p>
      <ul className="m-0 flex list-none flex-col gap-1.5 p-0">
        <PairRow
          kind="match"
          character={profile.match}
          reason={t(`event.kurumi.quiz.character.${character}.matchReason`)}
        />
        <PairRow
          kind="mismatch"
          character={profile.mismatch}
          reason={t(`event.kurumi.quiz.character.${character}.mismatchReason`)}
        />
      </ul>
      <div className="flex flex-wrap items-start gap-2 [&>*]:min-w-0 [&>*]:flex-1">
        {actions}
      </div>
    </article>
  )
}

/** 잘 맞는/안 맞는 인물 한 줄 — 작은 얼굴(꾸밈) · 「잘 맞는」 표 · 이름 · 이유. */
function PairRow({
  kind,
  character,
  reason,
}: {
  kind: 'match' | 'mismatch'
  character: QuizCharacter
  reason: string
}) {
  const { t } = useTranslation()

  return (
    <li className="flex items-center gap-2.5">
      <img
        src={QUIZ_PROFILES[character].image}
        width={QUIZ_IMAGE_SIZE}
        height={QUIZ_IMAGE_SIZE}
        alt=""
        decoding="async"
        className="size-8 shrink-0 rounded-full border-2 border-(--ku-ink) object-cover"
      />
      <p className="m-0 min-w-0 text-xs leading-[1.4] font-medium break-keep text-(--ku-ink-soft)">
        <span
          className={`mr-1.5 inline-block rounded-full border-[1.5px] border-(--ku-ink) px-1.5 py-px text-[11px] font-extrabold text-(--ku-ink) ${kind === 'match' ? 'bg-(--ku-band)' : 'bg-(--ku-stripe)'}`}
        >
          {t(`event.kurumi.quiz.result.${kind}`)}
        </span>
        <strong className="font-extrabold text-(--ku-ink)">
          {t(`event.kurumi.quiz.character.${character}.name`)}
        </strong>
        {' · '}
        {reason}
      </p>
    </li>
  )
}
