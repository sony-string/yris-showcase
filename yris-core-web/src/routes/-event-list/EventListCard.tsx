import { useState } from 'react'
import type { MouseEvent } from 'react'
import { useNavigate } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { ArrowRightIcon } from '@/components/ArrowRightIcon'
import { track } from '@/lib/analytics'
import { internalPath, isPlainClick } from '@/lib/banner-link'
import type { EventListItem } from '@/schemas/event-list'

/** 사진을 넓은 화면용(5:2)으로 바꾸는 폭 — Tailwind `md`(768)와 같은 경계다. */
export const EVENT_CARD_WIDE_MEDIA = '(min-width: 768px)'

interface EventListCardProps {
  item: EventListItem
  /** 목록에서 몇 번째 카드인가(1부터) — 방문 분석과 사진 미리 받기에 쓴다. */
  position: number
}

/**
 * 이벤트 카드 한 장 — 카드 전체가 링크 하나다(Figma 5590:76 · 5591:141). 사진 → 제목 → 설명(두 줄까지) → CTA 글자
 * 순이고 사진 위에는 글씨를 얹지 않는다. 비어 있는 문구는 그 줄만 빠지고, 셋 다 비면 사진만 남는다.
 *
 * 사진은 화면 폭으로 고른다 — 넓으면 PC 사진(5:2), 좁으면 모바일 사진(4:3). 비율 자리를 먼저 잡아 두고 깨지면 그
 * 자리표시만 남긴다. 링크는 메인 공지 배너와 같은 규칙이다 — 사이트 안 주소는 같은 탭에서 라우터로, 바깥은 새 탭.
 */
export function EventListCard({ item, position }: EventListCardProps) {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const [isBroken, setIsBroken] = useState(false)
  const path = internalPath(item.linkUrl)
  const { title, description, ctaLabel } = item
  const hasText = title !== null || description !== null || ctaLabel !== null

  function handleCardClick(event: MouseEvent<HTMLAnchorElement>) {
    track('event_list_click', { banner_id: item.bannerId, position })
    if (path === null || !isPlainClick(event)) return
    event.preventDefault()
    void navigate({ href: path })
  }

  return (
    <a
      href={path ?? item.linkUrl}
      target={path === null ? '_blank' : undefined}
      rel={path === null ? 'noopener' : undefined}
      aria-label={hasText ? undefined : t('eventList.openLink')}
      onClick={handleCardClick}
      className="border-border bg-surface relative flex h-full flex-col overflow-hidden rounded-md border transition-shadow duration-200 hover:shadow-md motion-reduce:transition-none"
    >
      {/* 사진은 비율 자리 위에 띄운다 — 흐름 안에 두면 세로로 긴 사진이 비율 자리를 늘린다. */}
      <div className="bg-border relative aspect-4/3 w-full overflow-hidden md:aspect-5/2">
        {!isBroken && (
          <picture>
            <source media={EVENT_CARD_WIDE_MEDIA} srcSet={item.imagePcUrl} />
            <img
              src={item.imageMobileUrl}
              alt=""
              loading={position <= 2 ? 'eager' : 'lazy'}
              onError={() => setIsBroken(true)}
              className="absolute inset-0 size-full object-cover"
            />
          </picture>
        )}
      </div>
      {hasText && (
        <div className="flex flex-col gap-2 p-4 md:p-5">
          {title !== null && (
            <h2 className="text-primary text-lg leading-snug font-bold md:text-xl">
              {title}
            </h2>
          )}
          {description !== null && (
            <p className="text-secondary line-clamp-2 text-sm">{description}</p>
          )}
          {ctaLabel !== null && (
            <span className="text-primary inline-flex items-center gap-1 self-start text-sm font-bold">
              {ctaLabel}
              <ArrowRightIcon aria-hidden="true" className="size-4 shrink-0" />
            </span>
          )}
        </div>
      )}
      {/* 사진 오른쪽 위에 뜨지만 낭독은 문구 뒤에 온다 — 카드 이름이 제목으로 시작하게. */}
      {item.isNew && (
        <span className="bg-list-badge-new text-on-list-badge-new shadow-list-badge absolute top-3 right-3 rounded-full px-2 py-1 text-[11px] leading-none font-bold tracking-[0.08em]">
          {t('eventList.newBadge')}
        </span>
      )}
    </a>
  )
}
