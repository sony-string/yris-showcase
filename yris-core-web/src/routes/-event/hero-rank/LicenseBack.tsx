import { useTranslation } from 'react-i18next'
import { DISASTER_LEVELS, MAX_POINTS, disasterLevelOf } from './hero-rank-data'
import type { ExamScores, Grade } from './hero-rank-data'
import { Emblem } from './LicenseParts'
import { StatRadar } from './StatRadar'

interface LicenseBackProps {
  grade: Grade
  scores: ExamScores
}

const STAT_ORDER = ['punch', 'reaction', 'jump', 'side', 'written'] as const

/**
 * 회원증 뒷면 — 능력치 오각형(시험 다섯 가지의 만점 대비 비율)과 「맡길 수 있는 재해 레벨」(원작의 늑대·호랑이·
 * 귀·용·신 다섯 단계에서 내 등급이 맡는 데까지 칠한다). 불합격이면 아무 단계도 칠하지 않는다.
 */
export function LicenseBack({ grade, scores }: LicenseBackProps) {
  const { t } = useTranslation()
  const level = disasterLevelOf(grade)
  const reach = level === null ? -1 : DISASTER_LEVELS.indexOf(level)
  const stats = STAT_ORDER.map((test) => ({
    label: t(`event.heroRank.license.stat.${test}`),
    ratio: scores[test] / MAX_POINTS[test],
  }))

  return (
    <div className="flex h-full flex-col overflow-hidden rounded-[22px] border-[3px] border-(--hr-ink) bg-(--hr-card) shadow-[6px_6px_0_var(--hr-ink)]">
      <div className="flex items-center gap-2 bg-(--hr-ink) px-4 py-2 text-white">
        <Emblem className="h-6 w-5 shrink-0" />
        <span className="text-[10px] font-black tracking-[0.2em]">
          HERO ASSOCIATION
        </span>
      </div>
      <div className="flex flex-1 flex-col items-center gap-3 px-4 pt-3 pb-4">
        <h2 className="self-start text-sm font-black">
          {t('event.heroRank.license.stats')}
        </h2>
        <StatRadar stats={stats} />
        <div className="flex w-full flex-col gap-1.5">
          <h2 className="text-sm font-black">
            {t('event.heroRank.license.disaster')}
          </h2>
          <ol className="grid grid-cols-5 gap-1">
            {DISASTER_LEVELS.map((entry, index) => (
              <li
                key={entry}
                className={`rounded-lg border-2 border-(--hr-ink) py-1 text-center text-xs font-black ${
                  index <= reach
                    ? 'bg-(--hr-red) text-white'
                    : 'bg-(--hr-paper) text-(--hr-ink-soft)'
                }`}
              >
                {t(`event.heroRank.disaster.${entry}`)}
              </li>
            ))}
          </ol>
          <p className="text-xs font-bold break-keep text-(--hr-ink-soft)">
            {level === null
              ? t('event.heroRank.license.disasterNone')
              : t('event.heroRank.license.disasterReach', {
                  level: t(`event.heroRank.disaster.${level}`),
                })}
          </p>
        </div>
      </div>
    </div>
  )
}
