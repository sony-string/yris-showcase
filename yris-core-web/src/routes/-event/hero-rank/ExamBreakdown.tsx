import { useTranslation } from 'react-i18next'
import { EXAM_ICONS } from './ExamShell'
import { MAX_POINTS } from './hero-rank-data'
import type { ExamRecords } from './HeroRankResult'
import { CARD } from './hr-theme'

interface ExamBreakdownProps {
  records: ExamRecords
}

/** 시험별 기록 — 시험마다 기록 한 줄과 점수, 차례로 차오르는 점수 막대. */
export function ExamBreakdown({ records }: ExamBreakdownProps) {
  const { t } = useTranslation()
  const rows = [
    {
      label: t('event.heroRank.punch.title'),
      record: t('event.heroRank.punch.record', { hits: records.punch.hits }),
      points: records.punch.points,
      max: MAX_POINTS.punch,
    },
    {
      label: t('event.heroRank.reaction.title'),
      record: t('event.heroRank.reaction.record', {
        ms: records.reaction.averageMs,
      }),
      points: records.reaction.points,
      max: MAX_POINTS.reaction,
    },
    {
      label: t('event.heroRank.jump.title'),
      record: t('event.heroRank.jump.record', { meters: records.jump.meters }),
      points: records.jump.points,
      max: MAX_POINTS.jump,
    },
    {
      label: t('event.heroRank.side.title'),
      record: t('event.heroRank.side.record', { steps: records.side.steps }),
      points: records.side.points,
      max: MAX_POINTS.side,
    },
    {
      label: t('event.heroRank.written.title'),
      record: t('event.heroRank.written.record', {
        correct: records.written.correct,
        total: 5,
      }),
      points: records.written.points,
      max: MAX_POINTS.written,
    },
  ]

  return (
    <section
      aria-labelledby="hero-rank-breakdown"
      className={`${CARD} px-5 py-5`}
    >
      <h2 id="hero-rank-breakdown" className="mb-3 text-lg font-black">
        {t('event.heroRank.result.breakdown')}
      </h2>
      <dl className="flex flex-col gap-3">
        {rows.map((row, index) => (
          <div key={row.label} className="flex flex-col gap-1">
            <div className="flex items-center justify-between gap-3">
              <dt className="flex items-center gap-2 text-sm font-black">
                <span aria-hidden="true">{EXAM_ICONS[index]}</span>
                {row.label}
              </dt>
              <dd className="text-right text-sm font-bold">
                {row.record}
                <span className="ml-2 text-(--hr-ink-soft)">
                  {t('event.heroRank.exam.points', {
                    points: row.points,
                    max: row.max,
                  })}
                </span>
              </dd>
            </div>
            <div
              aria-hidden="true"
              className="h-3 overflow-hidden rounded-full border-2 border-(--hr-ink) bg-(--hr-paper)"
            >
              <div
                className="h-full animate-[hr-fill_0.9s_ease-out_both] bg-(--hr-red) motion-reduce:animate-none"
                style={{
                  width: `${(row.points / row.max) * 100}%`,
                  animationDelay: `${index * 0.1}s`,
                }}
              />
            </div>
          </div>
        ))}
      </dl>
    </section>
  )
}
