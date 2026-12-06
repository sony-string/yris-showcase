import type { ReactNode } from 'react'
import type { LandingChapter } from './landing-anchors'

interface LandingChoiceProps {
  chapter: LandingChapter
  number: '01' | '02'
  /** 기능 이름(h3). */
  name: string
  /** 이 기능만 말하는 한 문장. */
  note: string
  /** CTA(서비스로 가는 링크). */
  action: ReactNode
  /** CTA 옆에 붙는 짧은 조건(같이보기 「PC 크롬에서」). 없으면 CTA만 선다. */
  condition?: string
  /**
   * 조건 글자 대신 CTA 옆에 놓는 보조 링크 — 같이보기의 「PC 크롬에 확장 설치」(조건을 글씨로 품는다).
   * 있으면 `condition`은 그리지 않는다.
   */
  secondaryAction?: ReactNode
  /** 안내와 CTA 사이 내용(실제 작품 포스터). */
  children?: ReactNode
  /** 격자 칸. */
  className?: string
}

interface ChoiceTone {
  surface: string
  number: string
  name: string
  note: string
  condition: string
}

// 표지의 문과 같은 짝 — 가이드는 밝은 셸 면, 같이보기는 어두운 화면 면. 통째로 적는다(Tailwind).
const TONE: Record<LandingChapter, ChoiceTone> = {
  guide: {
    surface: 'bg-landing-paper border-landing-paper-line text-primary',
    number: 'text-landing-number',
    name: 'text-primary',
    note: 'text-secondary',
    condition: 'text-secondary',
  },
  cowatch: {
    surface:
      'bg-landing-screen border-landing-screen-edge text-on-landing-screen',
    number: 'text-on-landing-screen-muted',
    name: 'text-on-landing-screen',
    note: 'text-on-landing-screen-muted',
    condition: 'text-on-landing-screen-muted',
  },
}

/**
 * 마무리의 갈래 하나 — 번호 + 기능 이름 + 한 문장 + (포스터) + CTA(와 조건). 표지의 기능 문을 짧게 되풀이한다.
 *
 * 번호·이름 줄은 표지 문·챕터 표식과 같은 모양이다. 두 갈래는 같은 짜임이고, CTA는 늘 맨 아래에 붙어
 * 한쪽 포스터가 비어도 버튼 줄이 맞는다.
 */
export function LandingChoice({
  chapter,
  number,
  name,
  note,
  action,
  condition,
  secondaryAction,
  children,
  className = '',
}: LandingChoiceProps) {
  const tone = TONE[chapter]
  const titleId = `closing-choice-${chapter}`

  return (
    <article
      aria-labelledby={titleId}
      className={`flex min-w-0 flex-col gap-6 rounded-lg border p-6 lg:p-8 ${tone.surface} ${className}`}
    >
      <div className="flex flex-col items-start gap-3">
        <div className="flex items-end gap-3">
          <span
            aria-hidden
            className={`font-heading text-4xl leading-none font-bold tabular-nums lg:text-5xl ${tone.number}`}
          >
            {number}
          </span>
          <h3
            id={titleId}
            className={`font-heading lg:text-landing-title text-2xl leading-none font-bold ${tone.name}`}
          >
            {name}
          </h3>
        </div>
        <p
          className={`text-landing-body leading-relaxed text-pretty break-keep lg:text-lg ${tone.note}`}
        >
          {note}
        </p>
      </div>
      {children}
      <div className="mt-auto flex flex-wrap items-center gap-x-5 gap-y-3">
        {action}
        {secondaryAction ??
          (condition !== undefined && (
            <p
              className={`lg:text-landing-label text-base font-bold break-keep ${tone.condition}`}
            >
              {condition}
            </p>
          ))}
      </div>
    </article>
  )
}
