import type { ReactNode } from 'react'
import type { LandingSubAnchor } from './landing-anchors'
import { LANDING_CONTAINER } from './landing-layout'
import {
  LandingHeading,
  type LandingChapterMark,
  type LandingDensity,
  type LandingHeadingLevel,
} from './LandingHeading'
import { Reveal } from './Reveal'

/** 섹션 바탕 — `plain`(셸 흰 면) · `muted`(회색 면). 밝은 면 위에서 부분을 번갈아 칠해 나눈다. */
export type LandingTone = 'plain' | 'muted'

interface LandingSectionProps {
  /** 앵커 id — `#guide-ai`처럼 바로 이동한다. 제목 id는 `${id}-title`이다. */
  id: LandingSubAnchor
  /** 헤드라인 — 번역 문자열 안의 `\n`에서 줄을 끊는다. */
  title: string
  /** 제목 수준 — 챕터(h2) 안의 부분이면 h3(기본). 챕터 첫 섹션이면 h2. */
  level?: Exclude<LandingHeadingLevel, 'h1'>
  /** 챕터 첫 섹션이면 제목 바로 위에 붙는 챕터 표식(「01 가이드」) — 그 제목이 챕터 h2다. */
  mark?: LandingChapterMark
  lead?: ReactNode
  /**
   * 머리와 본문 사이 간격 — `breathe`(넓게) · `dense`(좁게). 위아래 여백은 랜딩 전체가 한 값(80 → 96px)이고,
   * 글자 크기는 수준이 정한다.
   */
  density?: LandingDensity
  /**
   * 넓은 화면에서 머리 5칸 : 본문 7칸으로 나란히 놓는다. 없으면 머리 아래에 본문이 쌓인다.
   * `center`는 두 열을 세로 가운데에 맞추고, `stretch`는 위에 붙인 채 두 열을 같은 높이로 늘린다(본문 안 sticky용).
   */
  split?: 'center' | 'stretch'
  tone?: LandingTone
  /**
   * 머리 곁에 붙는 그림 조각 — 나란히(`split`)면 머리 열의 제목 아래, 쌓이면 넓은 화면에서 제목 줄 오른쪽 끝.
   * 머리가 글자만으로 넓은 띠를 차지하지 않게 그 섹션의 그림을 머리 옆으로 끌어온다.
   */
  headAside?: ReactNode
  /**
   * 모바일 첫 화면 아래로 엿보이는 섹션 — 좁은 화면에서 위 여백을 줄이고(80 → 32px) 머리가 화면 끝에 닿자마자
   * 뜬다. 표지 아래에 이 머리가 걸쳐 「아래가 이어진다」를 보인다(가이드 챕터 첫 섹션).
   */
  isPeek?: boolean
  /** 쌓인 섹션에서 머리를 본문 아래 가운데에 둔다 — 가운데 선 데모를 먼저 보이는 섹션(챗봇 데모). */
  isHeadBelow?: boolean
  children?: ReactNode
}

/** 섹션 위아래 여백 — 랜딩 전체가 한 값을 쓴다(마무리·같이보기 챕터와 같다). 엿보이는 섹션만 좁은 화면 위 여백이 작다. */
const PADDING = 'py-20 lg:py-24'
const PEEK_PADDING = 'pt-6 pb-20 lg:py-24'

const GAP: Record<LandingDensity, string> = {
  breathe: 'gap-10 lg:gap-16',
  dense: 'gap-5 lg:gap-10',
}

/** 쌓인 머리 안(제목 줄 ↔ 그림 조각) 간격 — 좁은 섹션은 그림이 제목에 바짝 붙는다. */
const HEAD_GAP: Record<LandingDensity, string> = {
  breathe: 'gap-6',
  dense: 'gap-3.5',
}

// Tailwind가 찾을 수 있게 클래스를 통째로 적는다.
const SPLIT_ALIGN: Record<NonNullable<LandingSectionProps['split']>, string> = {
  center: 'lg:items-center',
  stretch: 'lg:items-stretch',
}

const TONE_CLASS: Record<LandingTone, string> = {
  plain: '',
  muted: 'bg-body',
}

/**
 * 랜딩 챕터 안 한 부분 — 풀블리드 바탕 위에 셸과 같은 본문 폭(최대 1440 · 좌우 16/48)을 다시 세우고 머리를 단다.
 *
 * 제목이 붙은 `<section>`(`aria-labelledby`)이라 보조 기술의 영역 목록에 부분 이름으로 뜬다. 머리는 늘 왼쪽
 * 정렬이고 화면에 들어올 때 한 번 떠오른다. 머리는 글자만 있는 띠로 혼자 서지 않는다 — 그 섹션의 그림 바로
 * 옆(`split`)이나 바로 위에 붙고, 쌓일 때는 `headAside`로 그림 조각을 제목 줄에 끌어온다. 본문은 `min-w-0` 열에
 * 놓여 가로로 긴 회차 띠가 페이지 밖으로 새지 않는다. 장식 배경(번짐·그라데이션) 자리는 없다.
 *
 * 챕터 첫 섹션도 이 틀을 쓸 수 있다 — `mark`와 `level="h2"`를 주면 제목 줄 위에 챕터 표식이 붙는다(가이드
 * 챕터의 경계 데모). 머리 모양이 다른 첫 섹션은 틀을 직접 세운다(`CowatchChapter`).
 */
export function LandingSection({
  id,
  title,
  level = 'h3',
  mark,
  lead,
  density = 'breathe',
  split,
  tone = 'plain',
  headAside,
  isPeek = false,
  isHeadBelow = false,
  children,
}: LandingSectionProps) {
  const titleId = `${id}-title`
  const padding = isPeek ? PEEK_PADDING : PADDING
  const heading = (
    <LandingHeading
      title={title}
      lead={lead}
      as={level}
      mark={mark}
      titleId={titleId}
      isCentered={isHeadBelow}
    />
  )

  return (
    <section
      id={id}
      aria-labelledby={titleId}
      className={`relative isolate scroll-mt-4 ${TONE_CLASS[tone]}`}
    >
      {split === undefined ? (
        <div
          className={`${LANDING_CONTAINER} ${padding} ${GAP[density]} flex flex-col`}
        >
          <Reveal
            isEager={isPeek}
            className={`flex min-w-0 flex-col ${HEAD_GAP[density]} ${isHeadBelow ? 'order-last items-center' : 'lg:flex-row lg:items-end lg:justify-between lg:gap-12'}`}
          >
            {heading}
            {headAside}
          </Reveal>
          {children}
        </div>
      ) : (
        <div
          className={`${LANDING_CONTAINER} ${padding} ${GAP[density]} flex flex-col lg:grid lg:grid-cols-12 ${SPLIT_ALIGN[split]}`}
        >
          <Reveal
            isEager={isPeek}
            className="flex min-w-0 flex-col gap-8 lg:col-span-5 lg:gap-10"
          >
            {heading}
            {headAside}
          </Reveal>
          <div
            className={`flex min-w-0 flex-col lg:col-span-7 ${GAP[density]}`}
          >
            {children}
          </div>
        </div>
      )}
    </section>
  )
}
