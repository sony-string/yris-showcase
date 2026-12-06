import { useState } from 'react'
import type { MouseEvent } from 'react'
import { useNavigate } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { track } from '@/lib/analytics'
import { internalPath, isPlainClick } from '@/lib/banner-link'
import type { ImageBanner } from '@/schemas/main-banners'

interface ImageBannerSlideProps {
  banner: ImageBanner
  /** 지금 보이는 장 순서(1부터) — 방문 분석만 쓴다. */
  position: number
  isWide: boolean
}

/**
 * 사진 배너 한 장 — 장 전체가 링크다. 사진 위 아래쪽 어둠 그라디언트에 제목·설명·CTA를 얹고, 셋 다
 * 없으면 사진만 둔다. 사진이 깨지면 어두운 자리표시 위에 문구만 남는다(§9).
 */
export function ImageBannerSlide({
  banner,
  position,
  isWide,
}: ImageBannerSlideProps) {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const [isBroken, setIsBroken] = useState(false)
  const path = internalPath(banner.linkUrl)
  const { title, description, ctaLabel } = banner
  const hasText = title !== null || description !== null || ctaLabel !== null

  function handleClick(event: MouseEvent<HTMLAnchorElement>) {
    track('home_card_click', {
      card_type: 'main_banner_image',
      banner_id: banner.id,
      position,
    })
    if (path === null || !isPlainClick(event)) return
    event.preventDefault()
    void navigate({ href: path })
  }

  return (
    <a
      href={path ?? banner.linkUrl}
      target={path === null ? '_blank' : undefined}
      rel={path === null ? 'noopener' : undefined}
      aria-label={hasText ? undefined : t('mainBanner.openLink')}
      onClick={handleClick}
      className="bg-cover-under-text text-on-cover-under-text relative block size-full overflow-hidden"
    >
      {!isBroken && (
        <img
          src={banner.imageUrl}
          alt=""
          loading={position === 1 ? 'eager' : 'lazy'}
          onError={() => setIsBroken(true)}
          className="absolute inset-0 size-full object-cover"
        />
      )}
      {hasText && (
        <>
          <span
            aria-hidden
            className="absolute inset-0 bg-[linear-gradient(to_bottom,rgba(0,0,0,0.05),rgba(0,0,0,0.35)_45%,rgba(0,0,0,0.82))]"
          />
          <span
            className={`relative flex size-full flex-col justify-end ${
              isWide ? 'gap-2 px-8 py-7' : 'gap-1.5 p-[18px]'
            }`}
          >
            {title !== null && (
              <span
                className={`font-bold ${
                  isWide
                    ? 'text-[30px] leading-[1.2]'
                    : 'text-[22px] leading-[1.25]'
                }`}
              >
                {title}
              </span>
            )}
            {description !== null && (
              <span
                className={`opacity-90 ${
                  isWide ? 'max-w-[560px] text-base' : 'text-sm leading-[1.45]'
                }`}
              >
                {description}
              </span>
            )}
            {ctaLabel !== null && (
              <span
                className={`bg-on-cover-under-text text-cover-under-text inline-flex items-center self-start rounded-full font-bold ${
                  isWide
                    ? 'mt-2 h-11 gap-2 px-5 text-[15px]'
                    : 'mt-1.5 h-9 gap-1.5 px-3.5 text-sm'
                }`}
              >
                {ctaLabel}
                <svg
                  aria-hidden
                  viewBox="0 0 24 24"
                  fill="none"
                  stroke="currentColor"
                  strokeWidth="2.2"
                  className={isWide ? 'size-4' : 'size-3.5'}
                >
                  <path d="M5 12h14M13 6l6 6-6 6" />
                </svg>
              </span>
            )}
          </span>
        </>
      )}
    </a>
  )
}
