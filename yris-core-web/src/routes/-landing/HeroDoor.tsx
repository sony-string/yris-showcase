import type { ReactNode } from 'react'
import type { LandingChapter } from './landing-anchors'

interface HeroDoorProps {
  chapter: LandingChapter
  number: '01' | '02'
  /** 기능 이름(h2) — 「가이드」「같이보기」. */
  name: string
  /** 한 줄 정의. */
  definition: string
  /** 오른쪽(좁은 화면은 아래) 그림 — 정적. 안쪽 여백은 그림이 스스로 정한다. */
  figure: ReactNode
  /** 이 기능의 CTA(서비스로 가는 링크 — 「가이드 둘러보기」). */
  action: ReactNode
  /** 글 열 맨 아래 작은 각주 — 같이보기 문의 「OTT*」 설명. */
  footnote?: ReactNode
}

interface DoorTone {
  surface: string
  number: string
  name: string
  definition: string
}

// 가이드 = 밝은 「읽는 화면」(종이 면 + 가는 테두리), 같이보기 = 어두운 「극장 화면」(모드와 무관).
// 히어로 바탕이 회색이라 한쪽은 바탕보다 밝고 한쪽은 어둡다. 다크에서는 차이가 작아 종이를 한 단 밝히고 두 문 모두
// 테두리를 밝게 그어 가른다(`landing-paper`·`landing-screen-edge`). 통째로 적는다(Tailwind).
const TONE: Record<LandingChapter, DoorTone> = {
  guide: {
    surface: 'bg-landing-paper border-landing-paper-line text-primary',
    number: 'text-landing-number',
    name: 'text-primary',
    definition: 'text-primary',
  },
  cowatch: {
    surface:
      'bg-landing-screen border-landing-screen-edge text-on-landing-screen',
    number: 'text-on-landing-screen-muted',
    name: 'text-on-landing-screen',
    definition: 'text-on-landing-screen',
  },
}

/**
 * 표지의 기능 문 하나 — 번호 + 이름 + 한 줄 정의 + CTA(+ 각주), 옆에 작은 실제 그림.
 * 쓰는 상황은 h1 대구(「헷갈릴 땐 · 같이 볼 땐」)가 이미 말해 문에서 되풀이하지 않는다(R10 R2).
 *
 * 문 두 개는 같은 틀(넓은 화면 글 5칸 : 그림 7칸)이고 면의 밝기와 그림의 모양으로 갈린다. 번호·이름 줄은
 * 챕터 첫 섹션 제목 줄의 표식(`LandingHeading` `mark`)과 같은 모양이라, 내려가면 같은 번호가 챕터 시작을 알린다. 문 전체를 링크로
 * 만들지 않는다(CTA가 따로 있다) — 이름은 h2이고 `<article>`의 이름이 된다.
 *
 * 모바일 랜딩은 맨 끝 같이보기 카드에도 02 같이보기 문을 그대로 쓴다(`CowatchMobileBonus`).
 */
export function HeroDoor({
  chapter,
  number,
  name,
  definition,
  figure,
  action,
  footnote,
}: HeroDoorProps) {
  const tone = TONE[chapter]
  const titleId = `hero-door-${chapter}`

  return (
    <article
      aria-labelledby={titleId}
      className={`grid grid-cols-1 overflow-hidden rounded-lg border lg:grid-cols-12 ${tone.surface}`}
    >
      <div className="flex min-w-0 flex-col items-start gap-4 p-6 lg:col-span-5 lg:p-8">
        <div className="flex items-end gap-3">
          <span
            aria-hidden
            className={`font-heading text-5xl leading-none font-bold tabular-nums ${tone.number}`}
          >
            {number}
          </span>
          <h2
            id={titleId}
            className={`font-heading text-3xl leading-none font-bold lg:text-4xl ${tone.name}`}
          >
            {name}
          </h2>
        </div>
        <p
          className={`text-lg leading-snug font-bold text-pretty break-keep lg:text-xl ${tone.definition}`}
        >
          {definition}
        </p>
        <div className="mt-2">{action}</div>
        {footnote}
      </div>
      <div className="min-w-0 lg:col-span-7">{figure}</div>
    </article>
  )
}
