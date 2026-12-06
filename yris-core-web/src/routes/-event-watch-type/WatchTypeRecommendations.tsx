import { Link } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { track } from '@/lib/analytics'
import type { RecommendedAnime, WatchType } from './watch-type-data'
import { EV_SECTION_TITLE, WATCH_TYPE_EVENT_ID } from './watch-type-layout'

interface WatchTypeRecommendationsProps {
  type: WatchType
  items: readonly RecommendedAnime[]
  title: string
  /** 어느 자리의 추천인가 — 내 결과 아래 · 궁합 아래. */
  clickFrom: 'result' | 'compat'
}

/**
 * 「# 이 유형에게 추천하는 애니」 — 작품 셋이 줄로 선다. 줄마다 왼쪽에 표지, 제목, 강조색 버튼 「1화 가이드 보기」.
 * 각 줄이 Yris 1화 가이드로 가는 링크이고, 아래에 「전체 가이드 둘러보기」. 제목 아래 한 줄이 가이드가 무엇인지
 * (본 회차까지만 정리해 스포일러가 없다) 먼저 알려 준다 — 눌러 볼 이유가 버튼보다 앞에 있어야 한다.
 *
 * 표지는 데이터에 박아 둔 자산 주소다(`RecommendedAnime.cover`) — 목록 API는 부르지 않는다.
 */
export function WatchTypeRecommendations({
  type,
  items,
  title,
  clickFrom,
}: WatchTypeRecommendationsProps) {
  const { t } = useTranslation()

  const handleClick = (anime: RecommendedAnime) => () =>
    track('event_rec_click', {
      event_id: WATCH_TYPE_EVENT_ID,
      result_type: type.slug,
      anime_id: anime.animeId,
      click_from: clickFrom,
    })

  return (
    <section
      aria-labelledby={`watch-type-recs-${clickFrom}`}
      className="flex flex-col gap-3"
    >
      <div className="flex flex-col gap-1">
        <h2 id={`watch-type-recs-${clickFrom}`} className={EV_SECTION_TITLE}>
          {title}
        </h2>
        <p className="text-ev-ink-soft text-xs font-bold">
          {t('event.watchType.recs.lead')}
        </p>
      </div>
      <ul className="flex flex-col gap-2">
        {items.map((anime) => (
          <li key={anime.key}>
            <Link
              to={anime.path}
              onClick={handleClick(anime)}
              className="bg-ev-surface hover:bg-ev-accent-soft focus-visible:outline-ev-accent flex items-center gap-3 rounded-2xl py-2.5 pr-4 pl-2.5 transition-colors duration-(--duration-fast) focus-visible:outline-2 focus-visible:outline-offset-2 motion-reduce:transition-none"
            >
              <img
                src={anime.cover}
                alt=""
                width={48}
                height={68}
                loading="lazy"
                draggable={false}
                className="bg-ev-line h-17 w-12 shrink-0 rounded-lg object-cover"
              />
              {/* 제목만 둔다 — 회차·방영 정보는 시즌마다 바뀌어 틀리기 쉽다. 긴 제목은 두 줄까지. */}
              <span className="line-clamp-2 min-w-0 flex-1 text-left text-[15px] leading-snug font-black">
                {anime.title}
              </span>
              <span className="bg-ev-accent text-ev-on-accent shrink-0 rounded-full px-3 py-1.5 text-xs font-black whitespace-nowrap">
                {t('event.watchType.recs.openGuide')}
              </span>
            </Link>
          </li>
        ))}
      </ul>
      <Link
        to="/anime"
        className="text-ev-ink-soft hover:text-ev-ink self-center text-xs font-bold underline underline-offset-4"
      >
        {t('event.watchType.recs.browseAll')}
      </Link>
    </section>
  )
}
