import { useTranslation } from 'react-i18next'
import { fromSharedScore, gradeOf, rankOf } from './hero-rank-data'
import type { SharedResult } from './hero-rank-data'
import { GradeLabel } from './GradeLabel'

interface FriendResultCardProps {
  friend: SharedResult
}

/** 친구 결과 카드 — 「친구의 판정 결과 B급 37위. 당신은 이길 수 있을까?」. 공유 주소로 들어온 사람에게만 뜬다. */
export function FriendResultCard({ friend }: FriendResultCardProps) {
  const { t } = useTranslation()
  const total = fromSharedScore(friend.score)

  return (
    <div className="flex flex-col items-center gap-1 rounded-2xl border-2 border-dashed border-(--hr-ink) bg-(--hr-yellow)/30 px-4 py-3 text-center">
      <p className="text-xs font-black text-(--hr-ink-soft)">
        {t('event.heroRank.friend.label')}
      </p>
      <p className="text-lg font-black">
        <GradeLabel grade={gradeOf(total)} rank={rankOf(total)} />
      </p>
      <p className="text-sm font-black text-(--hr-red)">
        {t('event.heroRank.friend.challenge')}
      </p>
    </div>
  )
}
