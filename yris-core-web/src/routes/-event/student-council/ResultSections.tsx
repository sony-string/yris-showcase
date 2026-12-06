import { useId } from 'react'
import { useTranslation } from 'react-i18next'
import { HexFrame } from './HexFrame'
import { BODY_FONT, CARD, DISPLAY_FONT } from './sc-theme'
import type { Heroine } from './quiz-data'

/** 줄머리 점 색 — 카드마다 다르게 준다. Tailwind가 읽을 수 있게 클래스 이름을 통째로 둔다. */
const DOT = {
  pink: 'bg-(--sc-pink)',
  teal: 'bg-(--sc-teal)',
} as const

/** 카드 그림자 색 — 줄머리 점과 짝이다. */
const SHADOW = {
  pink: 'shadow-[5px_5px_0_var(--sc-pink)]',
  teal: 'shadow-[5px_5px_0_var(--sc-teal)]',
} as const

interface ResultLinesProps {
  heading: string
  lines: readonly string[]
  tone: keyof typeof DOT
}

/**
 * 결과 풀이 카드 — 제목 한 줄과 세 줄 목록. 「당신은 ~한 타입에 약한 사람」과 「○○의 매력 포인트」가 같이 쓴다.
 * 목록 줄머리는 먹 테두리 작은 색 점이다(장식이라 읽지 않는다).
 */
export function ResultLines({ heading, lines, tone }: ResultLinesProps) {
  const headingId = useId()

  return (
    <section
      aria-labelledby={headingId}
      className={`flex flex-col gap-3 px-4.5 pt-4 pb-4.5 ${SHADOW[tone]} ${CARD}`}
    >
      <h3
        id={headingId}
        className={`m-0 text-[20px] leading-[1.3] break-keep lg:text-[22px] ${DISPLAY_FONT}`}
      >
        {heading}
      </h3>
      <ul
        className={`m-0 flex list-none flex-col gap-2 p-0 text-[15px] leading-[1.5] font-bold break-keep lg:text-[16px] ${BODY_FONT}`}
      >
        {lines.map((line) => (
          <li key={line} className="flex items-start gap-2.5">
            <span
              aria-hidden="true"
              className={`mt-[0.45em] size-2.5 shrink-0 rounded-full border-2 border-(--sc-ink) ${DOT[tone]}`}
            />
            <span>{line}</span>
          </li>
        ))}
      </ul>
    </section>
  )
}

interface TwistNoteProps {
  twist: NonNullable<Heroine['twist']>
}

/**
 * 반전 문구 — 결과 이름 바로 아래 「(참고: 남자입니다)」와 노랑 알약 한 줄(「취향에 성별은 상관없죠!」).
 * 원작 개그를 밝게 살린 것이라 놀리는 투의 꾸밈(경고색·느낌표 폭탄)은 두지 않는다.
 */
export function TwistNote({ twist }: TwistNoteProps) {
  const { t } = useTranslation()

  return (
    <div className={`flex flex-col items-center gap-2 ${BODY_FONT}`}>
      <p className="m-0 text-[16px] leading-[1.4] font-black break-keep lg:text-[18px]">
        {t(twist.noteKey)}
      </p>
      <p className="m-0 w-fit -rotate-2 rounded-[8px] border-2 border-(--sc-ink) bg-(--sc-yellow) px-2.5 py-1 text-[15px] leading-[1.4] font-black break-keep lg:text-[17px]">
        {t(twist.lineKey)}
      </p>
    </div>
  )
}

interface RunnerUpCardProps {
  heroine: Heroine
}

/** 2위 히로인 — 육각형 그림, 이름·직책, 「아깝게 2위」 한 줄. */
export function RunnerUpCard({ heroine }: RunnerUpCardProps) {
  const { t } = useTranslation()
  const headingId = useId()

  return (
    <section aria-labelledby={headingId} className="flex flex-col gap-3">
      <h3
        id={headingId}
        className={`m-0 text-[22px] leading-[1.2] ${DISPLAY_FONT}`}
      >
        {t('event.studentCouncil.result.runnerUp')}
      </h3>
      <div
        className={`flex items-center gap-4 px-4 py-3 shadow-[5px_5px_0_var(--sc-blue)] ${CARD}`}
      >
        <HexFrame heroine={heroine} size="s" />
        <div className={`flex min-w-0 flex-col gap-0.5 ${BODY_FONT}`}>
          <p className="m-0 text-[17px] leading-[1.4] font-black break-keep">
            {t(heroine.nameKey)}{' '}
            <span className="ml-1 text-[13px] font-medium">
              {t(heroine.roleKey)}
            </span>
          </p>
          <p className="m-0 text-[14px] leading-[1.4] font-medium break-keep">
            {t('event.studentCouncil.result.runnerUpNote')}
          </p>
        </div>
      </div>
    </section>
  )
}
