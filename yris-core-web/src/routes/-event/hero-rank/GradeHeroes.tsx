import { useTranslation } from 'react-i18next'
import type { Grade } from './hero-rank-data'
import { CARD } from './hr-theme'

interface GradeHeroesProps {
  /** C급·불합격은 이 카드 대신 사이타마와 비교(`SaitamaCompare`)만 본다. */
  grade: Extract<Grade, 'S' | 'A' | 'B'>
  total: number
}

interface Hero {
  id: string
  /** 화면 이름 — 한국어판 표기. */
  name: string
  grade: string
}

/** 『원펀맨』 공식 그림(TMDB)에서 잘라 낸 얼굴 — 출처는 화면 맨 아래 출처 줄에 있다. 등급은 1기 기준이다. */
const S_CLASS: readonly Hero[] = [
  { id: 'genos', name: '제노스', grade: 'S급' },
  { id: 'bang', name: '실버팽', grade: 'S급' },
  { id: 'atomic', name: '아토믹 사무라이', grade: 'S급' },
]
const S_CLASS_MIN = 95

/**
 * 등급 히어로 — 내 등급과 이어지는 『원펀맨』 S급 히어로(제노스·실버팽·아토믹 사무라이)를 보여 준다. S급이면 같은
 * S급 동료, A·B급이면 「S급까지 ○점」과 그 선배들.
 */
export function GradeHeroes({ grade, total }: GradeHeroesProps) {
  const { t } = useTranslation()
  const heroes = S_CLASS
  const lead =
    grade === 'S'
      ? t('event.heroRank.heroes.sameS')
      : t('event.heroRank.heroes.toS', {
          gap: Math.max(0, Math.ceil((S_CLASS_MIN - total) * 10) / 10),
        })

  return (
    <section
      aria-labelledby="hero-rank-heroes"
      className={`${CARD} flex flex-col gap-4 px-5 py-5`}
    >
      <h2 id="hero-rank-heroes" className="text-lg font-black">
        {t('event.heroRank.heroes.title')}
      </h2>
      <p className="text-base font-bold break-keep">{lead}</p>
      <ul className="grid grid-cols-3 gap-3">
        {heroes.map((hero, index) => (
          <li key={hero.id} className="flex flex-col items-center gap-1.5">
            <img
              src={`/images/event/hero-rank/hero-${hero.id}.webp`}
              alt={hero.name}
              width={160}
              height={160}
              loading="lazy"
              style={{ animationDelay: `${index * 0.12}s` }}
              className="aspect-square w-full animate-[hr-pop_0.45s_ease-out_both] rounded-2xl border-[3px] border-(--hr-ink) object-cover shadow-[3px_3px_0_var(--hr-ink)] motion-reduce:animate-none"
            />
            <span className="text-sm font-black">{hero.name}</span>
            <span className="rounded-full border-2 border-(--hr-ink) bg-(--hr-yellow) px-2 text-[11px] font-black">
              {hero.grade}
            </span>
          </li>
        ))}
      </ul>
    </section>
  )
}
