import { useCallback, useState } from 'react'
import {
  createFileRoute,
  useLocation,
  useNavigate,
} from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { z } from 'zod'
import { useDocumentHead } from '@/hooks/use-document-head'
import { track } from '@/lib/analytics'
import { kakaoShareUrl, shareUrl } from '@/lib/share-link'
import { eventPath, getEvent } from './-event/events'
import { HeroRankComments } from './-event/hero-rank/HeroRankComments'
import { HeroRankFrame } from './-event/hero-rank/HeroRankFrame'
import { HeroRankGame } from './-event/hero-rank/HeroRankGame'
import { ShareButtons } from './-event/hero-rank/ShareButtons'
import { heroRankKakaoFeed } from './-event/hero-rank/hero-rank-share'
import {
  gradeOf,
  rankOf,
  toSharedScore,
} from './-event/hero-rank/hero-rank-data'
import { outcomeOf } from './-event/hero-rank/hero-rank-records'
import type {
  ExamOutcome,
  HeroRankSaved,
} from './-event/hero-rank/hero-rank-records'
import { useEventShare } from './-event/use-event-share'

/**
 * 공유 주소의 친구 결과 — `?s=<총점×10>`. 받은 사람의 표지와 결과에 「친구의 판정 결과」로 뜬다. 주소창에서 사람이
 * 고칠 수 있는 값이라 범위 밖은 없는 것으로 떨어진다. 예전 공유 주소의 `?n=`(히어로 이름)은 읽지 않는다.
 */
const heroRankSearchSchema = z.object({
  s: z.coerce.number().int().min(0).max(1000).optional().catch(undefined),
})

/**
 * 「히어로 협회 등급 판정」 — 『원펀맨』의 히어로 협회 입회 시험을 놀이로 바꾼 이벤트. 체력 시험 넷(펀치 측정·반응
 * 속도·멀리뛰기·반복옆뛰기)과 필기 다섯 문항으로 C급~S급 등급·순위를 매겨 히어로 협회 회원증으로 보여 준다.
 *
 * 결과는 방문 기록에 담아 두어(`HistoryState.heroRankResult`) 가이드·같이보기에 갔다가 돌아와도 남는다. 공유 주소에는
 * 총점(`?s=`)만 실어 받은 친구가 「친구는 ○급」을 보고 도전하게 한다. 결과 아래 참여자 한마디(이벤트 공용 댓글, 등급이 함께 남는다)가 있고, 끝에는 『원펀맨』 1화 가이드와
 * 같이보기 방 만들기로 잇는다.
 */
export const Route = createFileRoute('/event/hero-rank')({
  validateSearch: heroRankSearchSchema,
  component: HeroRankEventPage,
})

const EVENT = getEvent('hero-rank')

function HeroRankEventPage() {
  const { t } = useTranslation()
  const { s } = Route.useSearch()
  const navigate = useNavigate()
  const saved = useLocation({
    select: (location) => location.state.heroRankResult,
  })
  // 처음 그릴 때 방문 기록에 담겨 있던 결과만 되살린다 — 뒤로가기·새로고침으로 돌아온 경우다.
  const [restored, setRestored] = useState(saved)
  const [outcome, setOutcome] = useState<ExamOutcome | null>(() =>
    restored === undefined ? null : outcomeOf(restored.records),
  )
  const saveResult = useCallback(
    (next: HeroRankSaved | undefined) => {
      void navigate({
        to: '.',
        search: (previous) => previous,
        state: (previous) => ({ ...previous, heroRankResult: next }),
        replace: true,
        resetScroll: false,
      })
    },
    [navigate],
  )
  // 왼쪽 위 이벤트 이름을 누르면 열쇠를 바꿔 시험을 처음(표지)부터 다시 그린다.
  const [gameKey, setGameKey] = useState(0)
  const friend = s === undefined ? null : { score: s }
  const title = t(EVENT.titleKey)
  const description = t(EVENT.descriptionKey)
  const path = eventPath(EVENT.slug)
  useDocumentHead({
    title,
    description,
    isIndexable: true,
    canonicalPath: path,
  })

  const grade = outcome === null ? null : gradeOf(outcome.total)
  const rank = outcome === null ? null : rankOf(outcome.total)
  const label =
    grade === null
      ? ''
      : grade === 'fail' || rank === null
        ? t('event.heroRank.grade.fail')
        : t('event.heroRank.grade.rank', { grade, rank })
  const resultPath =
    outcome === null ? path : `${path}?s=${toSharedScore(outcome.total)}`
  const resultText =
    outcome === null ? null : t('event.heroRank.shareText', { label })
  const share = useEventShare({
    url: shareUrl(resultPath),
    title,
    text: resultText ?? description,
    xText: resultText ?? title,
    kakaoFeed: heroRankKakaoFeed({
      grade,
      title:
        outcome === null
          ? title
          : t('event.heroRank.kakao.resultTitle', { label }),
      description:
        outcome === null ? description : t('event.heroRank.kakao.invite'),
      url: kakaoShareUrl(resultPath),
      buttons:
        outcome === null
          ? [
              {
                title: t('event.heroRank.kakao.start'),
                url: kakaoShareUrl(path),
              },
            ]
          : // 버튼은 「나도 시험 보기」 하나 — 친구 결과 주소로 가서 친구 카드가 보이는 첫 화면에서 바로 시작한다.
            // 「결과 보기」를 따로 두면 받은 사람이 자기 결과로 읽기 쉽고, 가는 곳도 같은 첫 화면이다.
            [
              {
                title: t('event.heroRank.kakao.tryToo'),
                url: kakaoShareUrl(resultPath),
              },
            ],
    }),
    analytics: { eventId: 'hero_rank', resultType: grade ?? undefined },
  })

  const handleResult = (next: ExamOutcome | null) => {
    setOutcome(next)
    if (next !== null) {
      track('event_complete', {
        event_id: 'hero_rank',
        result_type: gradeOf(next.total),
      })
    }
  }

  return (
    <HeroRankFrame
      onHome={() => {
        setGameKey((value) => value + 1)
        setOutcome(null)
        setRestored(undefined)
        saveResult(undefined)
      }}
    >
      <HeroRankGame
        key={gameKey}
        friend={friend}
        animeId={EVENT.animeId ?? 12}
        onStart={() => track('event_start', { event_id: 'hero_rank' })}
        onResult={handleResult}
        share={<ShareButtons share={share} />}
        restored={restored}
        onSave={saveResult}
        comments={(writer) => <HeroRankComments writer={writer} />}
      />
    </HeroRankFrame>
  )
}
