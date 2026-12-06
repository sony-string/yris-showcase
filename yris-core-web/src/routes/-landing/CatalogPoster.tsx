import { useState } from 'react'
import { Link } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { track } from '@/lib/analytics'
import type { AnimeCard } from '@/schemas/anime'

interface CatalogPosterProps {
  anime: AnimeCard
  /** 흐르는 줄의 이음매용 복제 — 보조 기술에서 숨기고 탭 순서에서 뺀다. */
  isClone?: boolean
  /** 칸 크기 클래스(흐르는 줄이 정한다). */
  className?: string
}

/**
 * 마무리 가이드 갈래의 포스터 — 그 작품 가이드(이어 볼 회차로 넘겨 주는 index 라우트)로 간다.
 *
 * 그림은 바로 아래 작품명이 있어 장식이고, 링크 이름은 「<작품명> 가이드 보기」다. 2:3 상자가 크기를 쥐고
 * 그림은 늦게 불러온다. 그림이 안 오면 빈 상자와 작품명만 남는다. 그림자 없이 테두리만 두고, 올리면 2px
 * 떠오르며 테두리가 짙어진다. 흐르는 줄의 복제 칸(`isClone`)은 숨기고 탭 순서에서 뺀다.
 * (같이보기 갈래는 가로 장면 줄 `CowatchSceneMarquee`를 쓴다.)
 */
export function CatalogPoster({
  anime,
  isClone = false,
  className = '',
}: CatalogPosterProps) {
  const { t } = useTranslation()
  const [failedUrl, setFailedUrl] = useState<string | null>(null)

  const url = anime.coverAssetUrl
  const hasImage = url !== null && failedUrl !== url

  return (
    <li aria-hidden={isClone || undefined} className={`min-w-0 ${className}`}>
      <Link
        to="/anime/$animeId/guide"
        params={{ animeId: String(anime.animeId) }}
        tabIndex={isClone ? -1 : undefined}
        onClick={() => track('landing_cta_click', { cta_id: 'catalog_poster' })}
        aria-label={t('landing.closing.posterLink', { title: anime.title })}
        className="group/poster focus-visible:outline-accent flex flex-col gap-2 rounded-md focus-visible:outline-2 focus-visible:outline-offset-4"
      >
        <span className="border-border bg-muted group-hover/poster:border-border-strong relative block aspect-2/3 w-full overflow-hidden rounded-md border transition duration-(--duration-fast) ease-out group-hover/poster:-translate-y-0.5 motion-reduce:transition-none">
          {hasImage && (
            <img
              src={url}
              alt=""
              loading="lazy"
              decoding="async"
              onError={() => setFailedUrl(url)}
              className="absolute inset-0 size-full object-cover"
            />
          )}
        </span>
        <span className="lg:text-landing-label text-primary truncate text-base font-medium">
          {anime.title}
        </span>
      </Link>
    </li>
  )
}
