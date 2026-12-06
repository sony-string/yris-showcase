import { useTranslation } from 'react-i18next'
import type { Grade } from './hero-rank-data'
import { portraitSrc } from './license-portrait'
import type { PortraitHero } from './license-portrait'

/**
 * 회원증 조각 — 협회 문장·사진 칸·바코드. 문장과 바코드는 직접 그린 장식이라 읽지 않는다(내용은 글로 따로 있다).
 */

/** 협회 문장 — 방패 안에 별. */
export function Emblem({ className }: { className?: string }) {
  return (
    <svg viewBox="0 0 32 36" aria-hidden="true" className={className}>
      <path
        d="M16 2 29 7v10c0 8-5.5 13.5-13 17C8.5 30.5 3 25 3 17V7Z"
        fill="var(--hr-yellow)"
        stroke="var(--hr-ink)"
        strokeWidth="2.5"
        strokeLinejoin="round"
      />
      <path
        d="m16 9 2.3 4.8 5.2.7-3.8 3.6.9 5.2L16 20.8l-4.6 2.5.9-5.2-3.8-3.6 5.2-.7Z"
        fill="var(--hr-red)"
        stroke="var(--hr-ink)"
        strokeWidth="1.5"
        strokeLinejoin="round"
      />
    </svg>
  )
}

/** 사진 칸 바탕색 — 등급마다 다르다(그림이 늦게 뜰 때 보인다). */
const PORTRAIT_COLOR: Record<Grade, string> = {
  S: 'var(--hr-red)',
  A: 'var(--hr-sky)',
  B: 'var(--hr-yellow)',
  C: '#9fe39a',
  fail: '#d9d9de',
}

interface PortraitProps {
  grade: Grade
  hero: PortraitHero
}

/** 사진 칸 — 내 등급의 히어로 얼굴(`portraitOf`)과 그 아래 이름·등급 꼬리표. */
export function Portrait({ grade, hero }: PortraitProps) {
  const { t } = useTranslation()
  const name = t(`event.heroRank.portrait.name.${hero}`)
  return (
    <figure className="flex w-[88px] shrink-0 flex-col items-center gap-1">
      <img
        src={portraitSrc(hero)}
        alt={name}
        width={88}
        height={110}
        className="aspect-[4/5] w-full rounded-xl border-[3px] border-(--hr-ink) object-cover"
        style={{ backgroundColor: PORTRAIT_COLOR[grade] }}
      />
      <figcaption className="flex flex-col items-center gap-0.5 text-center leading-tight">
        <span className="text-[11px] font-black break-keep">{name}</span>
        <span className="rounded-full border-[1.5px] border-(--hr-ink) bg-(--hr-yellow) px-1.5 text-[9px] font-black">
          {t(`event.heroRank.portrait.rank.${hero}`)}
        </span>
      </figcaption>
    </figure>
  )
}

/** 바코드 굵기 — 회원 번호 글자마다 정해진 굵기로 그어서, 같은 번호면 늘 같은 바코드다. */
function barWidths(code: string): number[] {
  return [...code].flatMap((character) => {
    const value = character.charCodeAt(0)
    return [1 + (value % 3), 1 + ((value >> 2) % 2), 1 + ((value >> 3) % 3)]
  })
}

export function Barcode({ code }: { code: string }) {
  const widths = barWidths(`HA${code}`)
  const bars = widths.map((width, index) => ({
    x: widths.slice(0, index).reduce((sum, value) => sum + value, 0),
    width,
    isInk: index % 2 === 0,
  }))
  const x = widths.reduce((sum, value) => sum + value, 0)
  return (
    <svg
      viewBox={`0 0 ${x} 20`}
      preserveAspectRatio="none"
      aria-hidden="true"
      className="h-7 w-32"
    >
      {bars
        .filter((bar) => bar.isInk)
        .map((bar) => (
          <rect
            key={bar.x}
            x={bar.x}
            y="0"
            width={bar.width}
            height="20"
            fill="var(--hr-ink)"
          />
        ))}
    </svg>
  )
}
