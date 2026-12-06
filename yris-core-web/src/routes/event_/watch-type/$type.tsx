import { useEffect } from 'react'
import { Link, createFileRoute, notFound } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { z } from 'zod'
import { useDocumentHead } from '@/hooks/use-document-head'
import { track } from '@/lib/analytics'
import { STORAGE_KEYS, readStored } from '@/lib/storage'
import { useEventNoticeSnackbar } from '../../-event/use-event-notice-snackbar'
import { EventFrame } from '../../-event-watch-type/EventFrame'
import { WatchTypeAxes } from '../../-event-watch-type/WatchTypeAxes'
import { WatchTypeCharacter } from '../../-event-watch-type/WatchTypeCharacter'
import { WatchTypeCompat } from '../../-event-watch-type/WatchTypeCompat'
import { WatchTypeCompatTeaser } from '../../-event-watch-type/WatchTypeCompatTeaser'
import { WatchTypeHero } from '../../-event-watch-type/WatchTypeHero'
import { WatchTypeMatches } from '../../-event-watch-type/WatchTypeMatches'
import { WatchTypeRecommendations } from '../../-event-watch-type/WatchTypeRecommendations'
import { WatchTypeRevealed } from '../../-event-watch-type/WatchTypeRevealed'
import { WatchTypeShare } from '../../-event-watch-type/WatchTypeShare'
import { WatchTypeTraits } from '../../-event-watch-type/WatchTypeTraits'
import {
  axisPercents,
  axisSums,
  decodeAnswers,
  recommendationsOf,
  revealedAnswers,
  scoreAnswers,
  typeBySlug,
} from '../../-event-watch-type/watch-type-data'
import {
  EV_BUTTON_SECONDARY,
  EV_HEADER_ACTION,
  WATCH_TYPE_EVENT_ID,
  WATCH_TYPE_PATH,
} from '../../-event-watch-type/watch-type-layout'

const resultSearchSchema = z.object({
  // 답(`cadbbcaadcba`) — 테스트를 막 마친 사람의 성향 막대·「내 답에서 보였어요」용. 공유 주소에는 없다. 모양이 틀리면 버린다.
  a: z
    .string()
    .max(20)
    .optional()
    .transform((value) => (decodeAnswers(value) === null ? undefined : value))
    .catch(undefined),
  // 궁합을 볼 상대(친구) 유형 — 공유 링크로 들어온 뒤 테스트를 마치면 붙는다. 모르는 값은 버린다.
  with: z
    .string()
    .max(20)
    .optional()
    .transform((slug) =>
      slug !== undefined && typeBySlug(slug) !== null ? slug : undefined,
    )
    .catch(undefined),
})

/**
 * 결과 화면 — 주소의 슬러그가 유형이다. 내 결과든 친구가 공유한 결과든 같은 화면이고, 「나의/친구의」만 갈린다.
 *
 * 짜임: 머리(유형) → 궁합 → 이런 사람이에요 → 내 답에서 보였어요(답을 알 때) → 성향 자세히 → 나와 닮은 애니
 * 캐릭터 → 유형별 궁합 → 추천 애니 → 공유(내 결과일 때) → 다시 하기. 궁합은 가장 궁금한 내용이라 머리 바로
 * 아래에 둔다. PC(1024px 이상)는 왼쪽에 머리·공유를 붙여 둔 2단이다.
 *
 * 내 결과인지는 저장소의 마지막 결과와 같은지로 본다(이 브라우저에서 이 유형을 받은 적이 있으면 내 것). 궁합 자리:
 * - 내 결과 + 친구 유형(`with`) — 친구 링크로 와서 마친 사람. 실제 궁합 카드.
 * - 친구 결과 + 이 브라우저의 내 유형 있음 — 전에 해 본 사람. 다시 풀게 하지 않고 바로 실제 궁합 카드.
 * - 친구 결과 + 내 유형 없음 — 궁합 가림 카드(「??%」)가 테스트로 잇는다. 공유 링크의 목적이 그것이다.
 */
export const Route = createFileRoute('/event_/watch-type/$type')({
  validateSearch: resultSearchSchema,
  preload: false,
  loader: ({ params }) => {
    const type = typeBySlug(params.type)
    if (type === null) throw notFound()
    return type
  },
  component: WatchTypeResultPage,
})

