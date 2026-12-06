import type { ReactNode } from 'react'
import type { LandingSurface } from './landing-layout'

/** 제목 요소 — 히어로만 h1, 챕터·마무리는 h2, 챕터 안 부분은 h3. */
export type LandingHeadingLevel = 'h1' | 'h2' | 'h3'

/** 섹션 밀도 — `breathe`(숨 쉬는 섹션 · 큰 여백) · `dense`(빽빽한 섹션 · 작은 여백). 글자 크기와는 무관하다. */
export type LandingDensity = 'breathe' | 'dense'

/** 챕터 표식 — 챕터 첫 섹션의 제목 줄에 붙는 「01 가이드」. */
export interface LandingChapterMark {
  number: '01' | '02'
  /** 기능 이름 — 챕터 영역 이름의 앞머리가 되도록 `id`를 단다. */
  name: string
  id: string
}

interface LandingHeadingProps {
  /** 헤드라인 — 번역 문자열 안의 `\n`에서 줄을 끊는다. */
  title: string
  /** 제목 아래 한두 문장. */
  lead?: ReactNode
  as?: LandingHeadingLevel
  /** 제목이 놓이는 바탕 — 셸 면(`default`) · 어두운 화면 면(`screen`). */
  surface?: LandingSurface
  /** 챕터 첫 섹션이면 제목 바로 위에 붙는 챕터 표식. */
  mark?: LandingChapterMark
  /** 섹션의 `aria-labelledby`가 가리킬 제목 id. */
  titleId?: string
  /** 가운데 정렬 — 가운데 선 데모 아래에 붙는 머리(챗봇 데모). */
  isCentered?: boolean
  className?: string
}

/**
 * 제목 크기 — 수준마다 한 벌(모바일 → 넓은 화면). 페이지 전체가 이 표 하나를 따른다
 * (`temp/landing/STYLE.md` §글자 크기): h1 35 → 56 · h2 32 → 48 · h3 24 → 32.
 */
const TITLE_SIZE: Record<LandingHeadingLevel, string> = {
  h1: 'text-4xl leading-tight lg:text-landing-display',
  h2: 'text-landing-title leading-tight lg:text-landing-chapter',
  h3: 'text-2xl leading-snug lg:text-landing-title',
}

interface SurfaceText {
  title: string
  lead: string
  number: string
}

// 통째로 적는다(Tailwind).
const SURFACE_TEXT: Record<LandingSurface, SurfaceText> = {
  default: {
    title: 'text-primary',
    lead: 'text-secondary',
    number: 'text-landing-number',
  },
  screen: {
    title: 'text-on-landing-screen',
    lead: 'text-on-landing-screen-muted',
    number: 'text-on-landing-screen-muted',
  },
}

/**
 * 랜딩 제목 묶음 — (챕터 표식) + 헤드라인 + 리드. 늘 왼쪽 정렬이다(가운데 정렬 대칭 머리를 쓰지 않는다).
 *
 * 챕터 표식은 따로 띠를 세우지 않고 챕터 첫 섹션의 제목 바로 위에 붙는다 — 큰 번호(장식)와 기능 이름이
 * 표지 문과 같은 모양이라, 표지에서 내려온 사람이 같은 번호로 챕터 시작을 알아본다. 리드는 수준과 상관없이
 * 한 크기(17 → 20)다. 색은 중립뿐이다.
 */
export function LandingHeading({
  title,
  lead,
  as: Title = 'h2',
  surface = 'default',
  mark,
  titleId,
  isCentered = false,
  className = '',
}: LandingHeadingProps) {
  const text = SURFACE_TEXT[surface]
  const heading = (
    <Title
      id={titleId}
      className={`font-heading font-bold text-balance break-keep whitespace-pre-line ${text.title} ${TITLE_SIZE[Title]}`}
    >
      {title}
    </Title>
  )

  return (
    <div
      className={`flex flex-col gap-4 lg:gap-5 ${isCentered ? 'items-center text-center' : 'items-start text-left'} ${className}`}
    >
      {mark === undefined ? (
        heading
      ) : (
        <div className="flex flex-col items-start gap-3">
          <p className="flex items-end gap-3">
            <span
              aria-hidden
              className={`font-heading text-4xl leading-none font-bold tabular-nums lg:text-5xl ${text.number}`}
            >
              {mark.number}
            </span>
            <span
              id={mark.id}
              className={`font-heading text-xl leading-none font-bold lg:text-2xl ${text.title}`}
            >
              {mark.name}
            </span>
          </p>
          {heading}
        </div>
      )}
      {lead !== undefined && (
        <p
          className={`max-w-160 text-lg leading-relaxed text-pretty break-keep lg:text-xl ${text.lead}`}
        >
          {lead}
        </p>
      )}
    </div>
  )
}
