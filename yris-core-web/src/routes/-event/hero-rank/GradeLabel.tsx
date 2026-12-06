import { useTranslation } from 'react-i18next'
import type { Grade } from './hero-rank-data'

interface GradeLabelProps {
  grade: Grade
  rank: number | null
}

/** 「B급 37위」·「불합격」 — 결과·친구 카드가 같이 쓴다. */
export function GradeLabel({ grade, rank }: GradeLabelProps) {
  const { t } = useTranslation()
  if (grade === 'fail' || rank === null)
    return <>{t('event.heroRank.grade.fail')}</>
  return <>{t('event.heroRank.grade.rank', { grade, rank })}</>
}