function WatchTypeResultPage() {
  const { t } = useTranslation()
  const type = Route.useLoaderData()
  const { with: friendSlug, a: answersParam } = Route.useSearch()
  const friend = friendSlug === undefined ? null : typeBySlug(friendSlug)
  const decoded = decodeAnswers(answersParam)
  // 주소를 손으로 고쳐 답과 유형이 어긋나면 답을 버린다 — 다른 유형의 답을 되짚으면 엉뚱한 말이 된다.
  const answers =
    decoded !== null && scoreAnswers(decoded) === type.code ? decoded : null
  const percents = axisPercents(
    type.code,
    answers === null ? null : axisSums(answers),
  )
  const revealed = answers === null ? [] : revealedAnswers(type, answers)
  const mySlug = readStored(STORAGE_KEYS.eventWatchType)
  const isMine = mySlug === type.slug
  const mine = mySlug === null ? null : typeBySlug(mySlug)
  // 설문 공지(#237) — 내 결과는 3초 뒤, 친구 결과(공유로 들어온 사람)는 표지처럼 5초 뒤. PC는 오른쪽 아래다 —
  // 왼쪽 단(머리·공유)이 붙어 있어 낮은 창에서 왼쪽 아래 카드가 공유 버튼을 덮는다.
  useEventNoticeSnackbar(isMine ? 'result' : 'cover', undefined, 'right')
  useDocumentHead({
    title: t('meta.eventWatchType.resultTitle', { name: type.name }),
    description: type.tagline,
    isIndexable: true,
  })

  useEffect(() => {
    track('event_result_view', {
      event_id: WATCH_TYPE_EVENT_ID,
      result_type: type.slug,
      is_mine: isMine,
      with_type: friendSlug,
    })
  }, [friendSlug, isMine, type.slug])

  return (
    <EventFrame
      isWide
      headerAction={
        // 친구 결과를 테스트 안 한 사람이 보면 「나도 해 보기」(그 친구와의 궁합으로), 그 밖은 도감.
        !isMine && mine === null ? (
          <Link
            to={WATCH_TYPE_PATH}
            search={{ with: type.slug }}
            className={EV_HEADER_ACTION}
          >
            {t('event.watchType.result.tryMine')}
          </Link>
        ) : (
          <Link to="/event/watch-type/all" className={EV_HEADER_ACTION}>
            {t('event.watchType.frame.gallery')}
          </Link>
        )
      }
    >
      {/*
        휴대폰은 한 단(머리 → 본문 → 공유 → 다시 하기). PC는 2단 — 왼쪽에 머리·공유를 붙여 두고(스크롤해도 보인다)
        오른쪽에서 본문을 읽는다. 왼쪽 묶음은 휴대폰에서 `contents`라 그 안의 공유가 `order-last`로 맨 아래에 선다.
      */}
      <div className="flex flex-col gap-8 lg:grid lg:grid-cols-[22rem_minmax(0,1fr)] lg:items-start lg:gap-x-12 lg:gap-y-8">
        <div className="contents lg:sticky lg:top-8 lg:flex lg:flex-col lg:gap-8">
          <WatchTypeHero type={type} isMine={isMine} />
          {isMine && (
            <div className="order-last lg:order-none">
              <WatchTypeShare type={type} />
            </div>
          )}
        </div>
        <div className="flex flex-col gap-8">
          {/* 친구와 같은 유형이 나와도 카드를 띄운다 — 「??%」로 불러 놓고 숫자를 안 보여 주면 약속을 어기는 셈이다. */}
          {isMine && friend !== null && (
            <WatchTypeCompat mine={type} friend={friend} />
          )}
          {!isMine && mine !== null && (
            <WatchTypeCompat mine={mine} friend={type} />
          )}
          {!isMine && mine === null && <WatchTypeCompatTeaser friend={type} />}
          <WatchTypeTraits type={type} />
          {revealed.length > 0 && <WatchTypeRevealed items={revealed} />}
          <WatchTypeAxes percents={percents} />
          {/* 가이드로 이어지는 두 절(닮은 캐릭터 · 추천 애니)은 붙여 둔다 — 캐릭터 소개로 생긴 궁금증이 바로
              작품 목록으로 이어지게. 유형별 궁합은 그 뒤다. */}
          <WatchTypeCharacter type={type} />
          <WatchTypeRecommendations
            type={type}
            items={recommendationsOf(type)}
            title={t('event.watchType.recs.title')}
            clickFrom="result"
          />
          <WatchTypeMatches type={type} />
        </div>
        {/* 친구 결과에서 다시 풀면 그 친구와의 궁합이 이어지게 `with`를 단다. */}
        <Link
          to={WATCH_TYPE_PATH}
          search={isMine ? {} : { with: type.slug }}
          className={`${EV_BUTTON_SECONDARY} order-last lg:col-start-2`}
        >
          {mine === null
            ? t('event.watchType.result.tryMine')
            : t('event.watchType.result.retry')}
        </Link>
      </div>
    </EventFrame>
  )
}
