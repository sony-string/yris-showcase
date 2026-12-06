import { Link } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { badMatchOf, goodMatchOf, type WatchType } from './watch-type-data'
import { EV_SECTION_TITLE } from './watch-type-layout'
import { TypeEmblem } from './TypeEmblem'

interface WatchTypeMatchesProps {
  type: WatchType
}

/**
 * 유형별 궁합 — 위에 같이 볼 때 좋은 점·주의 두 줄, 아래 찰떡·환장 궁합 카드 둘(상대 호칭·이유 한 줄·「유형 보기」),
 * 맨 아래 16유형 도감 링크.
 */
export function WatchTypeMatches({ type }: WatchTypeMatchesProps) {
  const { t } = useTranslation()
  const good = goodMatchOf(type)
  const bad = badMatchOf(type)

  return (
    <section
      aria-labelledby="watch-type-matches"
      className="flex flex-col gap-3"
    >
      <h2 id="watch-type-matches" className={EV_SECTION_TITLE}>
        {t('event.watchType.matches.title')}
      </h2>
      <ul className="flex flex-col gap-1.5 text-[15px] leading-relaxed font-bold">
        <li>
          <b className="text-ev-good">{t('event.watchType.result.plus')}</b>{' '}
          {type.plus}
        </li>
        <li>
          <b className="text-ev-bad">{t('event.watchType.result.minus')}</b>{' '}
          {type.minus}
        </li>
      </ul>
      <div className="grid grid-cols-2 gap-3">
        <MatchCard
          label={t('event.watchType.matches.good')}
          labelClass="bg-ev-good-soft text-ev-good"
          match={good}
          why={type.goodWhy}
          viewLabel={t('event.watchType.matches.view')}
        />
        <MatchCard
          label={t('event.watchType.matches.bad')}
          labelClass="bg-ev-bad-soft text-ev-bad"
          match={bad}
          why={type.badWhy}
          viewLabel={t('event.watchType.matches.view')}
        />
      </div>
      <Link
        to="/event/watch-type/all"
        className="text-ev-accent self-center text-sm font-black underline underline-offset-4"
      >
        {t('event.watchType.gallery.link')}
      </Link>
    </section>
  )
}

interface MatchCardProps {
  label: string
  labelClass: string
  match: WatchType
  why: string
  viewLabel: string
}

function MatchCard({
  label,
  labelClass,
  match,
  why,
  viewLabel,
}: MatchCardProps) {
  return (
    <div className="bg-ev-surface flex min-w-0 flex-col items-center gap-2 rounded-2xl px-3 py-4 text-center">
      <span
        className={`${labelClass} rounded-full px-2.5 py-0.5 text-xs font-black`}
      >
        {label}
      </span>
      <TypeEmblem type={match} size="sm" />
      <p className="text-sm leading-tight font-black">{match.name}</p>
      <p className="text-ev-ink-soft text-xs leading-snug font-bold">{why}</p>
      <Link
        to="/event/watch-type/$type"
        params={{ type: match.slug }}
        search={{}}
        className="text-ev-accent mt-auto text-xs font-black underline underline-offset-4"
      >
        {viewLabel}
      </Link>
    </div>
  )
}
