import { useInfiniteQuery } from '@tanstack/react-query'
import { Link } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { cowatchTitleSearchInfiniteOptions } from '@/api/cowatch-titles'
import { track } from '@/lib/analytics'
import { seedCreateDraft } from '@/lib/cowatch-create-draft'
import { FOCUS_RING } from './hr-theme'

interface SaitamaNextLinksProps {
  animeId: number
  /** 방문 분석에 싣는 결과(등급). */
  resultType: string
}

/** 두 링크의 버튼 모양 — 먹 테두리와 먹 그림자, 누르면 그림자 속으로 내려앉는다. 색은 링크마다 단다. */
const LINK_BUTTON = `inline-flex h-12 items-center gap-1.5 rounded-full border-[3px] border-(--hr-ink) px-5 text-base font-black shadow-[3px_3px_0_var(--hr-ink)] active:translate-x-0.5 active:translate-y-0.5 active:shadow-none ${FOCUS_RING}`

/** 같이보기 작품 목록에서 이 작품을 찾는 검색어 — 찾은 것 중 우리 가이드 작품 번호가 같은 것을 고른다. */
const COWATCH_QUERY = '원펀맨'

/**
 * 사이타마 비교 카드 끝의 「다음 이야기」 — 『원펀맨』 1화 가이드로 가는 빨간 버튼과 같이보기 방 만들기 흰 버튼. 같이보기는
 * 같이보기 작품 목록에서 이 작품을 미리 찾아 두었다가, 누르면 그 작품을 골라 둔 채 방 만들기 창(`/cowatch?create=1`)을
 * 연다(로비 작품 칸과 같은 `seedCreateDraft`). 못 찾았으면 작품을 고르지 않은 창이 열린다.
 */
export function SaitamaNextLinks({
  animeId,
  resultType,
}: SaitamaNextLinksProps) {
  const { t } = useTranslation()
  const titles = useInfiniteQuery(
    cowatchTitleSearchInfiniteOptions(COWATCH_QUERY),
  )
  const cowatchTitle = titles.data?.pages
    .flatMap((page) => page.items)
    .find((item) => item.animeId === animeId)

  const trackClick = (clickFrom: 'result' | 'cowatch') =>
    track('event_rec_click', {
      event_id: 'hero_rank',
      result_type: resultType,
      anime_id: animeId,
      click_from: clickFrom,
    })
  const handleCowatchClick = () => {
    trackClick('cowatch')
    if (cowatchTitle !== undefined) {
      seedCreateDraft(cowatchTitle.cowatchTitleId, cowatchTitle.title)
    }
  }

  return (
    <div className="flex flex-col gap-3 border-t-2 border-dashed border-(--hr-ink)/20 pt-4">
      <p className="text-sm font-black break-keep">
        {t('event.heroRank.saitama.nextLead')}
      </p>
      <div className="flex flex-wrap items-center gap-3">
        <Link
          to="/anime/$animeId/guide/$season/$episode"
          params={{ animeId, season: 1, episode: 1 }}
          onClick={() => trackClick('result')}
          className={`${LINK_BUTTON} bg-(--hr-red) text-white`}
        >
          {t('event.heroRank.saitama.toGuide')}
          <span aria-hidden="true">→</span>
        </Link>
        <Link
          to="/cowatch"
          search={{ create: 1 }}
          onClick={handleCowatchClick}
          className={`${LINK_BUTTON} bg-(--hr-card) text-(--hr-ink)`}
        >
          {t('event.heroRank.saitama.toCowatch')}
          <span aria-hidden="true">→</span>
        </Link>
      </div>
    </div>
  )
}
