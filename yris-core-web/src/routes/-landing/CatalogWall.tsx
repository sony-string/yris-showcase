import { useTranslation } from 'react-i18next'
import { Skeleton } from '@astryxdesign/core/Skeleton'
import { CatalogPoster } from './CatalogPoster'
import { MARQUEE_CELL, PosterMarquee } from './PosterMarquee'
import type { AnimeCard } from '@/schemas/anime'

interface CatalogWallProps {
  isPending: boolean
  posters: readonly AnimeCard[]
}

/** 늦을 때 세우는 자리표시 수. */
const SKELETON_COUNT = 4

/**
 * 가이드 갈래의 작품 줄 — 지금 가이드를 볼 수 있는 작품의 실제 포스터가 천천히 왼쪽으로 흐른다(`PosterMarquee`).
 *
 * 늦으면 서 있는 스켈레톤(포스터 줄과 같은 높이), 실패하거나 0건이면 아무것도 그리지 않는다(갈래의 안내와
 * CTA는 그대로 남는다). 같이보기 갈래는 가로 장면 줄 `CowatchSceneMarquee`를 쓴다.
 */
export function CatalogWall(props: CatalogWallProps) {
  const { t } = useTranslation()

  if (props.isPending) {
    return (
      <div
        aria-hidden
        className="-mx-6 flex overflow-hidden pl-6 lg:-mx-8 lg:pl-8"
      >
        {Array.from({ length: SKELETON_COUNT }, (_, index) => (
          <div key={index} className={`flex flex-col gap-2 ${MARQUEE_CELL}`}>
            <div className="aspect-2/3">
              <Skeleton radius={3} index={index} />
            </div>
            {/* 작품명 한 줄만큼의 빈 줄 — 포스터가 와도 줄 높이가 그대로다. */}
            <span className="lg:text-landing-label text-base">&nbsp;</span>
          </div>
        ))}
      </div>
    )
  }
  if (props.posters.length === 0) return null

  const { posters } = props
  return (
    <PosterMarquee
      label={t('landing.closing.wallLabel')}
      count={posters.length}
      renderItem={(index, isClone, key) => {
        const anime = posters[index]
        if (anime === undefined) return null
        return (
          <CatalogPoster
            key={key}
            anime={anime}
            isClone={isClone}
            className={MARQUEE_CELL}
          />
        )
      }}
    />
  )
}
